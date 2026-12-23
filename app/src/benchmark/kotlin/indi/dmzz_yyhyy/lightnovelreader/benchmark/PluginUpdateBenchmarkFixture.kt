package indi.dmzz_yyhyy.lightnovelreader.benchmark

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.toMutableStateList
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import indi.dmzz_yyhyy.lightnovelreader.LightNovelReaderApplication
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginSource
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.InstallState
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginDownload
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallRequest
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateChecks
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateSession
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.StorePlugin
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.checkPluginUpdate
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.downloadPluginPackage
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.toInstallCandidate
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.PluginInstallerDialogViewModel
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.navigateToPluginInstallerDialog
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.navigateToPluginUpdate
import indi.dmzz_yyhyy.lightnovelreader.ui.dialog.toInstallRequest
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.InstallStepState
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.MainDestination
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.Navigator
import io.nightfish.lightnovelreader.api.Route
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

private const val BASE_URL = "https://raw.githubusercontent.com/example/plugin/main/"
private const val SHA1_ABC = "a9993e364706816aba3e25717850c26c9cd0d89d"

private fun fixtureClient(content: (String) -> ByteArray?): OkHttpClient =
    OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val bytes = content(request.url.toString())
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (bytes == null) 404 else 200)
            .message("Fixture")
            .body((bytes ?: byteArrayOf()).toResponseBody())
            .build()
    }.build()

private fun updateMetadata() = PluginMetadata(
    packageName = "test.plugin",
    name = "Test",
    version = 1,
    versionName = "1.0",
    author = "Fixture",
    description = "",
    updateUrl = "${BASE_URL}plugin.toml",
    apiVersion = 4,
    hasSignature = true
)

private fun updateManifest() = """
    id = "test.plugin"
    categories = ["novel"]
    target_api = 4
    [release]
    version_code = 2
    version_name = "2.0"
    changelog = '''
    First
    Second'''
    [release.download]
    file = "build/test.lnrp"
    sha1 = "$SHA1_ABC"
    [assets]
    icon = "icon.png"
""".trimIndent()

internal suspend fun verifyPluginUpdate() {
    val installed = updateMetadata()
    val manifest = updateManifest()
    var body: String? = manifest
    val requests = mutableListOf<String>()
    val client = fixtureClient { url ->
        requests.add(url)
        body?.encodeToByteArray()
    }
    for (skip in listOf(
        installed.copy(updateUrl = ""),
        installed.copy(source = PluginSource.InstalledApp)
    )) {
        val result = checkPluginUpdate(skip, client)
        check(result.isOk && result.get() == null)
    }
    val insecure = installed.copy(updateUrl = "http://example.org/plugin.toml")
    check(checkPluginUpdate(insecure, client).getError() is PluginUpdateError.InvalidUrl)
    check(requests.isEmpty())
    val update = checkNotNull(checkPluginUpdate(installed, client).get())
    check(requests == listOf("${BASE_URL}plugin.toml"))
    check(update.info.versionName == "2.0" && update.download.sha1 == SHA1_ABC)
    check(update.info.changelog == "First\nSecond")
    check(update.info.targetApi == 4)
    check(update.info.iconUrl == "${BASE_URL}icon.png")
    check(update.download.url.toString() == "${BASE_URL}build/test.lnrp")
    check(update.expectedVersion == 2)
    for (version in listOf(2, 3)) {
        val result = checkPluginUpdate(installed.copy(version = version), client)
        check(result.isOk && result.get() == null)
    }
    val wrong = installed.copy(packageName = "other.plugin")
    check(checkPluginUpdate(wrong, client).getError() is PluginUpdateError.Mismatch)
    body = manifest.replace(SHA1_ABC, "invalid")
    check(checkPluginUpdate(installed, client).getError() is PluginUpdateError.InvalidManifest)
    body = "[invalid"
    val failure = checkPluginUpdate(installed, client).getError()
    check(failure is PluginUpdateError.InvalidManifest && failure.cause != null)
    val page = installed.copy(updateUrl = "https://github.com/example/plugin/blob/main/plugin.toml")
    body = "<!doctype html><html></html>"
    val beforePage = requests.size
    check(checkPluginUpdate(page, client).getError() is PluginUpdateError.InvalidManifest)
    check(requests.drop(beforePage) == listOf(page.updateUrl))
    body = null
    val before = requests.size
    val error =
        checkPluginUpdate(installed.copy(updateUrl = "${BASE_URL}missing"), client).getError()
    check(error is PluginUpdateError.Http && error.statusCode == 404)
    check(requests.drop(before) == listOf("${BASE_URL}missing"))

    val store = StorePlugin(
        id = installed.packageName,
        name = installed.name,
        author = installed.author,
        summary = "Summary",
        release = StorePlugin.Release("2.0"),
        download = StorePlugin.Download(
            type = "multipart_zip",
            outputFile = "plugin.apk",
            parts = listOf("first", "last").map { StorePlugin.Download.Part(it, BASE_URL + it, 5) }
        )
    )
    val candidate = checkNotNull(store.toInstallCandidate().get())
    check(candidate.download == download("first", "last") && candidate.info.sizeBytes == 10L)
    val single = store.copy(download = store.download.copy(type = "single"))
    check(
        single.toInstallCandidate()
            .get()?.download == PluginDownload.Single("${BASE_URL}first".toHttpUrl())
    )
    check(
        store.copy(download = store.download.copy(parts = emptyList())).toInstallCandidate().isErr
    )
}

