package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import android.util.Log
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.fold
import indi.dmzz_yyhyy.lightnovelreader.BuildConfig
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginSource
import indi.dmzz_yyhyy.lightnovelreader.utils.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class PluginUpdateChecks(
    val updates: Map<String, PluginUpdateInfo> = emptyMap(),
    val failures: Map<String, Throwable> = emptyMap()
)

@Singleton
class PluginUpdateCheckRepository @Inject constructor(
    private val pluginManager: PluginManager
) {
    companion object {
        private const val TAG = "PluginUpdateCheck"
    }

    private val _checks = MutableStateFlow(PluginUpdateChecks())
    val checks: StateFlow<PluginUpdateChecks> = _checks

    private val json = Json { ignoreUnknownKeys = true }
    private val base = "eNpb85aBtYRBK6OkpKDYSl-_IKc0PTOvWC8vsSgzO18vvyhdP7EgEyZsn5liCwDAsBIV"
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    init {
        pluginManager.addOnInitializedCallback {
            coroutineScope.launch { checkAll() }
        }
    }

    private suspend fun checkAll() {
        val previous = _checks.value.updates
        val updates = mutableMapOf<String, PluginUpdateInfo>()
        val failures = mutableMapOf<String, Throwable>()
        for (plugin in pluginManager.allPluginList.toList()) {
            if (plugin.source == PluginSource.InstalledApp) continue
            val id = plugin.packageName
            checkUpdate(plugin).fold(
                success = { info ->
                    if (info != null) updates[id] = info
                },
                failure = { error ->
                    Log.w(TAG, "Could not check updates for $id", error)
                    failures[id] = error
                    previous[id]?.let { updates[id] = it }
                }
            )
        }
        _checks.emit(PluginUpdateChecks(updates, failures))
    }

    private fun checkUpdate(plugin: PluginMetadata): Result<PluginUpdateInfo?, Throwable> = runSuspendCatching {
        val id = plugin.packageName
        val url = "${update(base)}$id&ref=lnr-app&ver=${BuildConfig.VERSION_NAME}"
        val request = Request.Builder().url(url).get().build()
        val body = httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            response.body.string()
        }
        val payload = checkNotNull(json.parseToJsonElement(body).jsonObject["plugin"]) {
            "Plugin is missing from the store response"
        }
        val storePlugin = json.decodeFromJsonElement(StorePlugin.serializer(), payload)
        val version = checkNotNull(storePlugin.release.versionCode) {
            "Plugin update is missing a version code"
        }
        if (version > plugin.version) {
            PluginUpdateInfo(id, storePlugin.release.versionName, storePlugin)
        } else null
    }
}
