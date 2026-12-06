package indi.dmzz_yyhyy.lightnovelreader.data.update

import android.util.Log
import androidx.compose.ui.util.fastFilter
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onErr
import indi.dmzz_yyhyy.lightnovelreader.utils.md.HtmlToMdUtil
import kotlinx.coroutines.flow.MutableStateFlow
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/***
 * Github的更新源获取
 * 我们知道github api
 * 但是为了可以让github加速生效(大多数加速方案不支持github api), 我们被迫选择解析网页
 */
object GithubParser {
    private val versionCodeRegex = Regex("versionCode = (.*)")
    private val versionNameRegex = Regex("versionName = (.*)")
    private val regex = Regex("([0-9]*\\.[0-9]*\\.[0-9]*\\.[0-9]*).*[^.]github.com\\n")
    private const val RAW_HOST = "https://github.com"
    private const val PROXY_HOST = "https://dgithub.xyz"
    private var host = RAW_HOST
    private fun updateHost(): String {
        for (candidate in listOf(host, RAW_HOST, PROXY_HOST)) {
            val probe = runSuspendCatching { Jsoup.connect(candidate).timeout(1500).get() }
                .onErr { Log.w("GithubParser", "GitHub host probe failed for $candidate", it) }
            if (probe.isOk) return candidate
        }
        val address = runSuspendCatching {
            Jsoup
                .connect("https://gh-proxy.com/raw.githubusercontent.com/frankwuzp/github-host/main/hosts")
                .ignoreContentType(true)
                .get()
                .outputSettings(
                    Document.OutputSettings()
                        .prettyPrint(false)
                        .syntax(Document.OutputSettings.Syntax.xml)
                )
                .toString()
                .let(regex::find)
                ?.groups
                ?.get(1)
                ?.value
        }.onErr { Log.w("GithubParser", "GitHub hosts lookup failed", it) }.get()
        return address?.let { "http://$it" } ?: RAW_HOST
    }

    private class MissingReleaseMetadata(message: String) : IOException(message)

    class GithubRelease(
        override val version: Int,
        override val versionName: String,
        override val releaseNotes: String,
        override val downloadUrl: String,
        override val downloadFileProgress: ((File, File) -> Unit)? = null
    ) : Release

    private fun progressReleasePage(url: String, updatePhase: MutableStateFlow<String>): Result<Release, Throwable> =
        runSuspendCatching {
            val releaseDocument = Jsoup
                .connect(url)
                .also {
                    if (url.startsWith("http://")) it.header("Host", "github.com")
                }
                .get()
            updatePhase.tryEmit("GitHub步骤: 获取apk下载链接")
            val downloadUrl = releaseDocument
                .select("include-fragment")
                .fastFilter { it.attr("src").contains("releases") }
                .first()
                .attr("src")
                .replace("https://github.com", host)
                .let(Jsoup::connect)
                .header("Host", "github.com")
                .get()
                .select("""a[href^="/dmzz-yyhyy/LightNovelReader/releases/download/"]""")
                .map { it.attr("href") }
                .firstOrNull { it.endsWith("apk") }
                ?.let { "https://gh-proxy.com/github.com$it" }
                ?: return@runSuspendCatching Err(MissingReleaseMetadata("GitHub release contains no APK download"))
            updatePhase.tryEmit("GitHub步骤: 拉取远程分支版本号")
            val gradle = releaseDocument
                .select("""a[href^="/dmzz-yyhyy/LightNovelReader/tree/"]""")
                .attr("href")
                .replace("/dmzz-yyhyy/LightNovelReader/tree/", "")
                .let { "https://gh-proxy.com/raw.githubusercontent.com/dmzz-yyhyy/LightNovelReader/refs/tags/$it/app/build.gradle.kts" }
                .let(Jsoup::connect)
                .ignoreContentType(true)
                .get()
                .outputSettings(
                    Document.OutputSettings()
                        .prettyPrint(false)
                        .syntax(Document.OutputSettings.Syntax.xml)
                )
                .toString()
            val versionCode = versionCodeRegex.find(gradle)?.groups?.get(1)?.value?.replace("_", "")?.toInt()
                ?: return@runSuspendCatching Err(MissingReleaseMetadata("GitHub release is missing a version code"))
            val versionName = versionNameRegex.find(gradle)?.groups?.get(1)?.value
                ?: return@runSuspendCatching Err(MissingReleaseMetadata("GitHub release is missing a version name"))
            updatePhase.tryEmit("GitHub步骤: 解析更新日志")
            val releaseNotes = releaseDocument.selectFirst("div.markdown-body").toString()
                .let(HtmlToMdUtil::convertHtml)
            Ok(GithubRelease(versionCode, versionName, releaseNotes, downloadUrl))
        }.flatten()

    private fun latestRelease(path: String, updatePhase: MutableStateFlow<String>): Result<Release, Throwable> =
        runSuspendCatching {
            System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
            host = updateHost()
            val release = Jsoup
                .connect(host + path)
                .also {
                    if (host.startsWith("http://")) it.header("Host", "github.com")
                }
                .get()
                .selectFirst("""a[href^="/dmzz-yyhyy/LightNovelReader/releases/tag/"]""")
                ?: return@runSuspendCatching Err(IOException("GitHub page does not contain a release link"))
            updatePhase.tryEmit("GitHub步骤: 获取最新Release")
            progressReleasePage(host + release.attr("href"), updatePhase)
        }.flatten()

