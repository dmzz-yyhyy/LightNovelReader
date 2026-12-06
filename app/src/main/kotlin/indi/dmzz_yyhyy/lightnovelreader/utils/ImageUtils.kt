package indi.dmzz_yyhyy.lightnovelreader.utils

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.runCatching
import indi.dmzz_yyhyy.lightnovelreader.utils.network.UserAgentGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

object ImageUtils {
    suspend fun uriToBitmap(
        imageUri: Uri,
        context: Context,
        header: Map<String, String> = emptyMap()
    ): Result<Bitmap, Throwable> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val loader = ImageLoader(context)
            val request = ImageRequest.Builder(context)
                .data(imageUri)
                .interceptorCoroutineContext(Dispatchers.IO)
                .httpHeaders(
                    NetworkHeaders.Builder().apply {
                        header.forEach { (key, value) -> add(key, value) }
                        if (header.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                            add("User-Agent", UserAgentGenerator.generate())
                        }
                    }.build()
                )
                .build()

            val result = loader.execute(request)

            if (result is SuccessResult) {
                val bitmap = (result.image as? BitmapImage)?.bitmap
                if (bitmap != null) {
                    Ok(bitmap)
                } else {
                    Err(Throwable("Failed to cast image to BitmapImage"))
                }
            } else if (result is ErrorResult) {
                Err(result.throwable)
            } else {
                Err(Throwable("Unknown result type"))
            }
        }.flatten()
    }

    suspend fun saveBitmapAsPng(
        context: Context,
        bitmap: Bitmap
    ): Result<String, Throwable> =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            var pendingImage: Uri? = null
            try {
                runSuspendCatching {
                    val fileName = "${System.currentTimeMillis()}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_PICTURES}/LightNovelReader"
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }

                    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
                        "Could not allocate an image in MediaStore"
                    }
                    pendingImage = uri
                    checkNotNull(resolver.openOutputStream(uri)) { "Could not open the image destination" }
                        .use { out ->
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                "Could not encode the image as PNG"
                            }
                        }

                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    ensureActive()
                    check(resolver.update(uri, values, null, null) > 0) { "Could not publish the image" }
                    pendingImage = null
                    fileName
                }
            } finally {
                pendingImage?.let { uri ->
                    runCatching { resolver.delete(uri, null, null) }
                        .onErr { Log.w("ImageUtils", "Could not remove the incomplete image", it) }
                }
            }
        }
}
