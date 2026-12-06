package indi.dmzz_yyhyy.lightnovelreader.data.update

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import indi.dmzz_yyhyy.lightnovelreader.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * LNR API 更新源
 * 通过 LNR API 获取更新信息
 */
object APIParser {
    private const val BASE_URL = "https://lnr.nariko.org"
    private const val API_PATH = "/api/update"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    class APIRelease(
        override val version: Int,
        override val versionName: String,
        override val releaseNotes: String,
        override val downloadUrl: String,
        override val downloadFileProgress: ((File, File) -> Unit)? = null
    ) : Release

    private fun fetchUpdate(
        channel: String,
        updatePhase: MutableStateFlow<String>,
        allowZipFallback: Boolean = false
    ): Result<Release, Throwable> = runSuspendCatching {
        updatePhase.tryEmit("API步骤: 正在请求 $channel 频道更新信息")
        val request = Request.Builder()
            .url("$BASE_URL$API_PATH?channel=$channel&ref=lnr-app&ver=${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json")
            .get()
            .build()
        val responseBody = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@runSuspendCatching Err(IOException("HTTP ${response.code}"))
            }
            response.body.string()
        }

        updatePhase.tryEmit("API步骤: 解析更新信息")
        val json = JSONObject(responseBody)

        if (json.has("error")) {
            return@runSuspendCatching Err(IOException(json.getString("error")))
        }

        val versionCode = json.getInt("version_code")
        val versionName = json.getString("version")
        val releaseNotes = json.getString("release_notes")

        updatePhase.tryEmit("API步骤: 获取下载链接")
        val artifacts = json.getJSONArray("artifacts")
        var downloadUrl: String? = null
        var isZip = false
        for (i in 0 until artifacts.length()) {
            val artifact = artifacts.getJSONObject(i)
            if (artifact.getString("name").endsWith(".apk")) {
                downloadUrl = artifact.getString("download_url")
                break
            }
        }
        if (downloadUrl == null && allowZipFallback) {
            for (i in 0 until artifacts.length()) {
                val artifact = artifacts.getJSONObject(i)
                val contentType = artifact.optString("content_type", "")
                if (contentType.contains("zip")) {
                    downloadUrl = artifact.getString("download_url")
                    isZip = true
                    break
                }
            }
        }

        if (downloadUrl == null) {
            return@runSuspendCatching Err(IOException("No suitable update artifact in the API response"))
        }

        val downloadFileProgress: ((File, File) -> Unit)? = if (isZip) { zipFile, targetApk ->
            ZipFile(zipFile).use { zip ->
                val apkEntry = zip.entries().asSequence()
                    .filterNot { it.isDirectory }
                    .find { entry ->
                        entry.name.endsWith(".apk") &&
                                "release" in entry.name
                    }
                    ?: throw IOException("在压缩包 [${zipFile.name}] 中未找到 APK 文件")

                targetApk.parentFile?.mkdirs()
                if (targetApk.exists()) targetApk.delete()

                zip.getInputStream(apkEntry).use { input ->
                    targetApk.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        } else null

        updatePhase.tryEmit("API步骤: 更新信息获取完成")
        Ok(APIRelease(versionCode, versionName, releaseNotes, downloadUrl, downloadFileProgress))
    }.flatten()

    object StableParser : UpdateParser {
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> {
            return fetchUpdate("stable", updatePhase)
        }
    }

    object BetaParser : UpdateParser {
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> {
            return fetchUpdate("beta", updatePhase)
        }
    }

    object UnstableParser : UpdateParser {
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> {
            return fetchUpdate("unstable", updatePhase, allowZipFallback = true)
        }
    }
}