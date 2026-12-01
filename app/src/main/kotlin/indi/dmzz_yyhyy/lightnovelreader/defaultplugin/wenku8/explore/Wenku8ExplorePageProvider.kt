package indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.explore

import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.Wenku8Api
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.Wenku8Tags
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.explore.expanedpage.HomeBookExpandPageDataSource
import io.nightfish.lightnovelreader.api.web.explore.AbstractDefaultExplorePageProvider
import java.net.URLEncoder

class Wenku8ExplorePageProvider(
    val host: String,
    val wenku8Api: Wenku8Api
) : AbstractDefaultExplorePageProvider() {
    private val tagQueryOptions =
        mapOf("default" to "", "updated" to "", "popular" to "&v=1", "animated" to "&v=3")

    init {
        registerTapPage(Wenku8HomeExploreTapPage(host, wenku8Api))
        registerTapPage(Wenku8AllExploreTapPage(host, wenku8Api))
        registerTapPage(Wenku8TagsExploreTapPage(host, wenku8Api))

        registerExpandedPage(
            id = "allBook",
            page = HomeBookExpandPageDataSource(
                host = host,
                wenku8Api = wenku8Api,
                title = "轻小说列表",
                filters = wenku8LocalFilters(),
            )
        )
        registerExpandedPage(
            id = "allCompletedBook",
            page = HomeBookExpandPageDataSource(
                host = host,
                wenku8Api = wenku8Api,
                title = "完结全本",
                filters = wenku8LocalFilters(),
                extendedParameters = "&fullflag=1"
            )
        )
        listOf("allvisit", "anime", "lastupdate", "postdate").forEach { id ->
            val nameMap = mapOf(
                Pair("allvisit", "热门轻小说"),
                Pair("anime", "动画化作品"),
                Pair("lastupdate", "今日更新"),
                Pair("postdate", "新书一览"),
            )
            registerExpandedPage(
                id = "${id}Book",
                page = HomeBookExpandPageDataSource(
                    host = host,
                    wenku8Api = wenku8Api,
                    baseUrl = "$host/modules/article/toplist.php",
                    title = (nameMap[id] ?: ""),
                    filters = wenku8LocalFilters(),
                    extendedParameters = "&sort=$id",
                    contentSelector = "#content > table > tbody > tr > td > div"
                )
            )
        }
        Wenku8Tags.names.forEach { tag ->
            registerExpandedPage(
                id = tag,
                page = HomeBookExpandPageDataSource(
                    host = host,
                    wenku8Api = wenku8Api,
                    baseUrl = "$host/modules/article/tags.php",
                    title = tag,
                    filters = wenku8LocalFilters().toMutableList()
                        .apply { add(1, wenku8OrderFilter()) },
                    queryOptions = { options -> tagQueryOptions.getValue(options[wenku8TagOrder]) },
                    extendedParameters = "&t=${URLEncoder.encode(tag, "gb2312")}",
                    contentSelector = "#content > table > tbody > tr:nth-child(2) > td > div"
                )
            )
        }
    }
}