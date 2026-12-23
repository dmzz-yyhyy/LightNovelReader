package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginDownload
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallCandidate
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginReleaseInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class StorePlugin(
    val id: String,
    val name: String,
    val author: String,
    val summary: String,
    val description: String = "",
    @SerialName("is_nsfw") val isNsfw: Boolean = false,
    val compatibility: Compatibility = Compatibility(),
    val release: Release,
    val assets: Assets = Assets(),
    val download: Download,
    val changelog: String = ""
) {
    @Serializable
    data class Compatibility(
        @SerialName("target_api") val targetApi: Int? = null
    )

    @Serializable
    data class Release(
        @SerialName("version_name") val versionName: String,
        @SerialName("version_code") val versionCode: Int? = null
    )

    @Serializable
    data class Assets(
        val icon: Icon? = null
    ) {
        @Serializable
        data class Icon(val url: String)
    }

    @Serializable
    data class Download(
        val type: String,
        @SerialName("output_file") val outputFile: String,
        @SerialName("size_bytes") val sizeBytes: Long? = null,
        val parts: List<Part>
    ) {
        @Serializable
        data class Part(
            @SerialName("file_name") val fileName: String,
            val url: String,
            @SerialName("size_bytes") val sizeBytes: Long? = null
        )
    }
}

internal fun StorePlugin.toInstallCandidate(): Result<PluginInstallCandidate.Store, Throwable> {
    val parts = download.parts
    if (parts.isEmpty()) return Err(PluginUpdateError.MissingDownload())
    val packageDownload = if (download.type == "multipart_zip") {
        PluginDownload.MultipartZip(parts.map { part ->
            part.url.toHttpUrlOrNull() ?: return Err(PluginUpdateError.InvalidStoreResponse())
        })
    } else {
        val url = parts.first().url.toHttpUrlOrNull()
            ?: return Err(PluginUpdateError.InvalidStoreResponse())
        PluginDownload.Single(url)
    }
    val info = PluginReleaseInfo(
        name = name,
        author = author,
        summary = summary,
        description = description,
        isNsfw = isNsfw,
        targetApi = compatibility.targetApi,
        versionName = release.versionName,
        iconUrl = assets.icon?.url,
        changelog = changelog,
        sizeBytes = download.sizeBytes ?: parts.mapNotNull { it.sizeBytes }
            .takeIf { it.isNotEmpty() }?.sum()
    )
    return Ok(PluginInstallCandidate.Store(info, packageDownload))
}