internal suspend fun verifyPluginUpdateLimits() {
    val plugin = updateMetadata()
    val limit = 1024 * 1024
    val valid = updateManifest().encodeToByteArray()
    val bytes = valid + ByteArray(limit - valid.size) { 32 }
    check(checkPluginUpdate(plugin, fixtureClient { bytes }).get() != null)
    val large = bytes + 32.toByte()
    val known = checkPluginUpdate(plugin, fixtureClient { large })
    check(known.getError() is PluginUpdateError.ManifestTooLarge)
    val unknown = OkHttpClient.Builder().addInterceptor { chain ->
        val stream = Buffer().write(large)
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("Fixture")
            .body(stream.asResponseBody(contentLength = -1))
            .build()
    }.build()
    check(checkPluginUpdate(plugin, unknown).getError() is PluginUpdateError.ManifestTooLarge)
    val started = CompletableDeferred<Unit>()
    val cancelled = CountDownLatch(1)
    val blocking = blockingClient(started, cancelled)
    withTimeout(3_000) {
        val task = launch {
            checkPluginUpdate(plugin, blocking)
            error("Manifest cancellation was not propagated")
        }
        started.await()
        task.cancelAndJoin()
        check(task.isCancelled && cancelled.count == 0L)
    }
}

internal suspend fun verifyPluginUpdateSession() = withTimeout(8_000) {
    val installed = (1..5).map { index ->
        updateMetadata().copy(packageName = "test.plugin$index", updateUrl = BASE_URL + index)
    }
    val current = installed.toMutableStateList()
    val running = AtomicInteger()
    val peak = AtomicInteger()
    val firstThree = CountDownLatch(3)
    val release = CountDownLatch(1)
    val client = fixtureClient { url ->
        val index = url.substringAfterLast('/').toInt()
        val count = running.incrementAndGet()
        peak.updateAndGet { maxOf(it, count) }
        firstThree.countDown()
        try {
            check(firstThree.await(5, TimeUnit.SECONDS))
            if (index <= 2) check(release.await(6, TimeUnit.SECONDS))
            if (index == 4) null else updateManifest().replace("test.plugin", "test.plugin$index")
                .encodeToByteArray()
        } finally {
            running.decrementAndGet()
        }
    }
    val session = PluginUpdateSession(current::toList, client)
    val observer = launch { session.observeInstalled(installed) }
    val batch = launch { session.checkAll(installed) }
    try {
        session.checks.first { "test.plugin5" in it.updates && "test.plugin4" in it.failures }
        check(!batch.isCompleted)
        current.removeAt(0)
        current[0] = current[0].copy(version = 2)
        release.countDown()
        batch.join()
        check(peak.get() == 3)
        check(session.checks.value.updates.keys == setOf("test.plugin3", "test.plugin5"))
        current.clear()
        Snapshot.sendApplyNotifications()
        session.checks.first { it.updates.isEmpty() && it.failures.isEmpty() }
    } finally {
        release.countDown()
        observer.cancelAndJoin()
    }
}

