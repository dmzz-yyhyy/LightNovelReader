package indi.dmzz_yyhyy.lightnovelreader.ui.dialog

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.getOrElse
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.PluginManager
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.InstallState
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallRequest
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateCheckRepository
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateChecks
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.deletePluginTempFile
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.pluginErrorMessage
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.DeleteStepState
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.InstallDecision
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.InstallDecisionType
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.InstallStepState
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.MutablePluginInstallerDialogUiState
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.PluginDialogMode
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.PluginInstallInfo
import indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.pluginmanager.PluginInstallerDialogUiState
import io.nightfish.lightnovelreader.api.ApiMetadata
import io.nightfish.lightnovelreader.api.Route
import jakarta.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal fun Route.PluginUpdateInstallerDialog.toInstallRequest(
    file: File,
    checks: PluginUpdateChecks
): Result<PluginInstallRequest.Update, PluginUpdateError> {
    // 保留检查时的插件实例，避免同版本覆盖安装后把旧请求交给新实例。
    val update = checks.updates[packageName] ?: return Err(PluginUpdateError.Stale())
    if (update.expectedVersion != expectedVersion) return Err(PluginUpdateError.Stale())
    return Ok(PluginInstallRequest.Update(file, update.installed, expectedVersion))
}

@HiltViewModel
class PluginInstallerDialogViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val pluginManager: PluginManager,
    private val updateRepository: PluginUpdateCheckRepository
) : ViewModel() {
    companion object {
        private const val TAG = "PluginInstaller"
    }

    private val mutableUiState = MutablePluginInstallerDialogUiState()
    val uiState: PluginInstallerDialogUiState = mutableUiState

    private val _snackbarFlow = MutableSharedFlow<String>()
    val snackbarFlow = _snackbarFlow.asSharedFlow()

    private var currentJob: Job? = null
    private var userDecisionDeferred: CompletableDeferred<Boolean>? = null

    private fun getErrorMessage(throwable: Throwable): String {
        return when (throwable) {
            is PluginUpdateError -> context.pluginErrorMessage(throwable)

            is PluginInstallError.PluginNotSupport -> context.getString(
                R.string.plugin_error_unsupported_api,
                throwable.pluginUsedApiVersion,
                ApiMetadata.API_VERSION
            )

            is PluginInstallError.AppPluginExist -> context.getString(
                R.string.plugin_error_app_plugin_exist
            )

            is PluginInstallError.CurrentPluginVersionTooHighError -> context.getString(
                R.string.plugin_error_version_too_high
            )

            is PluginInstallError.PluginSignatureNotMatchError -> context.getString(
                R.string.plugin_error_signature_mismatch
            )

            else -> throwable.localizedMessage
                ?: throwable.message
                ?: context.getString(R.string.plugin_error_unknown, throwable.toString())
        }
    }

    fun setSource(source: String) {
        if (source.isBlank() || mutableUiState.mode != PluginDialogMode.Hidden) return
        if (source.startsWith("uninstall:")) {
            startUninstall(source.removePrefix("uninstall:"))
        } else {
            startInstall(source) { Ok(PluginInstallRequest.Install(it)) }
        }
    }

    internal fun setUpdate(route: Route.PluginUpdateInstallerDialog) {
        if (mutableUiState.mode != PluginDialogMode.Hidden) return
        startInstall(route.source) { file ->
            route.toInstallRequest(file, updateRepository.checks.value)
        }
    }

    private fun startInstall(
        uriString: String,
        request: (File) -> Result<PluginInstallRequest, PluginUpdateError>
    ) {
        mutableUiState.mode = PluginDialogMode.Install
        mutableUiState.installStep = InstallStepState.Working
        mutableUiState.installMessage = context.getString(R.string.plugin_install_preparing)
        mutableUiState.installCompletedSuccess = false
        mutableUiState.installCompletedMessage = ""
        mutableUiState.installInfo = null
        mutableUiState.installProgress = null
        mutableUiState.installDecision = null

        currentJob = viewModelScope.launch(Dispatchers.IO) {
            val tempFile = copyUriToTempFile(uriString.toUri()).getOrElse { error ->
                Log.e(TAG, "Could not prepare plugin file", error)
                withContext(Dispatchers.Main) {
                    mutableUiState.installStep = InstallStepState.Completed
                    mutableUiState.installCompletedSuccess = false
                    mutableUiState.installCompletedMessage =
                        context.getString(R.string.plugin_install_read_failed)
                }
                return@launch
            }
            try {
                withContext(Dispatchers.Main) {
                    mutableUiState.installMessage =
                        context.getString(R.string.plugin_install_parse_package_info)
                }
                val packageInfo = context.packageManager.getPackageArchiveInfo(tempFile.path, 0)
                if (packageInfo == null) {
                    withContext(Dispatchers.Main) {
                        mutableUiState.installStep = InstallStepState.Completed
                        mutableUiState.installCompletedSuccess = false
                        mutableUiState.installCompletedMessage =
                            context.getString(R.string.plugin_install_read_failed)
                    }
                    return@launch
                }
                val appInfo = packageInfo.applicationInfo
                val pluginLabel = appInfo?.loadLabel(context.packageManager)?.toString()
                    ?: packageInfo.packageName
                val pluginIcon = appInfo?.let {
                    it.sourceDir = tempFile.path
                    it.publicSourceDir = tempFile.path
                    it.loadIcon(context.packageManager)
                }
                val deferred = CompletableDeferred<Boolean>()
                withContext(Dispatchers.Main) {
                    userDecisionDeferred = deferred
                    mutableUiState.installInfo = PluginInstallInfo(
                        packageName = packageInfo.packageName,
                        name = pluginLabel,
                        versionName = packageInfo.versionName ?: "",
                        icon = pluginIcon
                    )
                    mutableUiState.installDecision = InstallDecision(
                        type = InstallDecisionType.ConfirmInstall,
                        message = context.getString(
                            R.string.plugin_install_confirm_body,
                            pluginLabel
                        )
                    )
                    mutableUiState.installStep = InstallStepState.AwaitingDecision
                }

                val confirmed = deferred.await()
                userDecisionDeferred = null

                if (!confirmed) {
                    withContext(Dispatchers.Main) {
                        onCloseDialog()
                    }
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    mutableUiState.installStep = InstallStepState.Working
                    mutableUiState.installDecision = null
                    mutableUiState.installMessage =
                        context.getString(R.string.plugin_install_preparing)
                }

                val states = request(tempFile).fold(
                    success = { pluginManager.installPlugin(it) },
                    failure = { flowOf(InstallState.Error(it)) }
                )
                states.collect { state ->
                    withContext(Dispatchers.Main) {
                        when (state) {
                            is InstallState.Start -> {
                                mutableUiState.installMessage = context.getString(state.strId)
                            }

                            is InstallState.Info -> {
                                mutableUiState.installInfo = PluginInstallInfo(
                                    packageName = state.packageName,
                                    name = state.name,
                                    versionName = state.versionName
                                )
                            }

                            is InstallState.Completed -> {
                                mutableUiState.installStep = InstallStepState.Completed
                                mutableUiState.installCompletedSuccess = true
                                mutableUiState.installCompletedMessage =
                                    context.getString(R.string.plugin_install_completed)
                            }

                            is InstallState.Error -> {
                                Log.e(TAG, "Plugin install failed", state.result)
                                mutableUiState.installStep = InstallStepState.Completed
                                mutableUiState.installCompletedSuccess = false
                                mutableUiState.installCompletedMessage = context.getString(
                                    R.string.plugin_install_failed_with_reason,
                                    getErrorMessage(state.result)
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Plugin install unexpected error", e)
                withContext(Dispatchers.Main) {
                    mutableUiState.installStep = InstallStepState.Completed
                    mutableUiState.installCompletedSuccess = false
                    mutableUiState.installCompletedMessage = context.getString(
                        R.string.plugin_install_failed_with_reason,
                        getErrorMessage(e)
                    )
                }
            } finally {
                userDecisionDeferred = null
                deletePluginTempFile(tempFile)
            }
        }
    }

    private fun startUninstall(packageName: String) {
        mutableUiState.mode = PluginDialogMode.Uninstall
        mutableUiState.uninstallPluginId = packageName
        mutableUiState.uninstallPluginName = pluginManager.allPluginList
            .firstOrNull { it.packageName == packageName }?.name ?: packageName
        mutableUiState.uninstallStep = DeleteStepState.Confirming
        mutableUiState.uninstallMessage = context.getString(R.string.plugin_delete_confirm_body)
        mutableUiState.uninstallCompletedSuccess = false
        mutableUiState.uninstallCompletedMessage = ""
    }

    fun confirmDelete() {
        val packageName = mutableUiState.uninstallPluginId
        val force = mutableUiState.uninstallStep == DeleteStepState.AwaitingForce
        mutableUiState.uninstallStep = DeleteStepState.Working
        mutableUiState.uninstallMessage = context.getString(R.string.plugin_delete_deleting)

        currentJob = viewModelScope.launch(Dispatchers.IO) {
            val outcome = pluginManager.deletePlugin(packageName, force)
            withContext(Dispatchers.Main) {
                outcome.fold(
                    success = {
                        mutableUiState.uninstallStep = DeleteStepState.Completed
                        mutableUiState.uninstallCompletedSuccess = true
                        mutableUiState.uninstallCompletedMessage = context.getString(
                            if (force) R.string.plugin_delete_force_completed else R.string.plugin_delete_completed
                        )
                    },
                    failure = { error ->
                        Log.e(TAG, "Plugin delete failed", error)
                        if (error is PluginManager.PluginWorkStillRunning) {
                            mutableUiState.uninstallStep = DeleteStepState.AwaitingForce
                            mutableUiState.uninstallMessage = context.getString(R.string.plugin_delete_force_body)
                        } else {
                            mutableUiState.uninstallStep = DeleteStepState.Completed
                            mutableUiState.uninstallCompletedSuccess = false
                            mutableUiState.uninstallCompletedMessage = context.getString(
                                R.string.plugin_delete_failed_with_reason, getErrorMessage(error)
                            )
                        }
                    }
                )
            }
        }
    }

    private fun copyUriToTempFile(uri: Uri): Result<File, Throwable> = runSuspendCatching {
        val directory = pluginManager.pluginsTempDir
        val source = uri.path?.takeIf { uri.scheme == "file" }?.let(::File)?.takeIf {
            it.parentFile?.canonicalFile == directory.canonicalFile && it.name.startsWith("store_")
        }
        var pending: File? = null
        try {
            directory.mkdirs()
            val destination = File.createTempFile("install_", ".apk", directory)
            pending = destination
            val input = context.contentResolver.openInputStream(uri)
                ?: return@runSuspendCatching Err(FileNotFoundException("Missing plugin input stream"))
            input.use { stream ->
                destination.outputStream().use { output -> stream.copyTo(output) }
            }
            if (!destination.setReadOnly()) {
                return@runSuspendCatching Err(IOException("Could not make plugin file read-only"))
            }
            pending = null
            Ok(destination)
        } finally {
            pending?.let(::deletePluginTempFile)
            source?.let(::deletePluginTempFile)
        }
    }.flatten()

    fun onCancelOperation() {
        currentJob?.cancel()
        onCloseDialog()
    }

    fun respondUserDecision(confirm: Boolean) {
        val deferred = userDecisionDeferred
        if (deferred != null) {
            userDecisionDeferred = null
            deferred.complete(confirm)
        } else if (!confirm) {
            onCancelOperation()
        }
    }

    fun onCloseDialog() {
        mutableUiState.closeSignal++
    }
}
