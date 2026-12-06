package indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getOrElse
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.book.BookRequestDispatcher
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.explore.Wenku8ExplorePageProvider
import indi.dmzz_yyhyy.lightnovelreader.utils.ImageUtils
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.logging.ANDROID
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.nightfish.lightnovelreader.api.Route
import io.nightfish.lightnovelreader.api.book.BookInformation
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.book.Volume
import io.nightfish.lightnovelreader.api.book.WordCount
import io.nightfish.lightnovelreader.api.content.component.data.ImageComponentData
import io.nightfish.lightnovelreader.api.error.WebRequestError
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.tag.TagRegistrar
import io.nightfish.lightnovelreader.api.util.Cache
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSource
import io.nightfish.lightnovelreader.api.web.explore.ExplorePageProvider
import io.nightfish.lightnovelreader.api.web.search.SearchProvider
import io.nightfish.lightnovelreader.ktor.browser.BrowserRequest
import io.nightfish.lightnovelreader.ktor.browser.WebViewBrowserSession
import io.nightfish.lightnovelreader.ktor.browser.browserResponseDecoders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.EOFException
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.select.Elements
import java.net.ConnectException
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@WebDataSource(
    "Wenku8",
    "LightNovelReader for wenku8.net"
)
class Wenku8Api(
    context: Context,
    tagRegistrar: TagRegistrar,
    private val pluginScope: PluginScope
) : WebBookDataSource {
    @Suppress("PropertyName")
    val StripConnectionHeader = createClientPlugin("StripConnectionHeader") {
        onRequest { request, _ ->
            request.headers.remove(HttpHeaders.Connection)
        }
    }
    private val browserSession = WebViewBrowserSession(context) { domain ->
        if (domain in setOf("www.wenku8.net", "www.wenku8.cc", "www.wenku8.com")) wenku8Cookies()
        else emptyMap()
    }
    val ktorClient = HttpClient(OkHttp) {
        install(BrowserRequest) {
            secFetchSite = "same-origin"
            headersProvider = { url -> browserSession.headersFor(url) }
            cookieProvider = { url -> browserSession.cookieHeaderFor(url) }
        }
        install(ContentEncoding) {
            gzip()
            deflate()
            browserResponseDecoders()
        }
        install(StripConnectionHeader)
        install(HttpRequestRetry) {
            retryOnServerErrors(maxRetries = 3)
            exponentialDelay()
            retryOnExceptionIf { _, cause ->
                cause is EOFException || cause is ConnectException
            }
        }
        install(HttpTimeout)
        install(Logging) {
            logger = Logger.ANDROID
            level = LogLevel.HEADERS
            sanitizeHeader { header ->
                header.equals("Cookie", ignoreCase = true) ||
                        header.equals("Set-Cookie", ignoreCase = true) ||
                        header.equals("Authorization", ignoreCase = true)
            }
        }
    }
    private val hosts =
        listOf("https://www.wenku8.cc", "https://www.wenku8.net", "https://www.wenku8.com")
    var host = hosts[0]
    private val bookRequestDispatcher = BookRequestDispatcher(host, this)
    private val isOffLineStateFlow = MutableStateFlow(false)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val requestLimiter = Semaphore(3)
    private var pollingJob: Job? = null
    private val titleRegex = Regex("(.*) ?[(（](.*)[)）] ?$")
    override val cache = Cache(
        timeout = 2 * 60 * 60 * 1000
    )
    override val permits = 5

    @Synchronized
    override fun onLoad() {
        if (pollingJob?.isActive == true) return
        pollingJob = pluginScope.coroutineScope.launch(Dispatchers.IO) {
            while (currentCoroutineContext().isActive) {
                offLine = isOffLine()
                isOffLineStateFlow.emit(offLine)
                if (offLine) delay(20.seconds)
                else delay(5.minutes)
            }
        }
    }

    override var offLine: Boolean = true

    override val isOffLineFlow = isOffLineStateFlow

    fun wenku8Cookies(): Map<String, String> = mapOf(
        "jieqiUserInfo" to "jieqiUserId=1125456,jieqiUserName=yyhyy,jieqiUserGroup=3,jieqiUserVip=0,jieqiUserPassword=eb62861281462fd923fb99218735fef0,jieqiUserName_un=yyhyy,jieqiUserHonor_un=&#x4E2D;&#x7EA7;&#x4F1A;&#x5458;,jieqiUserGroupName_un=&#x666E;&#x901A;&#x4F1A;&#x5458;,jieqiUserLogin=1739294499",
        "jieqiVisitInfo" to "jieqiUserLogin=1739294499,jieqiUserId=1125456",
    )

    private suspend fun getPage(url: String): HttpResponse {
        if (Url(url).host != "www.wenku8.net") return ktorClient.get(url)
        browserSession.establish("https://www.wenku8.net/login.php")
        val response = ktorClient.get(url)
        if (response.status.value != 403) return response
        response.bodyAsText()
        browserSession.establish("https://www.wenku8.net/login.php", force = true)
        return ktorClient.get(url)
    }

    suspend fun anyTrue(
        tasks: List<suspend () -> Boolean>
    ): Boolean = coroutineScope {
        val deferredList = tasks.map { task ->
            async {
                task()
            }
        }.toMutableList()

        try {
            while (deferredList.isNotEmpty()) {
                val (finished, value) = select {
                    deferredList.forEach { deferred ->
                        deferred.onAwait { result ->
                            deferred to result
                        }
                    }
                }

                deferredList.remove(finished)

                if (value) {
                    deferredList.forEach { it.cancel() }
                    return@coroutineScope true
                }
            }

            false
        } finally {
            deferredList.forEach { it.cancel() }
        }
    }

    override suspend fun isOffLine(): Boolean = withContext(Dispatchers.IO) {
        suspend fun webSite(index: Int): Boolean = runSuspendCatching {
            val status = getPage(hosts[index] + "/login.php").status
            check(status.isSuccess()) { "Wenku8 site check returned HTTP ${status.value}" }
            true
        }
            .getOrElse { error ->
                Log.w("Wenku8", "Site check failed for ${hosts[index]}", error)
                false
            }
            .also {
                if (it) {
                    host = hosts[index]
                }
            }
        return@withContext !anyTrue(
            listOf(
                { webSite(0) },
                { webSite(1) },
                { webSite(2) },
            )
        )
    }

    override val id = Wenku8Tags.source

    init {
        pluginScope.onClose { ktorClient.close() }
        Wenku8Tags.register(tagRegistrar)
    }

    override suspend fun getBookInformation(id: Identifier.Book) =
        bookRequestDispatcher.getBookInformation(id.id)

    override suspend fun getBookVolumes(id: Identifier.Book) =
        bookRequestDispatcher.getBookVolumes(id.id)

    override suspend fun getChapterContent(chapterId: Identifier.Chapter, bookId: Identifier.Book) =
        bookRequestDispatcher.getChapterContent(chapterId.id, bookId.id)

    override val searchProvider: SearchProvider = Wenku8SearchProvider(bookRequestDispatcher)
    override val explorePageProvider: ExplorePageProvider = Wenku8ExplorePageProvider(host, this)


    override fun progressBookTagClick(tag: Identifier.Tag) =
        Wenku8Tags.sourceName(tag)?.let { Route.Main.Explore.Expanded(it) }

    override suspend fun getCoverUriInVolume(
        bookId: Identifier.Book,
        volume: Volume,
        volumeChapterContentMap: MutableMap<Identifier.Chapter, ChapterContent>,
        context: Context
    ): Uri? {
        return volume.chapters
            .find { it.title.endsWith("插图") }
            ?.let { chapterInformation ->
                val chapterContent = volumeChapterContentMap[chapterInformation.id] ?: return null
                chapterContent.content["components"]?.jsonArray
                    ?.mapNotNull { it.jsonObject }
                    ?.filter {
                        it["id"]?.jsonPrimitive?.content == ImageComponentData.id.toString()
                    }
                    ?.forEach {
                        val uri = it["data"]?.jsonObject["uri"]?.jsonPrimitive?.content?.toUri()
                            ?: return null
                        val bitmap = ImageUtils.uriToBitmap(uri, context).get() ?: return@forEach
                        if (bitmap.height > bitmap.width) return uri
                    }
                return null
            }
    }

    fun getBookInformationListFromBookCards(elements: Elements): List<Pair<String, Result<BookInformation, WebRequestError>>> =
        elements
            .mapNotNull { element ->
                if (element.text().contains("因版权问题")) {
                    val id = element
                        .selectFirst("div > div:nth-child(1) > a")
                        ?.attr("href")
                        ?.replace("/book/", "")
                        ?.replace(".htm", "") ?: return@mapNotNull null
                    val titleGroup = element.selectFirst("div > div:nth-child(1) > a")
                        ?.attr("title")
                        ?.let { it1 -> titleRegex.find(it1)?.groups }
                    val title = titleGroup?.get(1)?.value
                        ?: element.selectFirst("div > div:nth-child(1) > a")
                            ?.attr("title") ?: ""
                    id to Err(WebRequestError("版权错误", "由于「$title」为Wenku8的版权"))
                } else {
                    val id = element.selectFirst("div > div:nth-child(1) > a")
                        ?.attr("href")
                        ?.replace("/book/", "")
                        ?.replace(".htm", "") ?: ""
                    val titleGroup = element.selectFirst("div > div:nth-child(1) > a")
                        ?.attr("title")
                        ?.let { it1 -> titleRegex.find(it1)?.groups }
                    id to BookInformation(
                        id = this.id.child(Identifier::Book, id),
                        title = titleGroup?.get(1)?.value
                            ?: element.selectFirst("div > div:nth-child(1) > a")
                                ?.attr("title") ?: "",
                        subtitle = titleGroup?.get(2)?.value ?: "",
                        coverUri = element.selectFirst("div > div:nth-child(1) > a > img")
                            ?.attr("src")?.toUri() ?: Uri.EMPTY,
                        author = element.selectFirst("div > div:nth-child(2) > p:nth-child(2)")
                            ?.text()?.split("/")?.getOrNull(0)
                            ?.split(":")?.getOrNull(1) ?: "",
                        description = element.selectFirst("div > div:nth-child(2) > p:nth-child(5)")
                            ?.text()?.replace("简介:", "") ?: "",
                        tags = Wenku8Tags.fromNames(
                            element.selectFirst("div > div:nth-child(2) > p:nth-child(4) > span")
                                ?.text()?.split(" ").orEmpty()
                        ),
                        publishingHouse = element.selectFirst("div > div:nth-child(2) > p:nth-child(2)")
                            ?.text()?.split("/")?.getOrNull(1)
                            ?.split(":")?.getOrNull(1) ?: "",
                        wordCount = WordCount(
                            element.selectFirst("div > div:nth-child(2) > p:nth-child(3)")
                                ?.text()?.split("/")?.getOrNull(1)
                                ?.split(":")?.getOrNull(1)
                                ?.replace("K", "")?.toInt()?.times(1000) ?: -1
                        ),
                        lastUpdated = element.selectFirst("div > div:nth-child(2) > p:nth-child(3)")
                            ?.text()?.split("/")?.getOrNull(0)
                            ?.split(":")?.getOrNull(1)
                            ?.let {
                                LocalDate.parse(it, dateTimeFormatter)
                            }
                            ?.atStartOfDay() ?: LocalDateTime.MIN,
                        isComplete = element.selectFirst("div > div:nth-child(2) > p:nth-child(3)")
                            ?.text()?.split("/")?.getOrNull(2) == "已完结"
                    ).let { Ok(it) }
                }
            }

    suspend fun getWithWenku8Cookie(url: String): Result<Document, Throwable> = withContext(Dispatchers.IO) {
        requestLimiter.withPermit {
            runSuspendCatching {
                val response = getPage(url)
                check(response.status.isSuccess()) {
                    "Wenku8 returned HTTP ${response.status.value} for $url"
                }
                val res = response.bodyAsText(Charset.forName("GBK"))
                Jsoup.parse(res).outputSettings(
                    Document.OutputSettings()
                        .prettyPrint(false)
                        .syntax(Document.OutputSettings.Syntax.xml)
                )
            }
        }
    }
}
