package indi.dmzz_yyhyy.lightnovelreader.benchmark

import android.content.Context
import android.os.Parcel
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.ParcelCompat
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.local.room.LightNovelReaderDatabase
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjector
import indi.dmzz_yyhyy.lightnovelreader.data.tag.HostTagManager
import indi.dmzz_yyhyy.lightnovelreader.data.web.EmptyWebDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.Wenku8Tags
import io.nightfish.lightnovelreader.api.Route
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.tag.CommonTags
import io.nightfish.lightnovelreader.api.tag.TagManager
import io.nightfish.lightnovelreader.api.tag.TagRegistrar
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TagBenchmarkAccess {
    fun tagManager(): HostTagManager
    fun dataSourceManager(): WebBookDataSourceManager
    fun pluginInjector(): PluginInjector
}

internal suspend fun verifyTags(context: Context) {
    val access = EntryPointAccessors.fromApplication(context, TagBenchmarkAccess::class.java)
    val manager = access.tagManager()
    val sources = access.dataSourceManager()
    val novel = CommonTags.novel
    val lightNovel = CommonTags.lightNovel
    val firstBook = BenchmarkFixtureReceiver.BOOK_ID
    val secondBook = BenchmarkFixtureReceiver.SECOND_BOOK_ID
    val legacyTag = Wenku8Tags.identifier("Local")
    val theme = Wenku8Tags.identifier("奇幻")

    check(Identifier.parseAs<Identifier.Tag>("tag:c:light_novel") == lightNovel)
    check(Json.decodeFromString<Identifier>(Json.encodeToString<Identifier>(lightNovel)) == lightNovel)
    val parcel = Parcel.obtain()
    try {
        parcel.writeParcelable(lightNovel, 0)
        parcel.setDataPosition(0)
        check(
            ParcelCompat.readParcelable(
                parcel, Identifier.Tag::class.java.classLoader, Identifier.Tag::class.java
            ) == lightNovel
        )
    } finally {
        parcel.recycle()
    }
    check(manager.get(novel, expand = false) == listOf(lightNovel))
    check(
        manager.get(lightNovel, expand = false, type = Identifier.Book.TYPE) == listOf(
            secondBook,
            firstBook
        )
    )
    check(manager.get(novel, type = Identifier.Book.TYPE) == listOf(secondBook, firstBook))
    check(manager.get(legacyTag, type = Identifier.Book.TYPE) == listOf(firstBook))
    check(
        sources.getWebDataSource()
            .progressBookTagClick(theme) == Route.Main.Explore.Expanded("奇幻")
    )

    val dao = LightNovelReaderDatabase.getInstance(context).bookInformationDao()
    val book = checkNotNull(dao.get(firstBook))
    val temporaryBook = firstBook.let { Identifier.Book(it.namespace, "tag-benchmark") }
    val storedTag = Identifier.Tag("benchmark", "a,b:c")
    try {
        dao.insert(book.copy(id = temporaryBook, tags = listOf(storedTag)))
        check(dao.get(temporaryBook)?.tags?.contains(storedTag) == true)
        check(manager.get(storedTag, type = Identifier.Book.TYPE) == listOf(temporaryBook))
        check(
            manager.get(Identifier.Tag(storedTag.namespace, "a"), type = Identifier.Book.TYPE)
                .isEmpty()
        )
    } finally {
        dao.deleteByIds(listOf(temporaryBook))
    }
    check(manager.get(storedTag, type = Identifier.Book.TYPE).isEmpty())

    val loaded = sources.loadWebDataSourceFromClass(
        TagFixtureDataSource::class.java,
        access.pluginInjector()
    )
    val fixture = checkNotNull(loaded.get()) { loaded.getError().toString() }
    val branch = fixture.branch
    val leaf = fixture.leaf
    val custom = fixture.custom
    val sourceRegistrar = fixture.registrar
    try {
        check(
            manager.get(novel, expand = false, type = Identifier.Tag.TYPE) == listOf(
                lightNovel,
                branch
            )
        )
        check(manager.get(branch, expand = false, type = Identifier.Tag.TYPE) == listOf(leaf))
        check(manager.get(novel, type = custom.type) == listOf(custom))
        check(manager.get(branch, type = Identifier.DataSource.TYPE) == listOf(fixture.id))
        check(resolveTagName(context, manager, lightNovel) == "覆写名称")
        val first = Identifier.Tag("benchmark", "cycle_a")
        val second = Identifier.Tag("benchmark", "cycle_b")
        sourceRegistrar.registerTag(first, setOf(second))
        val cycle = runCatching { sourceRegistrar.registerTag(second, setOf(first)) }
        check(cycle.exceptionOrNull() is IllegalArgumentException)
        check(manager.get(first, expand = false, type = Identifier.Tag.TYPE).isEmpty())
        check(manager.get(second, expand = false, type = Identifier.Tag.TYPE) == listOf(first))
    } finally {
        sources.unregisterWebDataSource(fixture.id)
    }
    check(manager.get(novel, expand = false, type = Identifier.Tag.TYPE) == listOf(lightNovel))
    check(manager.get(leaf, type = custom.type).isEmpty())
    check(manager.get(leaf, type = Identifier.DataSource.TYPE).isEmpty())
    check(
        resolveTagName(
            context,
            manager,
            lightNovel
        ) == context.getString(R.string.tag_light_novel)
    )
    check(runCatching { sourceRegistrar.registerTag(branch) }.exceptionOrNull() is IllegalStateException)
}

@WebDataSource("标签验证", "标签验证")
internal class TagFixtureDataSource(val registrar: TagRegistrar) :
    WebBookDataSource by EmptyWebDataSource {
    val branch = Identifier.Tag("benchmark", "branch")
    val leaf = Identifier.Tag("benchmark", "leaf")
    val custom = Identifier.Custom("benchmark_entry", "benchmark", "entry")
    override val id = Identifier.DataSource("benchmark", "tag-fixture")
    override val tags = listOf(leaf)

    init {
        registrar.registerTag(branch, setOf(CommonTags.novel))
        registrar.registerTag(leaf, setOf(branch))
        registrar.registerQuery(custom.type) { tags ->
            if (leaf in tags) listOf(custom, custom) else emptyList()
        }
        val resolvedName: @Composable () -> String = { "覆写名称" }
        registrar.registerNameResolver { tag ->
            resolvedName.takeIf { tag == CommonTags.lightNovel }
        }
        registrar.registerNameResolver { null }
    }
}

internal suspend fun resolveTagName(
    context: Context,
    manager: TagManager,
    tag: Identifier.Tag
): String =
    withContext(Dispatchers.Main) {
        val recomposer = Recomposer(coroutineContext)
        val applier = object : AbstractApplier<Unit>(Unit) {
            override fun insertTopDown(index: Int, instance: Unit) = error("Unexpected UI node")
            override fun insertBottomUp(index: Int, instance: Unit) = error("Unexpected UI node")
            override fun move(from: Int, to: Int, count: Int) = error("Unexpected UI node")
            override fun remove(index: Int, count: Int) = error("Unexpected UI node")
            override fun onClear() = Unit
        }
        val composition = Composition(applier, recomposer)
        var name: String? = null
        try {
            composition.setContent {
                CompositionLocalProvider(
                    LocalContext provides context,
                    LocalConfiguration provides context.resources.configuration
                ) {
                    name = manager.getName(tag)
                }
            }
            checkNotNull(name)
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }
