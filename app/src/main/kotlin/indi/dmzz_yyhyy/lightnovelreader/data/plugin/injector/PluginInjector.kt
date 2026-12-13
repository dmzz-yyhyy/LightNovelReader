package indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.data.book.BookRepository
import indi.dmzz_yyhyy.lightnovelreader.data.bookshelf.BookshelfRepository
import indi.dmzz_yyhyy.lightnovelreader.data.content.ContentComponentRepository
import indi.dmzz_yyhyy.lightnovelreader.data.image.ImageTransPostProcessingManager
import indi.dmzz_yyhyy.lightnovelreader.data.local.LocalBookDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.dao.UserDataDao
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.ApkPluginResources
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.TopActivityProvider
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.work.PluginWorkRuntime
import indi.dmzz_yyhyy.lightnovelreader.data.tag.HostTagManager
import indi.dmzz_yyhyy.lightnovelreader.data.tag.TagRegistry
import indi.dmzz_yyhyy.lightnovelreader.data.text.TextProcessingRepository
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import io.nightfish.lightnovelreader.api.book.BookRepositoryApi
import io.nightfish.lightnovelreader.api.book.LocalBookDataSourceApi
import io.nightfish.lightnovelreader.api.bookshelf.BookshelfRepositoryApi
import io.nightfish.lightnovelreader.api.content.ContentComponentRepositoryApi
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.identifier.IdentifierRegistrar
import io.nightfish.lightnovelreader.api.image.ImageTransPostProcessingManagerApi
import io.nightfish.lightnovelreader.api.plugin.LightNovelReaderPlugin
import io.nightfish.lightnovelreader.api.plugin.PluginContext
import io.nightfish.lightnovelreader.api.plugin.PluginResources
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.tag.TagManager
import io.nightfish.lightnovelreader.api.tag.TagRegistrar
import io.nightfish.lightnovelreader.api.text.TextProcessingRepositoryApi
import io.nightfish.lightnovelreader.api.ui.ActivityProviderApi
import io.nightfish.lightnovelreader.api.userdata.UserDataDaoApi
import io.nightfish.lightnovelreader.api.userdata.UserDataRepositoryApi
import io.nightfish.lightnovelreader.api.web.WebBookDataSourceManagerApi
import io.nightfish.lightnovelreader.api.worker.PluginWorkRegistrar
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginInjector @Inject constructor(
    @field:ApplicationContext private val appContext: Context,
    private val webBookDataSourceManager: WebBookDataSourceManager,
    private val textProcessingRepository: TextProcessingRepository,
    private val contentComponentRepository: ContentComponentRepository,
    private val imageTransPostProcessingManager: ImageTransPostProcessingManager,
    private val tagRegistry: TagRegistry,
    private val pluginWork: PluginWorkRuntime,
    pluginInjectorProvider: PluginInjectorProvider,
    userDataDataDao: UserDataDao,
    userDataRepository: UserDataRepository,
    bookshelfRepository: BookshelfRepository,
    localBookDataSource: LocalBookDataSource,
    bookRepository: BookRepository,
    topActivityProvider: TopActivityProvider,
    tagManager: HostTagManager
) {
    val injectMap = mapOf(
        Context::class.java to appContext,
        UserDataDaoApi::class.java to userDataDataDao,
        UserDataRepositoryApi::class.java to userDataRepository,
        WebBookDataSourceManagerApi::class.java to webBookDataSourceManager,
        TextProcessingRepositoryApi::class.java to textProcessingRepository,
        LocalBookDataSourceApi::class.java to localBookDataSource,
        BookRepositoryApi::class.java to bookRepository,
        BookshelfRepositoryApi::class.java to bookshelfRepository,
        ContentComponentRepositoryApi::class.java to contentComponentRepository,
        ImageTransPostProcessingManagerApi::class.java to imageTransPostProcessingManager,
        ActivityProviderApi::class.java to topActivityProvider,
        TagManager::class.java to tagManager
    )

    init {
        pluginInjectorProvider.setPluginInjector(this)
    }

    fun <T> provide(clazz: Class<*>): T? = provide(clazz, injectMap)

    @Suppress("UNCHECKED_CAST")
    fun <T> provide(clazz: Class<*>, injectMap: Map<Class<*>, Any>): T? {
        try {
            return clazz.getDeclaredField("INSTANCE").get(null) as T
        } catch (_: NoSuchFieldException) {
        } catch (_: ClassCastException) {
        }
        try {
            return clazz.getDeclaredConstructor().newInstance() as T
        } catch (_: NoSuchMethodException) {
        } catch (_: SecurityException) {
        }
        try {
            clazz.constructors.forEach { constructor ->
                if (!constructor.parameterTypes.all { injectMap.keys.contains(it) }) return@forEach
                return constructor.newInstance(*constructor.parameterTypes.map { injectMap[it] }
                    .toTypedArray()) as T
            }
        } catch (_: NoSuchFieldException) {
        } catch (_: ClassCastException) {
        }
        return null
    }

    fun <T> provideScoped(
        clazz: Class<*>,
        scope: HostPluginScope,
        pluginContext: PluginContext? = null
    ): T? {
        val scoped = injectMap + mapOf(
            PluginScope::class.java to scope,
            TagRegistrar::class.java to tagRegistry.registrar(scope),
            IdentifierRegistrar::class.java to Identifier.registrar(scope),
            TextProcessingRepositoryApi::class.java to textProcessingRepository.scoped(scope),
            ImageTransPostProcessingManagerApi::class.java to imageTransPostProcessingManager.scoped(
                scope
            ),
            WebBookDataSourceManagerApi::class.java to webBookDataSourceManager.scoped(scope),
            ContentComponentRepositoryApi::class.java to contentComponentRepository.scoped(scope) { render ->
                provideScoped(render, scope, pluginContext)
            }
        )
        if (pluginContext == null) return provide(clazz, scoped)
        val pluginBindings = scoped + mapOf(
            PluginContext::class.java to pluginContext,
            PluginResources::class.java to ApkPluginResources(appContext, pluginContext.pluginFile, scope)
        )
        val workRegistrar = pluginWork.registrar(pluginContext.packageName, scope)
        val injectMap =
            if (workRegistrar == null) {
                pluginBindings
            } else {
                pluginBindings + (PluginWorkRegistrar::class.java to workRegistrar)
            }
        return provide(clazz, injectMap)
    }

    fun providePlugin(
        clazz: Class<*>,
        pluginContext: PluginContext,
        scope: HostPluginScope
    ): LightNovelReaderPlugin? = provideScoped(clazz, scope, pluginContext)
}
