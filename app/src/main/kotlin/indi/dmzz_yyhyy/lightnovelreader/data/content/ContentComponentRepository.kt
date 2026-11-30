package indi.dmzz_yyhyy.lightnovelreader.data.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import indi.dmzz_yyhyy.lightnovelreader.data.content.component.ErrorContentComponentData
import indi.dmzz_yyhyy.lightnovelreader.data.content.component.ErrorContentComponentRender
import indi.dmzz_yyhyy.lightnovelreader.data.content.component.ImageComponentRender
import indi.dmzz_yyhyy.lightnovelreader.data.content.component.ParagraphComponentRender
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjectorProvider
import io.nightfish.lightnovelreader.api.content.ContentComponentRepositoryApi
import io.nightfish.lightnovelreader.api.content.component.ComponentDataJsonElementSerializer
import io.nightfish.lightnovelreader.api.content.component.ComponentRender
import io.nightfish.lightnovelreader.api.content.component.WriteMode
import io.nightfish.lightnovelreader.api.content.component.data.AbstractContentComponentData
import io.nightfish.lightnovelreader.api.content.component.data.ImageComponentData
import io.nightfish.lightnovelreader.api.content.component.data.ParagraphComponentData
import io.nightfish.lightnovelreader.api.content.component.render.AbstractContentComponentRender
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.text.ComponentProcessor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

