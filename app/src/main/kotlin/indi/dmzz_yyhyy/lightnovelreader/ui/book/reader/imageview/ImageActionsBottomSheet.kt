package indi.dmzz_yyhyy.lightnovelreader.ui.book.reader.imageview

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.SettingsCategory
import indi.dmzz_yyhyy.lightnovelreader.utils.ImageUtils
import io.nightfish.lightnovelreader.api.ui.components.SettingsClickableEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageActionsBottomSheet(
    imageUri: Uri,
    header: Map<String, String>,
    scope: CoroutineScope,
    onDismissRequest: () -> Unit,
    onView: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val resources = LocalResources.current

    ModalBottomSheet(onDismissRequest = onDismissRequest) {
        SettingsCategory {
            if (onView != null) {
                SettingsClickableEntry(
                    modifier = Modifier.background(colorScheme.surfaceContainer),
                    painter = painterResource(R.drawable.fullscreen_24px),
                    title = stringResource(R.string.view_image)
                ) {
                    onDismissRequest()
                    onView()
                }
            }
            SettingsClickableEntry(
                modifier = Modifier.background(colorScheme.surfaceContainer),
                painter = painterResource(R.drawable.save_24px),
                title = stringResource(R.string.save_image)
            ) {
                onDismissRequest()
                scope.launch {
                    ImageUtils.uriToBitmap(imageUri, context, header).andThen { bitmap ->
                        ImageUtils.saveBitmapAsPng(context, bitmap)
                    }.onOk { path ->
                        val message = resources.getString(R.string.saved_to_pictures_dir, path)
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }.onErr {
                        Toast.makeText(context, R.string.save_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            SettingsClickableEntry(
                modifier = Modifier.background(colorScheme.surfaceContainer),
                painter = painterResource(R.drawable.ios_share_24px),
                title = stringResource(R.string.share_image)
            ) {
                onDismissRequest()
                scope.launch {
                    ImageUtils.uriToBitmap(imageUri, context, header).andThen { bitmap ->
                        runSuspendCatching { shareImage(context, bitmap) }
                    }.onErr {
                        Toast.makeText(context, R.string.share_image_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

private suspend fun shareImage(context: Context, bitmap: Bitmap) {
    val uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared-images").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 86_400_000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val file = File.createTempFile("lnr_", ".png", dir)
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}
