package indi.dmzz_yyhyy.lightnovelreader.benchmark

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dalvik.system.PathClassLoader
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.content.ContentComponentRepository
import indi.dmzz_yyhyy.lightnovelreader.data.content.component.ErrorContentComponentData
import indi.dmzz_yyhyy.lightnovelreader.data.image.ImageTransPostProcessingManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjector
import indi.dmzz_yyhyy.lightnovelreader.data.tag.HostTagManager
import indi.dmzz_yyhyy.lightnovelreader.data.text.TextProcessingRepository
import indi.dmzz_yyhyy.lightnovelreader.data.web.EmptyWebDataSource
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import io.nightfish.lightnovelreader.api.content.ContentComponentRepositoryApi
import io.nightfish.lightnovelreader.api.content.component.ComponentDataJsonElementSerializer
import io.nightfish.lightnovelreader.api.content.component.WriteMode
import io.nightfish.lightnovelreader.api.content.component.data.AbstractContentComponentData
import io.nightfish.lightnovelreader.api.content.component.render.AbstractContentComponentRender
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.identifier.IdentifierRegistrar
import io.nightfish.lightnovelreader.api.image.ImagePostProcessingPipeline
import io.nightfish.lightnovelreader.api.image.ImageSize
import io.nightfish.lightnovelreader.api.image.ImageTransPostProcessingManagerApi
import io.nightfish.lightnovelreader.api.image.ImageTransformation
import io.nightfish.lightnovelreader.api.plugin.LightNovelReaderPlugin
import io.nightfish.lightnovelreader.api.plugin.PluginContext
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.tag.CommonTags
import io.nightfish.lightnovelreader.api.tag.TagRegistrar
import io.nightfish.lightnovelreader.api.text.TextProcessingRepositoryApi
import io.nightfish.lightnovelreader.api.text.TextProcessor
import io.nightfish.lightnovelreader.api.web.WebBookDataSource
import io.nightfish.lightnovelreader.api.web.WebBookDataSourceManagerApi
import io.nightfish.lightnovelreader.api.web.WebDataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.dom4j.DocumentHelper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PluginScopeBenchmarkAccess {
    fun injector(): PluginInjector
    fun tags(): HostTagManager
    fun text(): TextProcessingRepository
    fun images(): ImageTransPostProcessingManager
    fun content(): ContentComponentRepository
    fun sources(): WebBookDataSourceManager
}

private object ScopeFixtureIds {
    const val TYPE = "scope_fixture_identifier"
    val component = Identifier.ContentComponent("scope_fixture", "component")
    val processor = Identifier.TextProcessor("scope_fixture", "processor")
    val transformation = Identifier.ImageTransformation("scope_fixture", "transformation")
}

private class ScopeFixtureIdentifier(namespace: String, id: String) :
    Identifier.Custom(ScopeFixtureIds.TYPE, namespace, id)

