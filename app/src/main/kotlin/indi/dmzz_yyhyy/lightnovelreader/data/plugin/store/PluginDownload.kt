package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import android.util.Log
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.map
import com.github.michaelbull.result.onErr
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginDownload
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

private const val TAG = "PluginDownload"

internal fun deletePluginTempFile(file: File) {
    runSuspendCatching {
        if (!file.delete() && file.exists()) Log.w(TAG, "Could not delete $file")
    }.onErr { Log.w(TAG, "Could not delete $file", it) }
}

internal suspend fun downloadPluginPackage(
    client: Call.Factory,
    download: PluginDownload,
    directory: File,
    onProgress: (Float) -> Unit
): Result<File, Throwable> {
    if (download is PluginDownload.MultipartZip && download.parts.isEmpty()) {
        return Err(PluginUpdateError.MissingDownload())
    }
    return runSuspendCatching {
        directory.mkdirs()
        File.createTempFile("store_", ".lnrp", directory)
    }.andThen { destination ->
        var completed = false
        try {
            val result = when (download) {
                is PluginDownload.MultipartZip ->
                    downloadArchive(client, download.parts, directory, destination, onProgress)

                is PluginDownload.Single -> runSuspendCatching {
                    destination.outputStream().use { output ->
                        downloadPluginFile(client, download.url, output, download.sha1, onProgress)
                    }
                }.flatten()
            }
            currentCoroutineContext().ensureActive()
            completed = result.isOk
            result.map { destination }
        } finally {
            if (!completed) deletePluginTempFile(destination)
        }
    }
}

private suspend fun downloadArchive(
    client: Call.Factory,
    parts: List<HttpUrl>,
    directory: File,
    destination: File,
    onProgress: (Float) -> Unit
): Result<Unit, Throwable> = runSuspendCatching {
    val archive = File.createTempFile("store_", ".zip", directory)
    try {
        // 分片按顺序写入同一个压缩包，避免产生额外的分片文件。
        archive.outputStream().buffered().use { output ->
            parts.forEachIndexed { index, part ->
                downloadPluginFile(client, part, output) { progress ->
                    onProgress((index + progress) / parts.size)
                }.onErr { return@runSuspendCatching Err(it) }
            }
        }
        ZipFile(archive).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull {
                !it.isDirectory && (it.name.endsWith(".lnrp") || it.name.endsWith(".apk"))
            } ?: return@runSuspendCatching Err(PluginUpdateError.MissingPackage())
            zip.getInputStream(entry).use { input ->
                destination.outputStream().use { output ->
                    input.copyPluginTo(output)
                }
            }
        }
        Ok(Unit)
    } finally {
        deletePluginTempFile(archive)
    }
}.flatten()

private suspend fun downloadPluginFile(
    client: Call.Factory,
    url: HttpUrl,
    output: OutputStream,
    sha1: String? = null,
    onProgress: (Float) -> Unit
): Result<Unit, Throwable> = client.requestPlugin(Request.Builder().url(url).build()) { response ->
    val digest = sha1?.let { MessageDigest.getInstance("SHA-1") }
    val body = response.body
    body.byteStream().copyPluginTo(output, digest, body.contentLength(), onProgress)
    if (digest != null && !digest.digest().toByteString().hex().equals(sha1, ignoreCase = true)) {
        return@requestPlugin Err(PluginUpdateError.ChecksumMismatch())
    }
    onProgress(1f)
    Ok(Unit)
}

private suspend fun InputStream.copyPluginTo(
    output: OutputStream,
    digest: MessageDigest? = null,
    total: Long = -1L,
    onProgress: (Float) -> Unit = {}
) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var downloaded = 0L
    val context = currentCoroutineContext()
    while (true) {
        context.ensureActive()
        val count = read(buffer)
        if (count == -1) break
        output.write(buffer, 0, count)
        digest?.update(buffer, 0, count)
        downloaded += count
        if (total > 0) onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
    }
}
