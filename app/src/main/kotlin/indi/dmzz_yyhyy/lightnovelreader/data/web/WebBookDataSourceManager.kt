package indi.dmzz_yyhyy.lightnovelreader.data.web

import androidx.compose.runtime.mutableStateListOf
import dalvik.system.PathClassLoader
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.LightNovelReaderDatabase
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.entity.DataSourceEntity
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjector
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.utils.ofId
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginContext
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebBookDataSourceManagerApi
import io.nightfish.lightnovelreader.api.web.WebDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebBookDataSourceManager @Inject constructor(
    private val database: LightNovelReaderDatabase,
    val userDataRepository: UserDataRepository
) : WebBookDataSourceManagerApi {
    private class SourceRegistration(
        val source: WebBookDataSource,
        val scope: HostPluginScope?,
        var ready: Boolean = false
    )

    val webDataSourceItems: List<WebDataSourceItem>
        field = mutableStateListOf<WebDataSourceItem>()
    private val mutableWebDataSourceProvider = MutableWebDataSourceProvider()
    private val webBookDataSources = linkedMapOf<Identifier.DataSource, SourceRegistration>()

    override fun registerWebDataSource(
        webBookDataSource: WebBookDataSource,
        webDataSourceItem: WebDataSourceItem
    ) {
        registerSource(webBookDataSource, webDataSourceItem, null)
    }

    fun scoped(parent: HostPluginScope): WebBookDataSourceManagerApi =
        object : WebBookDataSourceManagerApi by this {
            override fun registerWebDataSource(
                webBookDataSource: WebBookDataSource,
                webDataSourceItem: WebDataSourceItem
            ) {
                val scope = parent.child()
                try {
                    if (!registerScopedSource(
                            webBookDataSource,
                            webDataSourceItem,
                            scope
                        )
                    ) scope.close()
                } catch (error: Throwable) {
                    closeAfterFailure(scope, error)
                    throw error
                }
            }
        }

    private fun registerScopedSource(
        source: WebBookDataSource,
        item: WebDataSourceItem,
        scope: HostPluginScope
    ): Boolean =
        scope.register(this, { removeScope(scope) }) { registerSource(source, item, scope) }

    private fun registerSource(
        source: WebBookDataSource,
        item: WebDataSourceItem,
        scope: HostPluginScope?
    ): Boolean {
        val id = source.id
        require(item.id == id)
        val registration = synchronized(webBookDataSources) {
            if (id in webBookDataSources) return false
            SourceRegistration(source, scope).also { webBookDataSources[id] = it }
        }
        try {
            runBlocking { database.dataSourceDao().register(DataSourceEntity(id)) }
            synchronized(webBookDataSources) {
                if (webBookDataSources[id] !== registration) return false
                registration.ready = true
                webDataSourceItems.add(item)
            }
            onWebDataSourceListChange()
            return synchronized(webBookDataSources) { webBookDataSources[id] === registration }
        } catch (error: Throwable) {
            runCatching { removeSources { it === registration } }
                .exceptionOrNull()?.let { if (it !== error) error.addSuppressed(it) }
            throw error
        }
    }

    override fun unregisterWebDataSource(webDataSourceId: Identifier.DataSource) {
        val registration =
            synchronized(webBookDataSources) { webBookDataSources[webDataSourceId] } ?: return
        if (registration.scope != null) registration.scope.close()
        else removeSources { it === registration }
    }

    internal fun getDataSourcesByTags(tags: Set<Identifier.Tag>): List<Identifier.DataSource> =
        synchronized(webBookDataSources) {
            webBookDataSources.values.filter { it.ready && it.scope?.isActive != false }
                .map { it.source }
        }.mapNotNull { source -> source.id.takeIf { source.tags.any(tags::contains) } }

    override fun getWebDataSource(): WebBookDataSource = mutableWebDataSourceProvider.value.origin

    fun loadWebDataSourcesFromClassLoader(
        classLoader: PathClassLoader,
        injector: PluginInjector,
        pluginContext: PluginContext,
        pluginScope: HostPluginScope,
        webDataSourceClassNames: List<String>
    ) {
        webDataSourceClassNames.forEach { className ->
            val clazz =
                runCatching { classLoader.loadClass(className) }.getOrNull() ?: return@forEach
            if (!WebBookDataSource::class.java.isAssignableFrom(clazz)) return@forEach
            loadWebDataSourceFromClass(
                clazz.asSubclass(WebBookDataSource::class.java),
                injector,
                pluginScope,
                pluginContext
            )
        }
    }

    fun <T : WebBookDataSource> loadWebDataSourceFromClass(
        clazz: Class<T>,
        injector: PluginInjector
    ): T? =
        loadWebDataSourceFromClass(clazz, injector, null, null)

    private fun <T : WebBookDataSource> loadWebDataSourceFromClass(
        clazz: Class<T>,
        injector: PluginInjector,
        parent: HostPluginScope?,
        pluginContext: PluginContext?
    ): T? {
        val scope = parent?.child() ?: HostPluginScope()
        try {
            val instance = injector.provideScoped<T>(clazz, scope, pluginContext)
            if (instance == null) {
                scope.close()
                return null
            }
            require(pluginContext == null || instance.id.namespace == pluginContext.namespace) {
                "Datasource namespace must match plugin namespace"
            }
            val info = clazz.getAnnotationsByType(WebDataSource::class.java).first()
            if (!registerScopedSource(
                    instance,
                    WebDataSourceItem(instance.id, info.name, info.provider),
                    scope
                )
            ) {
                scope.close()
                return null
            }
            return instance
        } catch (error: Throwable) {
            closeAfterFailure(scope, error)
            throw error
        }
    }

    private fun closeAfterFailure(scope: HostPluginScope, error: Throwable) {
        runCatching { scope.close() }.exceptionOrNull()
            ?.let { if (it !== error) error.addSuppressed(it) }
    }

    private fun removeScope(scope: HostPluginScope) {
        removeSources { it.scope === scope }
    }

    private fun removeSources(matches: (SourceRegistration) -> Boolean) {
        val removed = synchronized(webBookDataSources) {
            val ids =
                webBookDataSources.values.filter(matches).mapTo(mutableSetOf()) { it.source.id }
            ids.forEach(webBookDataSources::remove)
            webDataSourceItems.removeAll { it.id in ids }
        }
        if (removed) onWebDataSourceListChange()
    }

    fun getWebDataSourceProvider(): WebBookDataSourceProvider = mutableWebDataSourceProvider

    private fun onWebDataSourceListChange() = runBlocking {
        val selectedId = userDataRepository.userData(UserDataPath.Settings.Data.WebDataSourceId)
            .get() ?: "Wenku8".ofId(Identifier::DataSource)
        val selected = synchronized(webBookDataSources) {
            val source =
                webBookDataSources[selectedId]?.takeIf { it.ready && it.scope?.isActive != false }?.source
            mutableWebDataSourceProvider.update(source ?: NotFoundWebDataSource(selectedId))
            source
        }
        selected?.onLoad()
    }
}
