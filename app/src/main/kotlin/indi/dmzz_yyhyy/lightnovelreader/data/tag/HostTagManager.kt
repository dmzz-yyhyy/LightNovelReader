package indi.dmzz_yyhyy.lightnovelreader.data.tag

import androidx.compose.runtime.Composable
import dagger.Lazy
import indi.dmzz_yyhyy.lightnovelreader.data.local.LocalBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.tag.TagManager
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HostTagManager @Inject constructor(
    private val registry: TagRegistry,
    private val books: LocalBookDataSource,
    private val plugins: Lazy<PluginManager>,
    private val dataSources: WebBookDataSourceManager
) : TagManager {
    override suspend fun get(
        tag: Identifier.Tag,
        expand: Boolean,
        type: String?
    ): List<Identifier> {
        val snapshot = registry.snapshot()
        val tags = linkedSetOf(tag)
        if (expand) {
            val pending = ArrayDeque(listOf(tag))
            while (pending.isNotEmpty()) {
                snapshot.children[pending.removeFirst()].orEmpty().forEach { child ->
                    if (tags.add(child)) pending.addLast(child)
                }
            }
        }

        val identifiers = linkedSetOf<Identifier>()
        if (!expand && (type == null || type == Identifier.Tag.TYPE)) {
            identifiers.addAll(snapshot.children[tag].orEmpty())
        }
        if (type == null || type == Identifier.Book.TYPE) {
            identifiers.addAll(books.getBooksByTags(tags))
        }
        if (type == null || type == Identifier.Plugin.TYPE) {
            identifiers.addAll(plugins.get().getPluginsByTags(tags))
        }
        if (type == null || type == Identifier.DataSource.TYPE) {
            identifiers.addAll(dataSources.getDataSourcesByTags(tags))
        }

        val readOnlyTags = Collections.unmodifiableSet(tags)
        snapshot.queries.forEach { (queryType, query) ->
            if (type == null || type == queryType) {
                val result = query(readOnlyTags)
                require(result.all { it.type == queryType }) {
                    "Tag query returned identifiers outside type: $queryType"
                }
                identifiers.addAll(result)
            }
        }
        return identifiers.toList()
    }

    @Composable
    override fun getName(tag: Identifier.Tag): String = registry.getName(tag)
}
