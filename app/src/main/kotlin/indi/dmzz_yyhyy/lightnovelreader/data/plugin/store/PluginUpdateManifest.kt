package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.mapError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginDownload
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallCandidate
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginReleaseInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.peanuuutz.tomlkt.Toml
import okhttp3.HttpUrl

private val sha1Pattern = Regex("[a-fA-F0-9]{40}")
private val manifestToml = Toml { ignoreUnknownKeys = true }

@Serializable
private data class PluginUpdateManifest(
    val id: String,
    val name: String? = null,
    val author: String? = null,
    val summary: String? = null,
    val description: String = "",
    @SerialName("is_nsfw") val isNsfw: Boolean = false,
    @SerialName("target_api") val targetApi: Int? = null,
    val release: Release,
    val assets: Assets = Assets()
) {
    @Serializable
    data class Release(
        @SerialName("version_code") val versionCode: Int,
        @SerialName("version_name") val versionName: String? = null,
        val changelog: String = "",
        val download: Download? = null
    )

    @Serializable
    data class Download(
        val file: String,
        val sha1: String? = null
    )

    @Serializable
    data class Assets(val icon: String? = null)
}

internal fun parsePluginUpdate(
    installed: PluginMetadata,
    url: HttpUrl,
    body: String
): Result<PluginInstallCandidate.Update?, Throwable> = runSuspendCatching {
    manifestToml.decodeFromString(PluginUpdateManifest.serializer(), body)
}.mapError { PluginUpdateError.InvalidManifest(it) }.andThen { manifest ->
    if (manifest.id != installed.packageName) {
        return@andThen Err(PluginUpdateError.Mismatch())
    }
    val release = manifest.release
    if (release.versionCode <= installed.version) return@andThen Ok(null)
    val download = release.download
    if (release.versionName.isNullOrBlank() || download == null || download.file.isBlank()) {
        return@andThen Err(PluginUpdateError.InvalidManifest())
    }
    val downloadUrl = url.resolve(download.file)?.takeIf { it.isHttps }
        ?: return@andThen Err(PluginUpdateError.InvalidUrl())
    if (download.sha1 != null && !download.sha1.matches(sha1Pattern)) {
        return@andThen Err(PluginUpdateError.InvalidManifest())
    }
    val icon = manifest.assets.icon?.let(url::resolve)?.takeIf { it.isHttps }
    val info = PluginReleaseInfo(
        name = manifest.name ?: installed.name,
        author = manifest.author ?: installed.author,
        summary = manifest.summary ?: installed.description,
        description = manifest.description,
        isNsfw = manifest.isNsfw,
        targetApi = manifest.targetApi,
        versionName = release.versionName,
        iconUrl = icon?.toString(),
        changelog = release.changelog
    )
    Ok(
        PluginInstallCandidate.Update(
            info = info,
            download = PluginDownload.Single(downloadUrl, download.sha1),
            installed = installed,
            expectedVersion = release.versionCode
        )
    )
}
