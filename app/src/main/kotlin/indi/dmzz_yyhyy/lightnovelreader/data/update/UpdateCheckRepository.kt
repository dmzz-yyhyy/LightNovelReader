package indi.dmzz_yyhyy.lightnovelreader.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.runCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.BuildConfig
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.data.MenuOptions
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UpdateCheckRepository @Inject constructor(
    @param:ApplicationContext @field:ApplicationContext private val context: Context,
    private val userDataRepository: UserDataRepository
) {
    private val coroutineScope = CoroutineScope(Dispatchers.IO)
    private var checkJob: Job? = null
    var release: Release? = null
        private set
    private val mutableAvailable: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val availableFlow: Flow<Boolean> = mutableAvailable
    private val _updatePhase = MutableStateFlow("未检查")
    val updatePhase: Flow<String> = _updatePhase
    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()
    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private fun formattedNow(): String =
        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "AppUpdateDownload"
        private const val NOTIFICATION_ID = 0x4C4E52
    }

    init {
        coroutineScope.launch {
            if (userDataRepository.userData(UserDataPath.Settings.App.AutoCheckUpdate)
                    .getOrDefault(true)
            )
                check()
        }
    }

    fun resetAvailable() {
        coroutineScope.launch {
            mutableAvailable.update { false }
        }
    }

    fun check() {
        if (checkJob != null && checkJob!!.isActive) return
        checkJob = coroutineScope.launch {
            runSuspendCatching {
                val configuredChannel =
                    userDataRepository.userData(UserDataPath.Settings.App.UpdateChannel).get()
                        ?: MenuOptions.UpdateChannelOptions.DEVELOPMENT
                val channel = if (configuredChannel == "CI") {
                    MenuOptions.UpdateChannelOptions.DEVELOPMENT
                } else configuredChannel
                val platform =
                    userDataRepository.userData(UserDataPath.Settings.App.DistributionPlatform).get()
                        ?: MenuOptions.UpdatePlatformOptions.LnrAPI
                Log.i("UpdateChecker", "Checking for updates from $platform/$channel")
                _updatePhase.value = context.getString(R.string.app_update_checking_platform, platform)

                MenuOptions.UpdatePlatformOptions
                    .getOptionWithValue(platform).value
                    .getOptionWithValue(channel).value
                    .parser(_updatePhase)
            }.flatten().fold(
                success = { checkedRelease ->
                    val available = checkedRelease.version > BuildConfig.VERSION_CODE
                    release = checkedRelease
                    mutableAvailable.value = available
                    _updatePhase.value = context.getString(
                        if (available) R.string.app_update_available else R.string.app_update_up_to_date,
                        formattedNow(),
                        checkedRelease.versionName
                    )
                },
                failure = { error ->
                    release = null
                    mutableAvailable.value = false
                    Log.e("UpdateChecker", "Failed to check for updates", error)
                    _updatePhase.value = context.getString(
                        R.string.app_update_check_failed,
                        formattedNow(),
                        error.localizedMessage ?: error.javaClass.simpleName
                    )
                }
            )
        }
    }

    fun downloadUpdate() {
        val release = release
        if (release == null) {
            Log.e("UpdateChecker", "Didn't find the release because release is null!")
            return
        }
        coroutineScope.launch {
            if (!_isDownloading.compareAndSet(false, true)) {
                Log.w("UpdateChecker", "Download already in progress")
                return@launch
            }

            var pendingFile: File? = null
            var incompleteApk: File? = null
            var finished = false
            _downloadProgress.value = 0f
            try {
                runSuspendCatching {
                    _updatePhase.value = context.getString(R.string.app_update_downloading)
                    createNotificationChannel()
                    showDownloadNotification(0, release.versionName)

                    val cacheDir = context.cacheDir.resolve("updates")
                    check(cacheDir.mkdirs() || cacheDir.isDirectory) { "Could not create the updates directory" }
                    val apkFile = cacheDir.resolve("LightNovelReader-update.apk")
                    val tempFile = cacheDir.resolve("LightNovelReader-update.tmp")
                    check(!apkFile.exists() || apkFile.delete()) { "Could not remove the previous APK" }
                    check(!tempFile.exists() || tempFile.delete()) { "Could not remove the previous temporary update" }
                    pendingFile = tempFile
                    incompleteApk = apkFile

                    val client = OkHttpClient.Builder()
                        .connectTimeout(30, TimeUnit.SECONDS)
                        .readTimeout(120, TimeUnit.SECONDS)
                        .build()
                    val request = Request.Builder().url(release.downloadUrl).get().build()

                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@runSuspendCatching Err(IOException("HTTP ${response.code}"))
                        }

                        val body = response.body
                        val total = body.contentLength()
                        body.byteStream().use { input ->
                            tempFile.outputStream().use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                var bytesCopied = 0L
                                var lastNotificationUpdate = 0L

                                while (true) {
                                    ensureActive()
                                    val bytes = input.read(buffer)
                                    if (bytes < 0) break
                                    output.write(buffer, 0, bytes)
                                    bytesCopied += bytes

                                    if (total > 0) {
                                        val progress = bytesCopied.toFloat() / total.toFloat()
                                        _downloadProgress.value = progress
                                        val progressPercent = (progress * 100).toInt()
                                        _updatePhase.value = context.getString(
                                            R.string.app_update_download_progress, progressPercent
                                        )

                                        val now = System.currentTimeMillis()
                                        if (now - lastNotificationUpdate > 500) {
                                            showDownloadNotification(progressPercent, release.versionName)
                                            lastNotificationUpdate = now
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ensureActive()
                    val transform = release.downloadFileProgress
                    if (transform != null) {
                        _updatePhase.value = context.getString(R.string.app_update_merging)
                        transform(tempFile, apkFile)
                    } else {
                        check(tempFile.renameTo(apkFile)) { "Could not move the downloaded APK" }
                    }
                    check(apkFile.isFile && apkFile.length() > 0L) { "Downloaded APK is empty" }
                    ensureActive()
                    incompleteApk = null
                    showDownloadCompleteNotification(apkFile)
                    withContext(Dispatchers.Main) { installApk(apkFile) }
                    _downloadProgress.value = 1f
                    _updatePhase.value = context.getString(R.string.app_update_download_complete)
                    Ok(Unit)
                }.flatten().onErr { error ->
                    Log.e("UpdateChecker", "Update download failed", error)
                    val reason = error.localizedMessage ?: error.javaClass.simpleName
                    _updatePhase.value = context.getString(R.string.app_update_download_failed_with_reason, reason)
                    runSuspendCatching { showDownloadFailedNotification(reason) }
                        .onErr { Log.w("UpdateChecker", "Could not show the update failure notification", it) }
                }
                finished = true
            } finally {
                listOfNotNull(pendingFile, incompleteApk).forEach { file ->
                    runCatching { check(!file.exists() || file.delete()) { "Could not remove ${file.name}" } }
                        .onErr { Log.w("UpdateChecker", "Could not clean up the update download", it) }
                }
                if (!finished) {
                    runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
                        .onErr { Log.w("UpdateChecker", "Could not remove the update notification", it) }
                }
                _isDownloading.value = false
            }
        }
    }

    private fun installApk(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            setDataAndType(uri, "application/vnd.android.package-archive")
        }
        context.startActivity(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "应用更新",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "应用更新下载进度"
                setShowBadge(false)
            }
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun showDownloadNotification(progress: Int, versionName: String) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.icon_foreground)
            .setContentTitle("正在下载更新 $versionName")
            .setContentText("$progress%")
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun showDownloadCompleteNotification(apkFile: File) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            setDataAndType(uri, "application/vnd.android.package-archive")
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, installIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.icon_foreground)
            .setContentTitle("更新下载完成")
            .setContentText("点击安装")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun showDownloadFailedNotification(reason: String) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.icon_foreground)
            .setContentTitle(context.getString(R.string.app_update_download_failed))
            .setContentText(reason)
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }
}