private fun download(vararg names: String): PluginDownload.MultipartZip =
    PluginDownload.MultipartZip(names.map { (BASE_URL + it).toHttpUrl() })

private fun archive(entryName: String): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        zip.putNextEntry(ZipEntry(entryName))
        zip.write("abc".encodeToByteArray())
        zip.closeEntry()
    }
    return bytes.toByteArray()
}

private suspend fun withDownloadDirectory(cache: File, block: suspend (File) -> Unit) {
    val directory = File(cache, "plugin-update-${System.nanoTime()}")
    check(directory.mkdir())
    try {
        block(directory)
        check(directory.listFiles()?.isEmpty() == true)
    } finally {
        directory.deleteRecursively()
    }
}

internal suspend fun verifyPluginDownload(cache: File) = withDownloadDirectory(cache) { directory ->
    var zip = archive("plugin.apk")
    val client = fixtureClient { url ->
        when (url.removePrefix(BASE_URL)) {
            "single" -> "abc".encodeToByteArray()
            "first" -> zip.copyOfRange(0, zip.size / 2)
            "last" -> zip.copyOfRange(zip.size / 2, zip.size)
            else -> null
        }
    }

    suspend fun fetch(download: PluginDownload) =
        downloadPluginPackage(client, download, directory) {}

    val single = PluginDownload.Single("${BASE_URL}single".toHttpUrl(), SHA1_ABC.uppercase())
    val file = checkNotNull(fetch(single).get())
    check(file.readText() == "abc" && file.delete())
    check(fetch(single.copy(sha1 = "0".repeat(40))).getError() is PluginUpdateError.ChecksumMismatch)
    check(directory.listFiles()?.isEmpty() == true)
    check(fetch(download("first", "missing")).getError() is PluginUpdateError.Http)
    check(directory.listFiles()?.isEmpty() == true)
    val parts = download("first", "last")
    val extracted = checkNotNull(fetch(parts).get())
    check(extracted.readText() == "abc" && extracted.delete())
    check(directory.listFiles()?.isEmpty() == true)
    zip = archive("readme.txt")
    check(fetch(parts).getError() is PluginUpdateError.MissingPackage)
}

internal suspend fun verifyPluginDownloadCancellation(cache: File) =
    withDownloadDirectory(cache) { directory ->
        val started = CompletableDeferred<Unit>()
        val cancelled = CountDownLatch(1)
        val client = blockingClient(started, cancelled)
        withTimeout(3_000) {
            val task = launch {
                downloadPluginPackage(client, download("first", "blocked"), directory) {}
                error("Cancellation was not propagated")
            }
            started.await()
            check(directory.listFiles()?.any { it.extension == "zip" } == true)
            task.cancelAndJoin()
            check(task.isCancelled && cancelled.count == 0L)
        }
    }

