package indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginAppInfo
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginMetadata
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateCheckRepository
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.utils.ApkSignatureInfo
import indi.dmzz_yyhyy.lightnovelreader.utils.getApkSignatures
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class PluginManagerViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    val pluginManager: PluginManager,
    val userDataRepository: UserDataRepository,
    val pluginUpdateCheckRepository: PluginUpdateCheckRepository,
) : ViewModel() {

    private val enabledPluginUserData =
        userDataRepository.userData(UserDataPath.Plugin.EnabledPlugins)
    private val settingsChanges = Mutex()
    val enabledPluginFlow = enabledPluginUserData.getFlowWithDefault(emptyList())

    val pluginList: List<PluginMetadata> = pluginManager.allPluginList
    val errorMessageMap: Map<String, String> = pluginManager.errorPluginMap
    val scannedPluginApps: List<PluginAppInfo> = pluginManager.appPluginInfos

    val pluginUpdateChecks get() = pluginUpdateCheckRepository.checks

    private val _snackbarFlow = MutableSharedFlow<String>()
    val snackbarFlow = _snackbarFlow.asSharedFlow()

    fun onClickEnabledSwitch(pluginInfo: PluginMetadata) {
        viewModelScope.launch {
            val packageName = pluginInfo.packageName
            val change = settingsChanges.withLock {
                withContext(Dispatchers.IO) {
                    runSuspendCatching {
                        val current = enabledPluginUserData.getOrDefault(emptyList())
                        val disabling = packageName in current
                        enabledPluginUserData.set(if (disabling) current - packageName else current + packageName)
                        disabling
                    }
                }
            }
            change.onErr(::showUnloadError).onOk { disabling ->
                if (disabling) withContext(Dispatchers.IO) {
                    pluginManager.unloadDisabledPlugin(packageName).onErr(::showUnloadError)
                }
            }
        }
    }

    fun deletePlugin(packageName: String, onForceRequired: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            pluginManager.deletePlugin(packageName).onErr { error ->
                if (error is PluginManager.PluginWorkStillRunning) {
                    withContext(Dispatchers.Main) { onForceRequired() }
                } else {
                    showUnloadError(error)
                }
            }
        }
    }

    fun showSnackbar(message: String) {
        viewModelScope.launch(Dispatchers.Main) { _snackbarFlow.emit(message) }
    }

    fun getPluginSignatures(packageName: String): List<ApkSignatureInfo>? {
        val pluginDir = pluginManager.getPluginDir(packageName)
        val pluginFile = pluginManager.getPluginFile(pluginDir)
        if (!pluginFile.exists()) return null
        return getApkSignatures(pluginFile)
    }

    fun getPluginFile(packageName: String): File =
        pluginManager.getPluginFile(pluginManager.getPluginDir(packageName))

    suspend fun closeDisabledPluginsForRestart() =
        settingsChanges.withLock {
            withContext(Dispatchers.IO) { pluginManager.closeDisabledPluginsForRestart().onErr(::showUnloadError) }
        }

    private fun showUnloadError(error: Throwable) {
        Log.e("PluginManager", "Could not change plugin lifecycle", error)
        showSnackbar(context.getString(R.string.plugin_unload_failed_with_reason, error.localizedMessage.orEmpty()))
    }

    @Composable
    fun PluginContent(id: String, paddingValues: PaddingValues) {
        pluginManager.PluginContent(id, paddingValues)
    }
}