internal suspend fun verifyPluginScopeOwnership(context: Context) {
    val access =
        EntryPointAccessors.fromApplication(context, PluginScopeBenchmarkAccess::class.java)
    val first = HostPluginScope()
    val second = HostPluginScope()
    fun contextFor(namespace: String) = PluginContext(
        "fixture.$namespace",
        namespace,
        context.cacheDir,
        File(context.applicationInfo.sourceDir),
        context.cacheDir
    )

    val firstContext = contextFor("scope_fixture_a")
    val secondContext = contextFor("scope_fixture_b")
    try {
        val a = access.injector().providePlugin(
            ScopeFixturePlugin::class.java,
            firstContext,
            first
        ) as ScopeFixturePlugin
        val b = access.injector().providePlugin(
            ScopeFixturePlugin::class.java,
            secondContext,
            second
        ) as ScopeFixturePlugin
        check(a.scope === first && b.scope === second)
        a.onLoad()
        b.onLoad()
        val clazz = ScopeFixtureAutoSource::class.java
        val loader = clazz.classLoader as PathClassLoader
        access.sources().loadWebDataSourcesFromClassLoader(
            loader,
            access.injector(),
            firstContext,
            first,
            listOf(clazz.name)
        )
        access.sources().loadWebDataSourcesFromClassLoader(
            loader,
            access.injector(),
            secondContext,
            second,
            listOf(clazz.name)
        )
        val childA = checkNotNull(ScopeFixtureAutoSource.instances[firstContext.namespace])
        val childB = checkNotNull(ScopeFixtureAutoSource.instances[secondContext.namespace])
        check(childA.scope !== first && childB.scope !== second)
        check(childA.context.namespace == firstContext.namespace)
        check(
            access.tags().get(a.tag, type = Identifier.DataSource.TYPE)
                .toSet() == setOf(a.source.id, childA.id)
        )
        check(access.text().processText { "probe" } == "probe|scope_fixture_a")
        check(
            access.images().getImageTransformation(
                ImagePostProcessingPipeline.bookCover,
                ScopeFixtureIds.transformation
            ) === b.transformation
        )
        val render = access.content().getRender(ScopeFixtureData("input")) as ScopeFixtureRender
        check(render.scope === second && render.context.namespace == secondContext.namespace)
        check(access.content().serializeMap[ScopeFixtureIds.component.toString()] === b.serializer)
        check(
            resolveTagName(
                context,
                access.tags(),
                CommonTags.lightNovel
            ) == secondContext.namespace
        )
        a.identifiers.register(ScopeFixtureIds.TYPE, ::ScopeFixtureIdentifier)
        check(Identifier.parse("${ScopeFixtureIds.TYPE}:fixture:value") is ScopeFixtureIdentifier)
        check(runCatching {
            b.identifiers.register(
                ScopeFixtureIds.TYPE,
                ::ScopeFixtureIdentifier
            )
        }.exceptionOrNull() is IllegalArgumentException)
        check(runCatching { b.registrar.registerTag(a.tag) }.exceptionOrNull() is IllegalArgumentException)
        Identifier.parse("${childA.type}:fixture:value")
        check(childA.parses == 1)
        first.close()
        withTimeout(5_000) { childA.task.join() }
        check(!first.isActive && !childA.scope.isActive && childA.task.isCancelled && childA.closes == 1)
        check(access.sources().webDataSourceItems.none { it.id == a.source.id || it.id == childA.id })
        check(access.sources().webDataSourceItems.any { it.id == childB.id })
        check(access.tags().get(a.tag, type = a.queryType).isEmpty())
        check(access.text().processText { "probe" } == "probe")
        check(access.images().getImageTransformations(a.pipeline) == null)
        check(
            access.images().getImageTransformation(
                ImagePostProcessingPipeline.bookCover,
                ScopeFixtureIds.transformation
            ) === b.transformation
        )
        check(access.content().serializeMap[ScopeFixtureIds.component.toString()] === b.serializer)
        check(
            resolveTagName(
                context,
                access.tags(),
                CommonTags.lightNovel
            ) == secondContext.namespace
        )
        check(Identifier.parse("${ScopeFixtureIds.TYPE}:fixture:value")::class == Identifier.Custom::class)
        Identifier.parse("${childA.type}:fixture:value")
        check(childA.parses == 1)
        b.identifiers.register(ScopeFixtureIds.TYPE, ::ScopeFixtureIdentifier)
        check(Identifier.parse("${ScopeFixtureIds.TYPE}:fixture:value") is ScopeFixtureIdentifier)
        check(runCatching {
            a.registrar.registerTag(
                Identifier.Tag(
                    firstContext.namespace,
                    "late"
                )
            )
        }.exceptionOrNull() is IllegalStateException)
        access.sources().unregisterWebDataSource(childB.id)
        withTimeout(5_000) { childB.task.join() }
        check(childB.closes == 1 && childB.task.isCancelled && second.isActive)
        check(access.sources().webDataSourceItems.any { it.id == b.source.id })
        check(access.content().getRender(ScopeFixtureData("input")) is ScopeFixtureRender)
        second.close()
        check(childB.closes == 1)
        check(access.images().getImageTransformations(b.pipeline) == null)
        check(
            access.images().getImageTransformation(
                ImagePostProcessingPipeline.bookCover,
                ScopeFixtureIds.transformation
            ) == null
        )
        check(
            access.images().getImageTransformations(ImagePostProcessingPipeline.bookCover) != null
        )
        check(ScopeFixtureIds.component.toString() !in access.content().serializeMap)
        val content = buildJsonObject {
            putJsonArray("components") {
                addJsonObject {
                    put("id", ScopeFixtureIds.component.toString())
                    put("data", JsonObject(emptyMap()))
                }
            }
        }
        check(
            access.content().getContentDataListFromJson(content)
                .single() is ErrorContentComponentData
        )
        check(Identifier.parse("${ScopeFixtureIds.TYPE}:fixture:value")::class == Identifier.Custom::class)
        check(access.tags().get(b.tag, type = b.queryType).isEmpty())
        check(
            resolveTagName(
                context,
                access.tags(),
                CommonTags.lightNovel
            ) == context.getString(R.string.tag_light_novel)
        )
    } finally {
        runCatching { first.close() }
        runCatching { second.close() }
        ScopeFixtureAutoSource.instances.clear()
    }
}

