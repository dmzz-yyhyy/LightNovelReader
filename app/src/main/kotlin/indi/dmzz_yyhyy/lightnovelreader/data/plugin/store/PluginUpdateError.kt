package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import android.content.Context
import indi.dmzz_yyhyy.lightnovelreader.R

internal sealed class PluginUpdateError(message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    class Http(val statusCode: Int) : PluginUpdateError("HTTP $statusCode")
    class ManifestTooLarge : PluginUpdateError("Plugin manifest exceeds 1 MiB")
    class Stale : PluginUpdateError("The installed plugin changed or is unavailable")
    class InvalidUrl : PluginUpdateError("Invalid plugin update URL")
    class InvalidManifest(cause: Throwable? = null) :
        PluginUpdateError("Invalid plugin update manifest", cause)

    class Mismatch : PluginUpdateError("Plugin package or version mismatch")
    class ChecksumMismatch : PluginUpdateError("Plugin SHA-1 mismatch")
    class MissingDownload : PluginUpdateError("Missing plugin download")
    class MissingPackage : PluginUpdateError("No plugin package in archive")
    class InvalidStoreResponse(cause: Throwable? = null) :
        PluginUpdateError("Invalid store response", cause)
}

internal fun Context.pluginErrorMessage(error: Throwable): String = when (error) {
    is PluginUpdateError.Http -> getString(R.string.plugin_request_http_failed, error.statusCode)
    is PluginUpdateError.ManifestTooLarge -> getString(R.string.plugin_update_too_large)
    is PluginUpdateError.Stale -> getString(R.string.plugin_update_unavailable)
    is PluginUpdateError.InvalidUrl -> getString(R.string.plugin_update_url_invalid)
    is PluginUpdateError.InvalidManifest -> getString(R.string.plugin_update_invalid_manifest)
    is PluginUpdateError.Mismatch -> getString(R.string.plugin_update_mismatch)
    is PluginUpdateError.ChecksumMismatch -> getString(R.string.plugin_update_checksum_failed)
    is PluginUpdateError.MissingDownload -> getString(R.string.plugin_download_missing)
    is PluginUpdateError.MissingPackage -> getString(R.string.plugin_archive_missing_package)
    is PluginUpdateError.InvalidStoreResponse -> getString(R.string.plugin_store_load_failed_desc)
    else -> getString(R.string.plugin_request_failed)
}
