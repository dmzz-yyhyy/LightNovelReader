package indi.dmzz_yyhyy.lightnovelreader.data.image

import android.net.Uri
import coil3.transform.Transformation
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.image.ImagePostProcessingPipeline
import io.nightfish.lightnovelreader.api.image.ImageTransPostProcessingManagerApi
import io.nightfish.lightnovelreader.api.image.ImageTransformation
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImageTransPostProcessingManager @Inject constructor() : ImageTransPostProcessingManagerApi {
    private data class TransformationRegistration(
        val owner: PluginScope?,
        val transformation: ImageTransformation
    )

    private class PipelineRegistration(val owner: PluginScope?) {
        val transformations =
            linkedMapOf<Identifier.ImageTransformation, TransformationRegistration>()
    }

    private val lock = Any()
    private val pipelines = linkedMapOf<Identifier.ImagePipeline, PipelineRegistration>()

    override fun registerImagePostProcessPipeline(identifier: Identifier.ImagePipeline) {
        registerPipeline(identifier, null)
    }

    override fun registerImageTransformation(
        pipeline: Identifier.ImagePipeline,
        transformationIdentifier: Identifier.ImageTransformation,
        transformation: ImageTransformation
    ) {
        registerTransformation(pipeline, transformationIdentifier, transformation, null)
    }

    fun scoped(scope: PluginScope): ImageTransPostProcessingManagerApi =
        object : ImageTransPostProcessingManagerApi by this {
            override fun registerImagePostProcessPipeline(identifier: Identifier.ImagePipeline) {
                scope.register(this@ImageTransPostProcessingManager, { removeScope(scope) }) {
                    registerPipeline(identifier, scope)
                }
            }

            override fun registerImageTransformation(
                pipeline: Identifier.ImagePipeline,
                transformationIdentifier: Identifier.ImageTransformation,
                transformation: ImageTransformation
            ) {
                scope.register(this@ImageTransPostProcessingManager, { removeScope(scope) }) {
                    registerTransformation(
                        pipeline,
                        transformationIdentifier,
                        transformation,
                        scope
                    )
                }
            }
        }

    private fun registerPipeline(identifier: Identifier.ImagePipeline, owner: PluginScope?) {
        synchronized(lock) { pipelines[identifier] = PipelineRegistration(owner) }
    }

    private fun registerTransformation(
        pipeline: Identifier.ImagePipeline,
        identifier: Identifier.ImageTransformation,
        transformation: ImageTransformation,
        owner: PluginScope?
    ) {
        synchronized(lock) {
            pipelines[pipeline]?.transformations?.set(
                identifier,
                TransformationRegistration(owner, transformation)
            )
        }
    }

    private fun removeScope(scope: PluginScope) {
        synchronized(lock) {
            pipelines.values.removeAll { it.owner === scope }
            pipelines.values.forEach { pipeline ->
                pipeline.transformations.values.removeAll { it.owner === scope }
            }
        }
    }

    override fun getImageTransformations(pipeline: Identifier.ImagePipeline) = synchronized(lock) {
        pipelines[pipeline]?.takeIf { it.owner?.isActive != false }?.transformations
            ?.filterValues { it.owner?.isActive != false }
            ?.map { (id, registration) -> id to registration.transformation }
    }

    override fun getImageTransformation(
        pipeline: Identifier.ImagePipeline,
        transformation: Identifier.ImageTransformation
    ) = synchronized(lock) {
        pipelines[pipeline]?.takeIf { it.owner?.isActive != false }?.transformations
            ?.get(transformation)?.takeIf { it.owner?.isActive != false }?.transformation
    }

    override fun unregisterTransformations(
        pipeline: Identifier.ImagePipeline,
        transformation: Identifier.ImageTransformation
    ) {
        synchronized(lock) { pipelines[pipeline]?.transformations?.remove(transformation) }
    }

    fun getCoil3Transformations(
        pipeline: Identifier.ImagePipeline,
        uri: Uri
    ): List<Transformation> {
        val transformations = getImageTransformations(pipeline) ?: return emptyList()
        if (transformations.isEmpty()) return emptyList()
        return transformations.map {
            Coil3Transformation(it.first, uri, it.second)
        }
    }

    init {
        registerImagePostProcessPipeline(ImagePostProcessingPipeline.imageComponent)
        registerImagePostProcessPipeline(ImagePostProcessingPipeline.bookCover)
    }
}