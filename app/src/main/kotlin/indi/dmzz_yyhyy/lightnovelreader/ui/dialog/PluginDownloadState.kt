package indi.dmzz_yyhyy.lightnovelreader.ui.dialog

import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallCandidate

sealed interface PluginDownloadState {
    data object Loading : PluginDownloadState
    data class Ready(val candidate: PluginInstallCandidate) : PluginDownloadState
    data class Downloading(val candidate: PluginInstallCandidate, val progress: Float) :
        PluginDownloadState

    data class Error(val message: String) : PluginDownloadState
}