internal suspend fun verifyPluginScopeResources() {
    val scope = HostPluginScope()
    val events = mutableListOf<String>()
    try {
        val early = scope.child()
        early.onClose { events.add("early") }
        early.close()
        val child = scope.child()
        val completed = AtomicBoolean(false)
        val task = child.coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                completed.set(true)
            }
        }
        val childFailure = IllegalStateException("child cleanup")
        child.onClose { events.add("child"); throw childFailure }
        val key = Any()
        var registrations = 0
        scope.register(key, { events.add("key") }) { registrations++ }
        scope.register(key, { events.add("wrong") }) { registrations++ }
        scope.onClose { events.add("first") }
        val secondary = IllegalStateException("secondary cleanup")
        scope.onClose { events.add("secondary"); throw secondary }
        val primary = IllegalStateException("primary cleanup")
        scope.onClose { events.add("primary"); throw primary }
        scope.onClose {
            events.add("last")
            check(!child.isActive && task.isCancelled)
            check(runCatching { child.onClose { events.add("late") } }.exceptionOrNull() is IllegalStateException)
        }
        check(runCatching { scope.close() }.exceptionOrNull() === primary)
        withTimeout(5_000) { task.join() }
        check(completed.get() && registrations == 2)
        check(secondary in primary.suppressed && childFailure in primary.suppressed)
        check(events == listOf("early", "last", "primary", "secondary", "first", "key", "child"))
        scope.close()
        child.close()
        check(events.size == 7)
        check(runCatching { scope.child() }.exceptionOrNull() is IllegalStateException)
        var executedAfterClose = false
        check(runCatching {
            scope.register(Any(), {}) {
                executedAfterClose = true
            }
        }.exceptionOrNull() is IllegalStateException)
        check(!executedAfterClose)
    } finally {
        runCatching { scope.close() }
    }
}

