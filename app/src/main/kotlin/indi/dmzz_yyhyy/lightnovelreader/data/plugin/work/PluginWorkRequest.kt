package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import androidx.work.Data
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class PluginWorkBackendType { WORK, FOREGROUND_WORK, UIDT }

@Serializable
data class PluginWorkRequest(
    val id: String,
    val owner: String,
    val generation: String,
    val name: String,
    val payload: String,
    val backend: PluginWorkBackendType,
    val title: String? = null
) {
    fun toData(): Data = Data.Builder().putString(INPUT, Json.encodeToString(this)).build()

    companion object {
        const val INPUT = "plugin_work_request"
        const val OWNER = "plugin_work_owner"
        const val INSTANCE_ID = "plugin_work_instance"

        fun ownerTag(owner: String): String = "plugin-work:$owner"
    }
}
