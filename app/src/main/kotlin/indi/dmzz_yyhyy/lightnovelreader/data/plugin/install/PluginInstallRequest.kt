package indi.dmzz_yyhyy.lightnovelreader.data.plugin.install

import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import java.io.File

internal sealed interface PluginInstallRequest {
    val file: File

    data class Install(override val file: File) : PluginInstallRequest

    data class Update(
        override val file: File,
        val installed: PluginMetadata,
        val expectedVersion: Int
    ) : PluginInstallRequest
}
