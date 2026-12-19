package indi.dmzz_yyhyy.lightnovelreader.data.web

import androidx.compose.runtime.mutableStateListOf
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.get
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.runCatching
import com.github.michaelbull.result.throwIf
import dalvik.system.PathClassLoader
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.LightNovelReaderDatabase
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.entity.DataSourceEntity
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjector
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.data.web.proxy.ProxyWebBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.utils.ofId
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginContext
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebBookDataSourceManagerApi
import io.nightfish.lightnovelreader.api.web.WebDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebBookDataSourceManager @Inject constructor(
    private val database: LightNovelReaderDatabase,
    val userDataRepository: UserDataRepository
) : WebBookDataSourceManagerApi {
    private class SourceRegistration(
        val source: WebBookDataSource,
        val scope: HostPluginScope,
        var ready: Boolean = false
    ) {
        val available get() = ready && scope.isActive
        val proxy by lazy { source.proxied() }
    }

    val webDataSourceItems: List<WebDataSourceItem>
        field = mutableStateListOf<WebDataSourceItem>()
    private val mutableWebDataSourceProvider = MutableWebDataSourceProvider()
    private val webBookDataSources = linkedMapOf<Identifier.DataSource, SourceRegistration>()

    override fun registerWebDataSource(
        webBookDataSource: WebBookDataSource,
        webDataSourceItem: WebDataSourceItem
    ): Result<Unit, Throwable> = registerInstance(webBookDataSource, webDataSourceItem)

    fun scoped(parent: HostPluginScope): WebBookDataSourceManagerApi =
        object : WebBookDataSourceManagerApi by this {
            override fun registerWebDataSource(
                webBookDataSource: WebBookDataSource,
                webDataSourceItem: WebDataSourceItem
            ): Result<Unit, Throwable> = registerInstance(webBookDataSource, webDataSourceItem, parent)
        }

    private fun registerInstance(
        source: WebBookDataSource,
        item: WebDataSourceItem,
        parent: HostPluginScope? = null
    ): Result<Unit, Throwable> = runSuspendCatching {
        if (parent?.isActive == false) {
            return Err(IllegalStateException("Plugin scope is closed"))
        }
        if (source.id != item.id) {
            return Err(IllegalArgumentException("Data source ID does not match metadata: ${item.id}"))
        }
        parent?.child() ?: HostPluginScope()
    }.andThen { scope ->
        runCatching { registerScopedSource(source, item, scope) }
            .andThen { registered ->
                if (registered) Ok(Unit)
                else Err(IllegalStateException("Data source was not registered: ${item.id}"))
            }
            .onErr { error -> closeAfterFailure(scope, error) }
            .throwIf { it is CancellationException }
    }

    private fun registerScopedSource(
        source: WebBookDataSource,
        item: WebDataSourceItem,
        scope: HostPluginScope
    ): Boolean =
        scope.register(this, { removeScope(item.id, scope) }) { registerSource(source, item, scope) }

    private fun registerSource(
        source: WebBookDataSource,
        item: WebDataSourceItem,
        scope: HostPluginScope
    ): Boolean {
        val id = item.id
        val registration = synchronized(webBookDataSources) {
            if (id in webBookDataSources) return false
            SourceRegistration(source, scope).also { webBookDataSources[id] = it }
        }
        runBlocking { database.dataSourceDao().register(DataSourceEntity(id)) }
        synchronized(webBookDataSources) {
            if (webBookDataSources[id] !== registration) return false
            registration.ready = true
            webDataSourceItems.add(item)
        }
        onWebDataSourceListChange()
        return synchronized(webBookDataSources) { webBookDataSources[id] === registration }
    }

    override fun unregisterWebDataSource(webDataSourceId: Identifier.DataSource) {
        val registration =
            synchronized(webBookDataSources) { webBookDataSources[webDataSourceId] } ?: return
        registration.scope.close()
    }

    internal suspend fun withBookSource(
        bookId: Identifier.Book,
        block: suspend (ProxyWebBookDataSource) -> Result<Unit, Throwable>
    ): Result<Unit, Throwable> {
        val registration = synchronized(webBookDataSources) {
            webBookDataSources.entries.firstOrNull { (id, entry) ->
                id.sourceNamespace == bookId.namespace && entry.available
            }?.value
        } ?: return Err(IllegalStateException("No active data source for $bookId"))

        // 数据源停用和下载任务取消都必须终止本次缓存，并等待清理完成。
        val task = registration.scope.coroutineScope.async(Dispatchers.IO) {
            block(registration.proxy)
        }
        return try {
            task.await()
        } finally {
            withContext(NonCancellable) { task.cancelAndJoin() }
        }
    }

    internal fun getDataSourcesByTags(tags: Set<Identifier.Tag>): List<Identifier.DataSource> =
        synchronized(webBookDataSources) {
            webBookDataSources.values.filter { it.available }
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
            val clazz = runCatching { classLoader.loadClass(className) }.get() ?: return@forEach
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
    ): Result<T, Throwable> =
        loadWebDataSourceFromClass(clazz, injector, null, null)

    private fun <T : WebBookDataSource> loadWebDataSourceFromClass(
        clazz: Class<T>,
        injector: PluginInjector,
        parent: HostPluginScope?,
        pluginContext: PluginContext?
    ): Result<T, Throwable> {
        val scope = parent?.child() ?: HostPluginScope()
        return runCatching {
            val instance = injector.provideScoped<T>(clazz, scope, pluginContext)
            if (instance == null) {
                scope.close()
                return Err(Error("Failed to get plugin scope"))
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
                return Err(Error("Failed to register scoped source"))
            }
            instance
        }.onErr {
            closeAfterFailure(scope, it)
        }
    }

    private fun closeAfterFailure(scope: HostPluginScope, error: Throwable) {
        runCatching { scope.close() }.onErr { cleanup ->
            if (cleanup !== error) error.addSuppressed(cleanup)
        }
    }

    private fun removeScope(id: Identifier.DataSource, scope: HostPluginScope) {
        val removed = synchronized(webBookDataSources) {
            if (webBookDataSources[id]?.scope !== scope) return
            webBookDataSources.remove(id)
            webDataSourceItems.removeAll { it.id == id }
        }
        if (removed) onWebDataSourceListChange()
    }

    fun getWebDataSourceProvider(): WebBookDataSourceProvider = mutableWebDataSourceProvider

    private fun onWebDataSourceListChange() = runBlocking {
        val selectedId = userDataRepository.userData(UserDataPath.Settings.Data.WebDataSourceId)
            .get() ?: "Wenku8".ofId(Identifier::DataSource)
        val selected = synchronized(webBookDataSources) {
            val registration = webBookDataSources[selectedId]?.takeIf { it.available }
            if (registration == null) mutableWebDataSourceProvider.update(NotFoundWebDataSource(selectedId))
            else mutableWebDataSourceProvider.update(registration.proxy)
            registration?.source
        }
        selected?.onLoad()
    }
}
