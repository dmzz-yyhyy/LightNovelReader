package indi.dmzz_yyhyy.lightnovelreader.data.plugin.install

import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import okhttp3.HttpUrl

sealed interface PluginInstallCandidate {
    val info: PluginReleaseInfo
    val download: PluginDownload

    data class Store(
        override val info: PluginReleaseInfo,
        override val download: PluginDownload
    ) : PluginInstallCandidate

    data class Update(
        override val info: PluginReleaseInfo,
        override val download: PluginDownload.Single,
        val installed: PluginMetadata,
        val expectedVersion: Int
    ) : PluginInstallCandidate
}

data class PluginReleaseInfo(
    val name: String,
    val author: String,
    val summary: String,
    val description: String,
    val isNsfw: Boolean,
    val targetApi: Int?,
    val versionName: String,
    val iconUrl: String?,
    val changelog: String,
    val sizeBytes: Long? = null
)

sealed interface PluginDownload {
    data class Single(val url: HttpUrl, val sha1: String? = null) : PluginDownload
    data class MultipartZip(val parts: List<HttpUrl>) : PluginDownload
}