internal suspend fun verifyPluginUpdateGuard(context: Context) = withTimeout(8_000L) {
    val app = context.applicationContext as LightNovelReaderApplication
    val plugins = app.pluginManager
    val source = File(context.applicationInfo.sourceDir)
    val wrongPackage = PluginInstallRequest.Update(source, updateMetadata(), 2)
    val failure = plugins.installPlugin(wrongPackage).last()
    check(failure is InstallState.Error && failure.result is PluginUpdateError.Mismatch)

    val installed = updateMetadata().copy(packageName = context.packageName)
    val destination = MainDestination.Settings
    val navigator = Navigator(
        mutableIntStateOf(destination.index),
        mapOf(destination to NavBackStack<NavKey>(destination.route))
    )
    navigator.navigateToPluginUpdate(installed.packageName)
    val sheet = navigator.currentRoute
    check(sheet is Route.PluginUpdate && sheet.packageName == installed.packageName)
    check(Json.decodeFromString<Route.PluginUpdate>(Json.encodeToString(sheet)) == sheet)
    check(navigator.popBackStack())
    navigator.navigateToPluginInstallerDialog(PluginInstallRequest.Update(source, installed, 2))
    val dialog = navigator.currentRoute
    check(dialog is Route.PluginUpdateInstallerDialog)
    val route =
        Json.decodeFromString<Route.PluginUpdateInstallerDialog>(Json.encodeToString(dialog))
    check(
        route == Route.PluginUpdateInstallerDialog(
            Uri.fromFile(source).toString(),
            installed.packageName,
            2
        )
    )

    val client = fixtureClient {
        updateManifest().replace("test.plugin", installed.packageName).encodeToByteArray()
    }
    val update = checkNotNull(checkPluginUpdate(installed, client).get())
    val checks = PluginUpdateChecks(updates = mapOf(installed.packageName to update))
    val request = checkNotNull(route.toInstallRequest(source, checks).get())
    check(request.installed === installed && request.expectedVersion == 2 && request.file == source)
    val stale = plugins.installPlugin(request).last()
    check(stale is InstallState.Error && stale.result is PluginUpdateError.Stale)
    val changed = route.copy(expectedVersion = 3)
    check(changed.toInstallRequest(source, checks).getError() is PluginUpdateError.Stale)

    // 包名相符但检查结果已失效，确认后也不能转为首次安装。
    val installer = PluginInstallerDialogViewModel(app, plugins, app.pluginUpdateCheckRepository)
    try {
        withContext(Dispatchers.Main) { installer.setUpdate(route) }
        while (installer.uiState.installStep == InstallStepState.Working) delay(20)
        check(installer.uiState.installStep == InstallStepState.AwaitingDecision)
        withContext(Dispatchers.Main) { installer.respondUserDecision(true) }
        while (installer.uiState.installStep != InstallStepState.Completed) delay(20)
        withContext(Dispatchers.Main) {
            check(!installer.uiState.installCompletedSuccess)
            val expected = context.getString(
                R.string.plugin_install_failed_with_reason,
                context.getString(R.string.plugin_update_unavailable)
            )
            check(installer.uiState.installCompletedMessage == expected)
        }
        check(plugins.allPluginList.none { it.packageName == context.packageName })
    } finally {
        withContext(NonCancellable + Dispatchers.Main) { installer.onCancelOperation() }
    }
}

internal suspend fun verifyPluginInstallCancellation(context: Context) = withTimeout(8_000L) {
    val app = context.applicationContext as LightNovelReaderApplication
    val plugins = app.pluginManager
    val directory = plugins.pluginsTempDir.apply { mkdirs() }
    val original = checkNotNull(directory.listFiles()).toSet()
    val source = File.createTempFile("store_", ".lnrp", directory)
    val installer = PluginInstallerDialogViewModel(app, plugins, app.pluginUpdateCheckRepository)
    try {
        // 使用测试宿主自身的 APK 进入真实确认步骤，不执行安装。
        File(context.applicationInfo.sourceDir).copyTo(source, overwrite = true)
        withContext(Dispatchers.Main) { installer.setSource(Uri.fromFile(source).toString()) }
        while (installer.uiState.installStep == InstallStepState.Working) delay(20)
        check(installer.uiState.installStep == InstallStepState.AwaitingDecision)
        check(installer.uiState.installInfo?.packageName == context.packageName)
        check(!source.exists())
        val copy = (checkNotNull(directory.listFiles()).toSet() - original).single()
        check(copy.name.startsWith("install_") && copy.length() > 0)
        withContext(Dispatchers.Main) { installer.onCancelOperation() }
        while (copy.exists()) delay(20)
        check(checkNotNull(directory.listFiles()).toSet() == original)
    } finally {
        if (installer.uiState.closeSignal == 0) {
            withContext(NonCancellable + Dispatchers.Main) { installer.onCancelOperation() }
        }
        if (source.exists()) check(source.delete())
    }
}

private fun blockingClient(
    started: CompletableDeferred<Unit>,
    cancelled: CountDownLatch
): OkHttpClient =
    fixtureClient { url ->
        if (url.endsWith("/first")) return@fixtureClient "partial".encodeToByteArray()
        started.complete(Unit)
        check(cancelled.await(5, TimeUnit.SECONDS))
        throw IOException("Call cancelled")
    }.newBuilder().eventListener(object : EventListener() {
        override fun canceled(call: Call) {
            cancelled.countDown()
        }
    }).build()
