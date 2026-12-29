package indi.dmzz_yyhyy.lightnovelreader.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil3.compose.SubcomposeAsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import indi.dmzz_yyhyy.lightnovelreader.data.image.ImageTransPostProcessingViewModel
import indi.dmzz_yyhyy.lightnovelreader.ui.LocalImageHeaderGetter
import indi.dmzz_yyhyy.lightnovelreader.utils.network.UserAgentGenerator
import io.nightfish.lightnovelreader.api.image.ImagePostProcessingPipeline
import kotlinx.coroutines.Dispatchers

@Composable
fun Cover(
    width: Dp,
    height: Dp,
    uri: Uri,
    title: String,
    rounded: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(width, height)
            .graphicsLayer {
                shape = RoundedCornerShape(rounded)
                clip = true
            }
    ) {
        if (uri == Uri.EMPTY) {
            DefaultBookCover(title = title, width = width, height = height)
        } else {
            RemoteBookCover(width = width, height = height, uri = uri)
        }
    }
}

@Composable
internal fun rememberCoverRequest(uri: Uri, headers: Map<String, String>): ImageRequest {
    val context = LocalContext.current
    val imageTransPostProcessingViewModel = hiltViewModel<ImageTransPostProcessingViewModel>()
    return remember(uri, headers) {
        val transformations = imageTransPostProcessingViewModel
            .imageTransPostProcessingManager
            .getCoil3Transformations(ImagePostProcessingPipeline.bookCover, uri)
        ImageRequest.Builder(context)
            .data(uri)
            .transformations(transformations)
            .crossfade(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .interceptorCoroutineContext(Dispatchers.Default)
            .httpHeaders(
                NetworkHeaders.Builder().apply {
                    headers.forEach { (key, value) -> add(key, value) }
                    if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                        add("User-Agent", UserAgentGenerator.generate())
                    }
                }.build()
            )
            .build()
    }
}

@Composable
private fun RemoteBookCover(width: Dp, height: Dp, uri: Uri) {
    val headers = LocalImageHeaderGetter.current()
    SubcomposeAsyncImage(
        model = rememberCoverRequest(uri, headers),
        contentDescription = "cover",
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(width, height),
        loading = {
            Box(
                modifier = Modifier
                    .size(width, height)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(width.times(0.3f))
                )
            }
        },
        error = {
            Box(
                modifier = Modifier
                    .size(width, height)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            )
        },
    )
}
