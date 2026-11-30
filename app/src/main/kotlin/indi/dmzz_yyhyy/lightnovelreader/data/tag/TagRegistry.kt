package indi.dmzz_yyhyy.lightnovelreader.data.tag

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.tag.CommonTags
import io.nightfish.lightnovelreader.api.tag.TagRegistrar
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRegistry @Inject constructor() {
    private data class Registration<T>(val owner: PluginScope, val value: T)

    internal data class Snapshot(
        val children: Map<Identifier.Tag, List<Identifier.Tag>>,
        val queries: Map<String, suspend (Set<Identifier.Tag>) -> List<Identifier>>
    )

    private val lock = Any()
    private val definitions = linkedMapOf<Identifier.Tag, Registration<Set<Identifier.Tag>>>()
    private val queries =
        linkedMapOf<String, Registration<suspend (Set<Identifier.Tag>) -> List<Identifier>>>()
    private val names =
        mutableStateOf<List<Registration<(Identifier.Tag) -> (@Composable () -> String)?>>>(
            emptyList()
        )
    private val builtinTypes = setOf(
        Identifier.Tag.TYPE,
        Identifier.Book.TYPE,
        Identifier.Plugin.TYPE,
        Identifier.DataSource.TYPE
    )

    init {
        registrar(HostPluginScope()).apply {
            registerTag(CommonTags.novel)
            registerTag(CommonTags.lightNovel, setOf(CommonTags.novel))
            registerTag(CommonTags.comic)
            registerNameResolver { tag ->
                val label = when (tag) {
                    CommonTags.novel -> R.string.tag_novel
                    CommonTags.lightNovel -> R.string.tag_light_novel
                    CommonTags.comic -> R.string.tag_comic
                    else -> return@registerNameResolver null
                }
                val name: @Composable () -> String = { stringResource(label) }
                name
            }
        }
    }

    internal fun registrar(scope: PluginScope): TagRegistrar = ScopedRegistrar(scope)

    internal fun snapshot(): Snapshot = synchronized(lock) {
        val children = linkedMapOf<Identifier.Tag, MutableList<Identifier.Tag>>()
        definitions.forEach { (tag, definition) ->
            if (!definition.owner.isActive) return@forEach
            definition.value.forEach { parent ->
                children.getOrPut(parent) { mutableListOf() }.add(tag)
            }
        }
        Snapshot(children, queries.filterValues { it.owner.isActive }.mapValues { it.value.value })
    }

    @Composable
    internal fun getName(tag: Identifier.Tag): String {
        for (registration in names.value) {
            if (!registration.owner.isActive) continue
            val name = registration.value(tag) ?: continue
            return name()
        }
        return tag.id
    }

    private inner class ScopedRegistrar(private val scope: PluginScope) : TagRegistrar {
        override fun registerTag(tag: Identifier.Tag, parents: Set<Identifier.Tag>) {
            scope.register(this@TagRegistry, { removeScope(scope) }) {
                synchronized(lock) {
                    require(tag !in definitions) { "Tag is already registered: $tag" }
                    val parentTags = parents.toSet()
                    val pending = ArrayDeque(parentTags)
                    val visited = mutableSetOf<Identifier.Tag>()
                    while (pending.isNotEmpty()) {
                        val parent = pending.removeFirst()
                        require(parent != tag) { "Tag parents form a cycle: $tag" }
                        if (visited.add(parent)) {
                            definitions[parent]?.value?.let(pending::addAll)
                        }
                    }
                    definitions[tag] = Registration(scope, parentTags)
                }
            }
        }

        override fun registerQuery(
            type: String,
            query: suspend (Set<Identifier.Tag>) -> List<Identifier>
        ) {
            scope.register(this@TagRegistry, { removeScope(scope) }) {
                synchronized(lock) {
                    require(type.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid identifier type: $type" }
                    require(type !in builtinTypes && type !in queries) {
                        "Tag query is already registered for type: $type"
                    }
                    queries[type] = Registration(scope, query)
                }
            }
        }

        override fun registerNameResolver(resolver: (Identifier.Tag) -> (@Composable () -> String)?) {
            scope.register(this@TagRegistry, { removeScope(scope) }) {
                synchronized(lock) {
                    names.value = listOf(Registration(scope, resolver)) + names.value
                }
            }
        }
    }

    private fun removeScope(scope: PluginScope) {
        synchronized(lock) {
            definitions.values.removeAll { it.owner === scope }
            queries.values.removeAll { it.owner === scope }
            names.value = names.value.filterNot { it.owner === scope }
        }
    }
}
