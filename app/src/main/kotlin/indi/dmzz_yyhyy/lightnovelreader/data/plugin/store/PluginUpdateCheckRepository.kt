package indi.dmzz_yyhyy.lightnovelreader.data.plugin.store

import android.util.Log
import androidx.compose.runtime.snapshotFlow
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.fold
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginSource
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "PluginUpdateCheck"
private const val MAX_CONCURRENT_CHECKS = 3
private const val MAX_MANIFEST_BYTES = 1024L * 1024L

data class PluginUpdateChecks(
    val updates: Map<String, PluginInstallCandidate.Update> = emptyMap(),
    val failures: Map<String, Throwable> = emptyMap()
)

@Singleton
class PluginUpdateCheckRepository @Inject constructor(pluginManager: PluginManager) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val session = PluginUpdateSession(pluginManager::installedPluginSnapshot, client)
    val checks: StateFlow<PluginUpdateChecks> = session.checks

    init {
        pluginManager.addOnInitializedCallback {
            val installed = pluginManager.installedPluginSnapshot()
            scope.launch { session.observeInstalled(installed) }
            scope.launch { session.checkAll(installed) }
        }
    }
}

internal class PluginUpdateSession(
    private val current: () -> List<PluginMetadata>,
    private val client: Call.Factory
) {
    private val results = MutableStateFlow(PluginUpdateChecks())
    val checks: StateFlow<PluginUpdateChecks> = results
    private val resultLock = Any()
    private val permits = Semaphore(MAX_CONCURRENT_CHECKS)

    suspend fun checkAll(installed: List<PluginMetadata>) = coroutineScope {
        for (plugin in installed) {
            launch {
                permits.withPermit {
                    if (!isCurrent(plugin)) return@withPermit
                    val id = plugin.packageName
                    checkPluginUpdate(plugin, client).fold(
                        success = { update ->
                            if (update != null) publish(plugin) {
                                it.copy(
                                    updates = it.updates + (id to update),
                                    failures = it.failures - id
                                )
                            }
                        },
                        failure = { error ->
                            Log.w(TAG, "Could not check updates for $id", error)
                            publish(plugin) {
                                it.copy(
                                    updates = it.updates - id,
                                    failures = it.failures + (id to error)
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    // 相同版本的覆盖安装也会替换元数据实例，不能复用旧实例的检查结果。
    private fun isCurrent(plugin: PluginMetadata) = current().any { it === plugin }

    private fun publish(
        plugin: PluginMetadata,
        change: (PluginUpdateChecks) -> PluginUpdateChecks
    ) {
        synchronized(resultLock) {
            if (isCurrent(plugin)) results.value = change(results.value)
        }
    }

    suspend fun observeInstalled(installed: List<PluginMetadata>) {
        snapshotFlow {
            val snapshot = current()
            installed.filterNot { plugin -> snapshot.any { it === plugin } }.map { it.packageName }
        }.collect { removed ->
            synchronized(resultLock) {
                val previous = results.value
                results.value =
                    PluginUpdateChecks(previous.updates - removed, previous.failures - removed)
            }
        }
    }
}

internal suspend fun checkPluginUpdate(
    plugin: PluginMetadata,
    client: Call.Factory
): Result<PluginInstallCandidate.Update?, Throwable> {
    if (plugin.source == PluginSource.InstalledApp || plugin.updateUrl.isBlank()) return Ok(null)
    val url = plugin.updateUrl.toHttpUrlOrNull()?.takeIf { it.isHttps }
        ?: return Err(PluginUpdateError.InvalidUrl())
    val request = Request.Builder().url(url).build()
    return client.requestPlugin(request) { response ->
        val body = response.body
        // 对没有 Content-Length 和透明解压的响应同样限制实际读取量。
        if (body.contentLength() > MAX_MANIFEST_BYTES || body.source()
                .request(MAX_MANIFEST_BYTES + 1)
        ) {
            return@requestPlugin Err(PluginUpdateError.ManifestTooLarge())
        }
        parsePluginUpdate(plugin, response.request.url, body.string())
    }
}
