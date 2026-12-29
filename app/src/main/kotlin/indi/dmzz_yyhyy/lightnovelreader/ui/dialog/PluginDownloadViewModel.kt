package indi.dmzz_yyhyy.lightnovelreader.ui.dialog

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.mapError
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.BuildConfig
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallCandidate
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallRequest
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateCheckRepository
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.StorePlugin
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.deletePluginTempFile
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.downloadPluginPackage
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.pluginErrorMessage
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.requestPlugin
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.toInstallCandidate
import indi.dmzz_yyhyy.lightnovelreader.utils.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltViewModel
class PluginDownloadViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val updateRepository: PluginUpdateCheckRepository,
    private val pluginManager: PluginManager
) : ViewModel() {
    companion object {
        private const val TAG = "PluginDownload"
    }

    var state: PluginDownloadState by mutableStateOf(PluginDownloadState.Loading)
    private val base = "eNpb85aBtYRBK6OkpKDYSl-_IKc0PTOvWC8vsSgzO18vvyhdP7EgEyZsn5liCwDAsBIV"

    // 发送后由通道负责未交付的文件，接收成功后交给安装器清理。
    private val _navigateToInstall = Channel<PluginInstallRequest>(
        onUndeliveredElement = { deletePluginTempFile(it.file) }
    )
    internal val navigateToInstall = _navigateToInstall.receiveAsFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val updateClient = httpClient.newBuilder().followSslRedirects(false).build()

    fun loadUpdate(packageName: String) {
        if (state !is PluginDownloadState.Loading) return
        val info = updateRepository.checks.value.updates[packageName]
        state = if (info == null) {
            PluginDownloadState.Error(context.getString(R.string.plugin_update_unavailable))
        } else PluginDownloadState.Ready(info)
    }

    fun loadStore(pluginId: String) {
        if (state !is PluginDownloadState.Loading) return
        viewModelScope.launch(Dispatchers.IO) {
            loadStorePlugin(pluginId)
                .onOk { state = PluginDownloadState.Ready(it) }
                .onErr { showFailure(it, R.string.plugin_store_load_failed_desc) }
        }
    }

    private suspend fun loadStorePlugin(pluginId: String): Result<PluginInstallCandidate.Store, Throwable> =
        runSuspendCatching {
            val url = "${update(base)}$pluginId&ref=lnr-app&ver=${BuildConfig.VERSION_NAME}"
            Request.Builder().url(url).build()
        }.andThen { request ->
            httpClient.requestPlugin(request) { response ->
                val body = response.body.string()
                runSuspendCatching {
                    val payload = json.parseToJsonElement(body).jsonObject["plugin"]
                        ?: return@runSuspendCatching Err(PluginUpdateError.InvalidStoreResponse())
                    Ok(json.decodeFromJsonElement(StorePlugin.serializer(), payload))
                }.mapError { PluginUpdateError.InvalidStoreResponse(it) }.flatten()
            }
        }.andThen { it.toInstallCandidate() }

    fun install() {
        val candidate = (state as? PluginDownloadState.Ready)?.candidate ?: return
        state = PluginDownloadState.Downloading(candidate, 0f)
        viewModelScope.launch(Dispatchers.IO) {
            val client = when (candidate) {
                is PluginInstallCandidate.Store -> httpClient
                is PluginInstallCandidate.Update -> updateClient
            }
            downloadPluginPackage(
                client,
                candidate.download,
                pluginManager.pluginsTempDir
            ) { progress ->
                state = PluginDownloadState.Downloading(candidate, progress)
            }.onErr { showFailure(it, R.string.plugin_download_failed) }
                .onOk { file ->
                    val request = when (candidate) {
                        is PluginInstallCandidate.Store -> PluginInstallRequest.Install(file)
                        is PluginInstallCandidate.Update -> PluginInstallRequest.Update(
                            file,
                            candidate.installed,
                            candidate.expectedVersion
                        )
                    }
                    _navigateToInstall.send(request)
                }
        }
    }

    private fun showFailure(error: Throwable, @StringRes fallback: Int) {
        Log.e(TAG, "Plugin request failed", error)
        state = PluginDownloadState.Error(
            if (error is PluginUpdateError) context.pluginErrorMessage(error) else context.getString(
                fallback
            )
        )
    }
}