internal class ScopeFixturePlugin(
    val scope: PluginScope,
    val context: PluginContext,
    val registrar: TagRegistrar,
    val identifiers: IdentifierRegistrar,
    private val text: TextProcessingRepositoryApi,
    private val images: ImageTransPostProcessingManagerApi,
    private val content: ContentComponentRepositoryApi,
    private val sources: WebBookDataSourceManagerApi
) : LightNovelReaderPlugin {
    val tag = Identifier.Tag(context.namespace, "root")
    val queryType = "${context.namespace}_query"
    val pipeline = Identifier.ImagePipeline(context.namespace, "pipeline")
    val transformation = object : ImageTransformation {
        override fun getCacheKey(uri: Uri): String = context.namespace
        override suspend fun transform(input: Bitmap, size: ImageSize, uri: Uri): Bitmap = input
    }
    val serializer = object : ComponentDataJsonElementSerializer<ScopeFixtureData> {
        override fun toJsonElement(data: ScopeFixtureData): JsonElement = data.toJsonElement()
        override fun fromJsonElement(json: JsonElement): ScopeFixtureData =
            ScopeFixtureData(context.namespace)
    }
    val source = object : WebBookDataSource by EmptyWebDataSource {
        override val id = Identifier.DataSource(context.namespace, "manual")
        override val tags = listOf(tag)
    }

    override fun onLoad() {
        registrar.registerTag(tag, setOf(CommonTags.novel))
        registrar.registerQuery(queryType) { tags ->
            if (tag in tags) listOf(
                Identifier.Custom(
                    queryType,
                    context.namespace,
                    "entry"
                )
            ) else emptyList()
        }
        val name: @Composable () -> String = { context.namespace }
        registrar.registerNameResolver { tag -> name.takeIf { tag == CommonTags.lightNovel } }
        text.registerProcessors(ScopeFixtureIds.processor, object : TextProcessor {
            override val enabled = true
            override fun processText(text: String): String = "$text|${context.namespace}"
        })
        images.registerImagePostProcessPipeline(pipeline)
        images.registerImageTransformation(pipeline, ScopeFixtureIds.transformation, transformation)
        images.registerImageTransformation(
            ImagePostProcessingPipeline.bookCover,
            ScopeFixtureIds.transformation,
            transformation
        )
        content.registrar.id(ScopeFixtureIds.component).component(ScopeFixtureRender::class)
            .data(ScopeFixtureData::class).serializer(serializer).register()
        sources.registerWebDataSource(
            source,
            WebDataSourceItem(source.id, "scope fixture", "benchmark")
        )
    }
}

@WebDataSource("scope fixture", "benchmark")
internal class ScopeFixtureAutoSource(
    val context: PluginContext,
    val scope: PluginScope,
    registrar: TagRegistrar,
    identifiers: IdentifierRegistrar
) : WebBookDataSource by EmptyWebDataSource {
    override val id = Identifier.DataSource(context.namespace, "auto")
    private val tag = id.child(Identifier::Tag, "child")
    override val tags = listOf(tag)
    val type = "${context.namespace}_auto_identifier"
    var closes = 0
    var parses = 0
    val task =
        scope.coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }

    init {
        scope.onClose { closes++ }
        registrar.registerTag(tag, setOf(Identifier.Tag(context.namespace, "root")))
        identifiers.register(type) { namespace, value ->
            parses++
            Identifier.Custom(type, namespace, value)
        }
        instances[context.namespace] = this
    }

    companion object {
        val instances = mutableMapOf<String, ScopeFixtureAutoSource>()
    }
}

internal class ScopeFixtureData(val marker: String) : AbstractContentComponentData() {
    override val id = ScopeFixtureIds.component
    override fun toJsonElement(): JsonElement = buildJsonObject { put("marker", marker) }
    override fun toHtmlElement(context: Context) = DocumentHelper.createElement("div")
}

internal class ScopeFixtureRender(val scope: PluginScope, val context: PluginContext) :
    AbstractContentComponentRender<ScopeFixtureRender, ScopeFixtureData>() {
    override val id = ScopeFixtureIds.component
    override suspend fun measure(
        orientation: WriteMode,
        context: Context,
        density: Density,
        crossSize: Int,
        data: ScopeFixtureData
    ): Int = 0

    @Composable
    override fun Content(modifier: Modifier, orientation: WriteMode, data: ScopeFixtureData) = Unit
}