    object ReleaseParser : UpdateParser {
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> =
            latestRelease("/dmzz-yyhyy/LightNovelReader", updatePhase)
    }

    object DevelopmentParser : UpdateParser {
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> =
            latestRelease("/dmzz-yyhyy/LightNovelReader/releases", updatePhase)
    }

    object CIParser : UpdateParser {
        private const val URL = "/dmzz-yyhyy/LightNovelReader/actions/workflows/marge.yml"
        private val prIdRegex = Regex("Merge pull request #([0-9]*)")
        override fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable> = runSuspendCatching {
            System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
            host = updateHost()
            updatePhase.tryEmit("GitHub步骤: 获取最新Release")
            updatePhase.tryEmit("GitHub步骤: 拉取远程分支版本号")
            val gradle = Jsoup
                .connect("https://gh-proxy.com/raw.githubusercontent.com/dmzz-yyhyy/LightNovelReader/refs/heads/refactoring/app/build.gradle.kts")
                .ignoreContentType(true)
                .get()
                .outputSettings(
                    Document.OutputSettings()
                        .prettyPrint(false)
                        .syntax(Document.OutputSettings.Syntax.xml)
                )
                .toString()
            val versionCode =
                versionCodeRegex.find(gradle)?.groups?.get(1)?.value?.replace("_", "")?.toInt()
                    ?: return@runSuspendCatching Err(IOException("GitHub CI build is missing a version code"))
            val versionName =
                versionNameRegex.find(gradle)?.groups?.get(1)?.value?.replace("\"", "")
                    ?: return@runSuspendCatching Err(IOException("GitHub CI build is missing a version name"))
            val connection = Jsoup.connect(host + URL)
            if (host.startsWith("http://")) {
                connection.header("Host", "github.com")
            }
            val document = connection.get()
            updatePhase.tryEmit("Github步骤: 获取apk下载链接")
            val apkLinkElement = document.select(
                "div[id^=check_suite_]:contains(ReleaseApkBuild) > div > div.d-table-cell.v-align-top.col-11.col-md-6.position-relative > a"
            ).first() ?: return@runSuspendCatching Err(IOException("GitHub CI build is missing an artifact link"))
            val actionUrl = "https://nightly.link" + apkLinkElement.attr("href")
            val fileDocument = Jsoup.connect(actionUrl).get()
            val apkDownloadHref = fileDocument
                .select("body > article > table > tbody > tr > td > a")
                .attr("href")
            if (apkDownloadHref.isBlank()) {
                return@runSuspendCatching Err(IOException("GitHub CI build contains no APK download"))
            }
            val downloadFileProgress: ((File, File) -> Unit) = { zipFile, targetApk ->
                ZipFile(zipFile).use { zip ->
                    val apkEntry = zip.entries().asSequence()
                        .filterNot { it.isDirectory }
                        .find { entry ->
                            entry.name.endsWith(".apk") &&
                                    "release" in entry.name
                        }

                        ?: throw IOException("failed to extract apk file from archive [${zipFile.name}]")

                    targetApk.parentFile?.mkdirs()
                    if (targetApk.exists()) targetApk.delete()

                    zip.getInputStream(apkEntry).use { input ->
                        targetApk.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
            updatePhase.tryEmit("GitHub步骤: 获取更新日志")

            val spanText = document.select("span").text()
            val prId = prIdRegex.find(spanText)?.groups?.get(1)?.value

            val prUrl = prId?.let { "$host/dmzz-yyhyy/LightNovelReader/pull/$it" }
            val prConnection = prUrl?.let { Jsoup.connect(it) }
            if (host.startsWith("http://")) {
                prConnection?.header("Host", "github.com")
            }

            val taskListElement = prConnection?.get()?.select(
                "#discussion_bucket > div > div.Layout-main > div > div.js-discussion.ml-0.pl-0.ml-md-6.pl-md-3 > div.TimelineItem.TimelineItem--condensed.pt-0.js-comment-container.js-socket-channel.js-updatable-content.js-command-palette-pull-body > div.timeline-comment-group.js-minimizable-comment-group.js-targetable-element.TimelineItem-body.my-0 > div > div:nth-child(2) > div > task-lists > div"
            )?.toString()

            val releaseNotes = taskListElement
                ?.let(HtmlToMdUtil::convertHtml)
                ?.let { "**注意! 这是一个由 GitHub Actions 构建出来的版本, 此版本未经过严格测试**\n\n$it" }

            updatePhase.tryEmit("GitHub步骤: 比对版本号")
            val latestRelease: Result<Release?, Throwable> = ReleaseParser.parser(MutableStateFlow(""))
            val stable = latestRelease.getOrElse { error ->
                if (error !is MissingReleaseMetadata) return@runSuspendCatching Err(error)
                Log.w("GithubParser", "Could not compare the CI build with the latest release", error)
                null
            }
            if (stable != null && stable.version >= versionCode) {
                Ok(stable)
            } else {
                val notes = releaseNotes
                    ?: return@runSuspendCatching Err(IOException("GitHub CI build is missing release notes"))
                Ok(GithubRelease(versionCode, versionName, notes, apkDownloadHref, downloadFileProgress))
            }
        }.flatten()
    }
}