@Singleton
class ContentComponentRepository @Inject constructor(
    val pluginInjectorProvider: PluginInjectorProvider
) : ContentComponentRepositoryApi, ComponentRender {
    companion object {
        const val TAG = "ContentComponentRepository"
    }

    private class Registration(
        val owner: PluginScope?,
        val render: AbstractContentComponentRender<*, *>,
        val dataClass: KClass<out AbstractContentComponentData>,
        val serializer: ComponentDataJsonElementSerializer<out AbstractContentComponentData>
    )

    private val lock = Any()
    private val components = mutableStateMapOf<String, Registration>()
    private fun activeComponents() = synchronized(lock) {
        components.filterValues { it.owner?.isActive != false }
    }

    private fun findComponent(id: String) = synchronized(lock) {
        components[id]?.takeIf { it.owner?.isActive != false }
    }

    val serializeMap get() = activeComponents().mapValues { it.value.serializer }

    fun createProcessor(content: JsonObject): ComponentProcessor {
        val snapshot = activeComponents()
        return ComponentProcessor(
            snapshot.mapValues { it.value.serializer },
            snapshot.mapValues { it.value.dataClass },
            content
        )
    }

    fun getContentDataListFromJson(jsonObject: JsonObject): List<AbstractContentComponentData> =
        jsonObject["components"]
            ?.jsonArray
            ?.mapNotNull { it.jsonObject }
            ?.map { component ->
                val id = component["id"]?.jsonPrimitive?.content
                    ?.let {
                        if (it.contains(":")) return@let it
                        return@let "lightnovelreader:$it"
                    }
                    ?: return@map ErrorContentComponentData("component id not found")
                val data = component["data"]?.jsonObject
                    ?: return@map ErrorContentComponentData("component data not found\nid=$id")
                val serializer = findComponent(id)?.serializer
                    ?: return@map ErrorContentComponentData("component data serializer not found\nid=$id")
                return@map serializer.fromJsonElement(data)
            } ?: listOf(ErrorContentComponentData("error to load components from json"))

    interface Registrar : ContentComponentRepositoryApi.Registrar {
        override fun id(id: Identifier.ContentComponent): RegisterBuilder
    }

    override val registrar = object : Registrar {
        override fun id(id: Identifier.ContentComponent) = RegisterBuilder(id, null) { clazz ->
            pluginInjectorProvider.value!!.provide(clazz)
        }
    }

    fun scoped(
        scope: PluginScope,
        createRender: (Class<*>) -> AbstractContentComponentRender<*, *>?
    ): ContentComponentRepositoryApi = object : ContentComponentRepositoryApi {
        override val registrar = object : ContentComponentRepositoryApi.Registrar {
            override fun id(id: Identifier.ContentComponent): ContentComponentRepositoryApi.RegisterBuilder =
                RegisterBuilder(id, scope, createRender)
        }
    }

    private fun removeScope(scope: PluginScope) {
        synchronized(lock) { components.values.removeAll { it.owner === scope } }
    }

    inner class RegisterBuilder(
        val id: Identifier.ContentComponent,
        private val scope: PluginScope?,
        private val createRender: (Class<*>) -> AbstractContentComponentRender<*, *>?
    ) : ContentComponentRepositoryApi.RegisterBuilder {
        private var componentRender: (() -> AbstractContentComponentRender<*, *>?)? = null
        private var componentDataKClass: KClass<out AbstractContentComponentData>? = null
        private var serializer: ComponentDataJsonElementSerializer<out AbstractContentComponentData>? =
            null

        override fun <Render, Data> component(
            value: KClass<Render>
        ): ContentComponentRepositoryApi.RegisterBuilder
                where Render : AbstractContentComponentRender<Render, Data>,
                      Data : AbstractContentComponentData {
            componentRender = { createRender(value.java) }
            return this
        }

        override fun data(value: KClass<out AbstractContentComponentData>): RegisterBuilder {
            componentDataKClass = value
            return this
        }

        override fun serializer(value: ComponentDataJsonElementSerializer<out AbstractContentComponentData>): RegisterBuilder {
            serializer = value
            return this
        }

        override fun register() {
            if (scope == null) registerComponent() else {
                scope.register(
                    this@ContentComponentRepository,
                    { removeScope(scope) }) { registerComponent() }
            }
        }

        private fun registerComponent() {
            val renderFactory = componentRender
            val dataClass = componentDataKClass
            val dataSerializer = serializer
            if (renderFactory == null || dataClass == null || dataSerializer == null) throw Error(
                "builder missing parameters"
            )
            val render = renderFactory() ?: return
            synchronized(lock) {
                components[id.toString()] = Registration(scope, render, dataClass, dataSerializer)
            }
        }
    }

    fun forEachComponent(content: JsonObject, block: (AbstractContentComponentData) -> Unit) {
        content["components"]
            ?.jsonArray
            ?.mapNotNull { it.jsonObject }
            ?.forEach {
                val id = it["id"]?.jsonPrimitive?.content
                    ?: return@forEach
                val data = it["data"]?.jsonObject
                    ?: return@forEach
                val serializer = serializeMap[id]
                    ?: return@forEach
                block(serializer.fromJsonElement(data))
            }
    }

    @Composable
    override fun Component(
        modifier: Modifier,
        orientation: WriteMode,
        componentData: AbstractContentComponentData
    ) {
        val registration = findComponent(componentData.id.toString()) ?: return
        renderFor(registration, componentData).ContentAny(modifier, orientation, componentData)
    }

    override fun getRender(componentData: AbstractContentComponentData): AbstractContentComponentRender<*, *> {
        val id = componentData.id.toString()
        val registration = checkNotNull(findComponent(id)) {
            "Component renderer not registered: $id"
        }
        return renderFor(registration, componentData)
    }

    private fun renderFor(
        registration: Registration,
        componentData: AbstractContentComponentData
    ): AbstractContentComponentRender<*, *> {
        require(registration.dataClass.isInstance(componentData)) {
            "Component ${componentData.id} expects ${registration.dataClass.qualifiedName}, got ${componentData::class.qualifiedName}"
        }
        return registration.render
    }

    fun initRegister() {
        registrar
            .id(ErrorContentComponentData.id)
            .component(ErrorContentComponentRender::class)
            .data(ErrorContentComponentData::class)
            .serializer(ErrorContentComponentData.serializer)
            .register()

        registrar
            .id(ParagraphComponentData.id)
            .component(ParagraphComponentRender::class)
            .data(ParagraphComponentData::class)
            .serializer(ParagraphComponentData.jsonSerializer)
            .register()

        registrar
            .id(ImageComponentData.id)
            .component(ImageComponentRender::class)
            .data(ImageComponentData::class)
            .serializer(ImageComponentData.jsonSerializer)
            .register()
    }
}
