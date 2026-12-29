package indi.dmzz_yyhyy.lightnovelreader.data.plugin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.runCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import dalvik.system.PathClassLoader
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.injector.PluginInjector
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.InstallState
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.install.PluginInstallRequest
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.store.PluginUpdateError
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.work.PluginWorkRuntime
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import indi.dmzz_yyhyy.lightnovelreader.data.web.WebBookDataSourceManager
import indi.dmzz_yyhyy.lightnovelreader.defaultplugin.wenku8.Wenku8Api
import indi.dmzz_yyhyy.lightnovelreader.ui.navigation.NavEntryScope
import indi.dmzz_yyhyy.lightnovelreader.utils.classLoader
import indi.dmzz_yyhyy.lightnovelreader.utils.getApkSignatures
import indi.dmzz_yyhyy.lightnovelreader.utils.isSignatureMatch
import io.nightfish.lightnovelreader.api.ApiCompat
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.LightNovelReaderPlugin
import io.nightfish.lightnovelreader.api.plugin.Plugin
import io.nightfish.lightnovelreader.api.plugin.PluginConstants
import io.nightfish.lightnovelreader.api.plugin.PluginContext
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

@Singleton
class PluginManager @Inject constructor(
    @field:ApplicationContext private val appContext: Context,
    private val webBookDataSourceManager: WebBookDataSourceManager,
    private val pluginInjector: PluginInjector,
    private val pluginWork: PluginWorkRuntime,
    userDataRepository: UserDataRepository
) {
    companion object {
        const val TAG = "PluginManager"
        private const val WORK_UNLOAD_TIMEOUT_MS = 5_000L
    }

    class PluginWorkStillRunning : IllegalStateException("Plugin tasks are still cleaning up")

    val allPluginList: List<PluginMetadata>
        field = mutableStateListOf<PluginMetadata>()

    internal fun installedPluginSnapshot(): List<PluginMetadata> = allPluginList.toList()

    private data class LoadedPlugin(
        val id: Identifier.Plugin,
        val instance: LightNovelReaderPlugin,
        val scope: HostPluginScope
    )

    private val pluginLifecycle = Mutex()
    private val deferredCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installingPlugins = ConcurrentHashMap.newKeySet<String>()
    private val loadedPlugins = linkedMapOf<String, LoadedPlugin>()
    val errorPluginMap: Map<String, String>
        field = mutableMapOf<String, String>()

    private val enabledPluginsUserData =
        userDataRepository.userData(UserDataPath.Plugin.EnabledPlugins)

    val pluginsDir: File = appContext.dataDir.resolve("plugins")
    val pluginsTempDir: File = appContext.cacheDir.resolve("plugins_tmp")
    var appPluginInfos: List<PluginAppInfo> = emptyList()
        private set

    private val onInitializedCallbacks = mutableListOf<() -> Unit>()
    fun addOnInitializedCallback(callback: () -> Unit) {
        onInitializedCallbacks += callback
    }

    fun getPluginDir(name: String): File = pluginsDir.resolve(name)
    fun getPluginDataDir(pluginDir: File) = pluginDir.resolve("data")
    fun getPluginFile(pluginDir: File): File = pluginDir.resolve("plugin")
    fun getPluginAssetDir(pluginDir: File): File = pluginDir.resolve("asset")
    fun getPluginLibsDir(pluginDir: File): File = pluginDir.resolve("libs")
    private fun getPluginInstallLock(pluginDir: File) = pluginDir.resolve("lock")
    private fun getPluginRemovalMarker(pluginDir: File) = pluginDir.resolve("removing")
    private fun getPluginLoadError(pluginDir: File) = pluginDir.resolve("error")
    private fun getPluginMetadataFile(pluginDir: File): File = pluginDir.resolve("metadata.json")

    private fun deletePluginWithoutData(pluginDir: File) {
        pluginDir.listFiles {
            it.name != "data"
        }?.forEach {
            it.deleteRecursively()
        }
    }

    private fun releaseRuntime(loaded: LoadedPlugin): Result<Unit, Throwable> {
        var closed: Result<Unit, Throwable>
        val unloaded = try {
            runSuspendCatching { loaded.instance.onUnload() }
        } finally {
            closed = runSuspendCatching { loaded.scope.close() }
                .onErr { Log.e(TAG, "Could not release plugin scope ${loaded.id}", it) }
        }
        return unloaded.andThen { closed }
    }

    private suspend fun unloadPluginRuntime(packageName: String): Result<Unit, Throwable> {
        val stopped = withTimeoutOrNull(WORK_UNLOAD_TIMEOUT_MS.milliseconds) {
            pluginWork.stop(packageName).andThen {
                pluginWork.awaitWorkers(packageName)
                Ok(Unit)
            }
        } ?: return Err(PluginWorkStillRunning())
        return stopped.andThen {
            val loaded = synchronized(loadedPlugins) { loadedPlugins.remove(packageName) }
            if (loaded == null) Ok(Unit) else releaseRuntime(loaded)
        }
    }

    internal fun getPluginsByTags(tags: Set<Identifier.Tag>): List<Identifier.Plugin> =
        synchronized(loadedPlugins) { loadedPlugins.values.toList() }
            .mapNotNull { plugin -> plugin.id.takeIf { plugin.instance.tags.any(tags::contains) } }

    suspend fun unloadDisabledPlugin(packageName: String): Result<Unit, Throwable> = pluginLifecycle.withLock {
        runSuspendCatching { enabledPluginsUserData.getOrDefault(emptyList()) }.andThen { enabled ->
            if (packageName in enabled) Ok(Unit) else unloadPluginRuntime(packageName)
        }
    }

    private suspend fun disablePlugin(packageName: String): Result<Unit, Throwable> = runSuspendCatching {
        val enabledPlugins = enabledPluginsUserData.getOrDefault(emptyList())
        if (packageName in enabledPlugins) {
            enabledPluginsUserData.set(enabledPlugins - packageName)
        }
    }

    suspend fun closeDisabledPluginsForRestart(): Result<Unit, Throwable> = runSuspendCatching {
        val enabled = enabledPluginsUserData.getOrDefault(emptyList()).toSet()
        val owners = pluginWork.deactivateDisabledScopes(enabled)
        val disabled = synchronized(loadedPlugins) {
            loadedPlugins.keys.filterNot(enabled::contains).mapNotNull(loadedPlugins::remove)
        }
        disabled.forEach { it.scope.deactivate() }

        // 重启时只等待调度器取消作业，插件代码由旧进程退出结束。
        val stopped = withTimeoutOrNull(WORK_UNLOAD_TIMEOUT_MS.milliseconds) {
            for (owner in owners) {
                pluginWork.stop(owner).onErr { Log.w(TAG, "Could not cancel work before restarting for $owner", it) }
            }
        }
        if (stopped == null) Log.w(TAG, "Plugin work cancellation timed out before restart")

        for (loaded in disabled) {
            deferredCleanup.launch {
                releaseRuntime(loaded).onErr { Log.w(TAG, "Could not release ${loaded.id} before restart", it) }
            }
        }
    }

    suspend fun initAllAppPlugin(): List<PluginAppInfo> {
        val intent = Intent(PluginConstants.DISCOVERY_ACTION)
        val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.queryBroadcastReceivers(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            appContext.packageManager.queryBroadcastReceivers(intent, PackageManager.MATCH_ALL)
        }

        return receivers.mapNotNull { resolveInfo ->
            val appInfo = resolveInfo.activityInfo?.applicationInfo ?: return@mapNotNull null.also {
                Log.e(TAG, "failed to get app info")
            }
            if (appInfo.packageName == appContext.packageName) return@mapNotNull null

            val packageName = appInfo.packageName
            val apkPath = appInfo.sourceDir ?: return@mapNotNull null.also {
                Log.e(TAG, "failed to get apk file path")
            }

            val appLabel = runCatching { appInfo.loadLabel(appContext.packageManager).toString() }
                .getOrElse { packageName }

            val versionName = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.packageManager.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(0L)
                    ).versionName
                } else {
                    @Suppress("DEPRECATION")
                    appContext.packageManager.getPackageInfo(packageName, 0).versionName
                }
            }.get() ?: ""

            runCatching {
                val apkFile = File(apkPath)
                var error: InstallState.Error? = null
                installPlugin(apkFile).collect {
                    when (it) {
                        is InstallState.Error -> error = it
                        is InstallState.Completed -> Log.i(
                            TAG,
                            "App plugin successfully installed (package=$packageName)"
                        )

                        else -> {}
                    }
                }
                if (error != null) {
                    Log.e(TAG, "Failed to install app plugin")
                    error.result.printStackTrace()
                    return@mapNotNull null
                }
            }
            return@mapNotNull PluginAppInfo(
                packageName = packageName,
                name = appLabel,
                versionName = versionName
            )
        }
    }

    suspend fun initAllPlugin() {
        pluginsTempDir.deleteRecursively()
        webBookDataSourceManager.loadWebDataSourceFromClass(
            Wenku8Api::class.java,
            pluginInjector
        )
        appPluginInfos = initAllAppPlugin()
        val enabledPlugins = enabledPluginsUserData.getOrDefault(emptyList())
        val pluginDirs = pluginsDir.listFiles()
        if (pluginDirs != null) {
            for (dir in pluginDirs) {
                if (getPluginRemovalMarker(dir).exists()) {
                    pluginWork.stop(dir.name).andThen { removePluginFiles(dir.name) }
                        .onErr { Log.e(TAG, "Could not finish removing plugin ${dir.name}", it) }
                    continue
                }
                if (getPluginInstallLock(dir).exists()) continue
                val metadataFile = getPluginMetadataFile(dir)
                if (!metadataFile.exists()) {
                    Log.w(TAG, "metadata.json not found in ${dir.name}, skipping")
                    continue
                }
                allPluginList.removeAll {
                    it.packageName == dir.name
                }
                val metadata = try {
                    metadataFile.inputStream().use {
                        Json.decodeFromString<PluginMetadata>(it.readBytes().decodeToString())
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to parse metadata for ${dir.name}", e)
                    continue
                }.let { metadata ->
                    if (metadata.packageName in appPluginInfos.map { it.packageName }) {
                        metadata.copy(
                            source = PluginSource.InstalledApp
                        )
                    } else metadata
                }
                metadata.also(allPluginList::add)
                if (enabledPlugins.contains(dir.name) && ApiCompat.isSupported(metadata.apiVersion)) {
                    loadPlugin(dir.name).onErr {
                        Log.e(TAG, "failed to load plugin ${dir.name}")
                        it.printStackTrace()
                    }
                }
            }
        }
        onInitializedCallbacks.forEach { it() }
    }

    private fun extractAssetFromApk(apk: File, targetDir: File) = runCatching {
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.startsWith("assets/")) {
                    zip.getInputStream(entry).buffered().use { input ->
                        val out = targetDir.resolve(entry.name.removePrefix("assets/"))
                        out.parentFile?.mkdirs()
                        out.outputStream().buffered().use { input.copyTo(it) }
                    }
                }
            }
        }
    }

    private fun extractLibFromApk(apk: File, targetDir: File) = runCatching {
        val tempDir = targetDir.resolve("temp").also { it.mkdir() }
        val packageInfo = appContext.packageManager.getPackageArchiveInfo(apk.path, 0)
        packageInfo?.applicationInfo?.let {
            ZipFile(apk.path).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (
                        entry.name.startsWith("lib/") &&
                        !entry.isDirectory &&
                        !entry.name.endsWith("libandroidx.graphics.path.so")
                    ) {
                        val out = tempDir.resolve(entry.name.removePrefix("lib/"))
                        out.parentFile?.mkdirs()
                        zip.getInputStream(entry).buffered().use { input ->
                            out.outputStream().buffered().use { input.copyTo(it) }
                        }
                    }
                }
            }
        }
        val abiList = Build.SUPPORTED_ABIS
        for (abi in abiList.reversed()) {
            val abiDir = tempDir.resolve(abi)
            if (!abiDir.exists()) continue
            abiDir.listFiles()?.forEach { file ->
                val outputFile = targetDir.resolve(file.name)
                outputFile.parentFile?.mkdirs()
                if (!outputFile.exists()) outputFile.createNewFile()
                outputFile.outputStream().buffered().use {
                    file.inputStream().buffered().copyTo(it)
                }
            }
        }
        tempDir.deleteRecursively()
        return@runCatching
    }

    fun installPlugin(plugin: File): Flow<InstallState> =
        installPlugin(PluginInstallRequest.Install(plugin))

    internal fun installPlugin(request: PluginInstallRequest): Flow<InstallState> = flow {
        emit(InstallState.Start.ParsePackageInfo)
        val packageName = runSuspendCatching {
            appContext.packageManager.getPackageArchiveInfo(
                request.file.path,
                PackageManager.GET_PERMISSIONS
            )
        }.getOrElse {
            emit(InstallState.Error(it))
            return@flow
        }?.packageName
        if (packageName == null) {
            emit(InstallState.Error(Error("Failed to get package info from APK file: ${request.file.name}")))
            return@flow
        }
        if (request is PluginInstallRequest.Update && packageName != request.installed.packageName) {
            emit(InstallState.Error(PluginUpdateError.Mismatch()))
            return@flow
        }
        // 和卸载使用同一把锁登记安装，防止卸载已经通过检查后开始替换文件。
        if (!pluginLifecycle.withLock { installingPlugins.add(packageName) }) {
            emit(InstallState.Error(IllegalStateException("Plugin installation is already in progress")))
            return@flow
        }
        try {
            installPluginFile(packageName, request).collect { emit(it) }
        } finally {
            installingPlugins.remove(packageName)
        }
    }.flowOn(Dispatchers.IO)

    private fun installPluginFile(
        packageName: String,
        request: PluginInstallRequest
    ): Flow<InstallState> = flow {
        emit(InstallState.Start.Clean)
        val plugin = request.file
        val pluginDir = getPluginDir(packageName)
        val lock = getPluginInstallLock(pluginDir)
        val currentPluginApk = getPluginFile(pluginDir)
        val removing = getPluginRemovalMarker(pluginDir).exists()
        if (request is PluginInstallRequest.Update) {
            if (removing || lock.exists() || !currentPluginApk.isFile ||
                request.installed.source == PluginSource.InstalledApp ||
                installedPluginSnapshot().none { it === request.installed }
            ) {
                emit(InstallState.Error(PluginUpdateError.Stale()))
                return@flow
            }
        } else if (removing) {
            emit(InstallState.Error(IllegalStateException("Plugin removal is still in progress")))
            return@flow
        }

        emit(InstallState.Start.ParsePluginMetadata)
        val newPluginMetadata = getPluginMetadata(plugin, packageName).getOrElse {
            emit(InstallState.Error(it))
            return@flow
        }

        emit(InstallState.Start.CheckPluginInstallLegality)
        if (request is PluginInstallRequest.Update || (currentPluginApk.exists() && !lock.exists())) {
            runSuspendCatching {
                getPluginMetadataFile(pluginDir).inputStream().use {
                    Json.decodeFromString<PluginMetadata>(it.readBytes().decodeToString())
                }
            }.andThen { current ->
                if (request is PluginInstallRequest.Update) {
                    if (current != request.installed) return@andThen Err(PluginUpdateError.Stale())
                    if (newPluginMetadata.version != request.expectedVersion ||
                        newPluginMetadata.version <= current.version
                    ) return@andThen Err(PluginUpdateError.Mismatch())
                }
                if (appPluginInfos.any { it.packageName == packageName }) {
                    return@andThen Err(PluginInstallError.AppPluginExist())
                }
                if (!ApiCompat.isSupported(newPluginMetadata.apiVersion)) {
                    return@andThen Err(PluginInstallError.PluginNotSupport(newPluginMetadata.apiVersion))
                }
                if (current.version > newPluginMetadata.version) {
                    return@andThen Err(PluginInstallError.CurrentPluginVersionTooHighError())
                }
                if (!isSignatureMatch(
                        getApkSignatures(currentPluginApk),
                        getApkSignatures(plugin)
                    )
                ) {
                    return@andThen Err(PluginInstallError.PluginSignatureNotMatchError())
                }
                Ok(Unit)
            }.onErr {
                emit(InstallState.Error(it))
                return@flow
            }
        }

        emit(InstallState.Start.WritePluginMetadataToFile)
        val prepared = pluginLifecycle.withLock {
            val disable = if (synchronized(loadedPlugins) { packageName in loadedPlugins }) {
                disablePlugin(packageName)
            } else Ok(Unit)
            disable.andThen { unloadPluginRuntime(packageName) }.andThen {
                runSuspendCatching {
                    deletePluginWithoutData(pluginDir)
                    pluginDir.mkdirs()
                    lock.createNewFile()
                }
            }
        }
        prepared.onErr {
            emit(InstallState.Error(it))
            return@flow
        }
        runCatching {
            getPluginMetadataFile(pluginDir)
                .outputStream()
                .use {
                    it.write(Json.encodeToString<PluginMetadata>(newPluginMetadata).toByteArray())
                }
        }.onErr {
            emit(InstallState.Error(it))
            return@flow
        }

        emit(InstallState.Start.CopyPlugin)
        extractLibFromApk(plugin, getPluginLibsDir(pluginDir))
            .onErr {
                emit(InstallState.Error(it))
                return@flow
            }
        extractAssetFromApk(plugin, getPluginAssetDir(pluginDir)).onErr {
            emit(InstallState.Error(it))
            return@flow
        }
        runCatching {
            val target = getPluginFile(pluginDir)
            plugin.inputStream().buffered().use { inputStream ->
                target.outputStream().buffered().use { outputStream ->
                    inputStream.copyTo(outputStream)
                }
            }
        }.onErr {
            emit(InstallState.Error(it))
            return@flow
        }
        lock.delete()
        allPluginList.removeAll { it.packageName == packageName }
        allPluginList.add(newPluginMetadata)
        emit(InstallState.Completed(packageName))
    }

    fun markPluginError(packageName: String, message: String) {
        val pluginDir = getPluginDir(packageName)
            .also { it.mkdirs() }
        val error = getPluginLoadError(pluginDir)
        error.outputStream().buffered().use {
            it.write(message.toByteArray())
        }
        errorPluginMap[packageName] = message
    }

    @Suppress("unused")
    fun getPluginError(packageName: String) {
        getPluginLoadError(getPluginDir(packageName))
    }

    suspend fun loadPlugin(
        pluginPackage: String
    ): Result<PluginMetadata, Throwable> = pluginLifecycle.withLock {
        loadPluginRuntime(pluginPackage)
    }

    private suspend fun loadPluginRuntime(
        pluginPackage: String
    ): Result<PluginMetadata, Throwable> {
        val pluginDir = getPluginDir(pluginPackage)
        if (pluginPackage in installingPlugins || getPluginInstallLock(pluginDir).exists() ||
            getPluginRemovalMarker(pluginDir).exists()
        ) return Err(IllegalStateException("Plugin files are being changed: $pluginPackage"))
        val packageInfo = appContext.packageManager.getPackageArchiveInfo(
            getPluginFile(pluginDir).absolutePath,
            PackageManager.GET_PERMISSIONS
        ) ?: run {
            val error = Error("Failed to get package info for plugin: $pluginPackage")
            Log.e(TAG, "loadPlugin($pluginPackage): ${error.message}", error)
            return Err(error)
        }
        val plugin = getPluginFile(pluginDir)
        return runCatching {
            plugin.setReadOnly()
        }.andThen {
            getPluginMetadataAndPluginClass(packageInfo.packageName)
        }.andThen { (metadata, pluginClass) ->
            runSuspendCatching {
                if (metadata.namespace == Identifier.HOST_NAMESPACE) {
                    return@runSuspendCatching Err(IllegalArgumentException("The host namespace is reserved"))
                }
                if (!metadata.namespace.matches(Regex("[A-Za-z0-9_.-]+"))) {
                    return@runSuspendCatching Err(IllegalArgumentException("Invalid plugin namespace"))
                }
                if (allPluginList.any { it.packageName != pluginPackage && it.namespace == metadata.namespace }) {
                    return@runSuspendCatching Err(IllegalArgumentException("Plugin namespace is already in use"))
                }
                this@PluginManager.errorPluginMap.remove(pluginPackage)
                if (synchronized(loadedPlugins) { pluginPackage in loadedPlugins }) {
                    return@runSuspendCatching Ok(metadata)
                }
                val classLoader = pluginClass.classLoader as? PathClassLoader ?: return@runSuspendCatching Err(
                    IllegalStateException("Failed to get PathClassLoader from plugin class: ${pluginClass.name}")
                )
                val scope = HostPluginScope()
                var instance: LightNovelReaderPlugin? = null
                var activated = false
                try {
                    pluginWork.prepare(pluginPackage, scope).getOrElse { return@runSuspendCatching Err(it) }
                    val pluginContext = PluginContext(
                        namespace = metadata.namespace,
                        packageName = packageInfo.packageName,
                        dataDir = getPluginDataDir(pluginDir),
                        pluginFile = plugin,
                        assetDir = getPluginAssetDir(pluginDir)
                    )
                    val created = pluginInjector.providePlugin(pluginClass, pluginContext, scope)
                        ?: return@runSuspendCatching Err(
                            IllegalStateException("Failed to create instance of plugin class: ${pluginClass.name}")
                        )
                    instance = created
                    created.onLoad()
                    val webDataSourceClassNames = appContext.packageManager
                        .getPackageArchiveInfo(plugin.absolutePath, PackageManager.GET_META_DATA)
                        ?.applicationInfo?.metaData?.getString("lnr_web_data_source")
                        ?.split(";")
                        ?.filter { it.isNotEmpty() }
                        ?: emptyList()
                    runSuspendCatching {
                        webBookDataSourceManager.loadWebDataSourcesFromClassLoader(
                            classLoader,
                            pluginInjector,
                            pluginContext,
                            scope,
                            webDataSourceClassNames
                        )
                    }.getOrElse { error ->
                        disablePlugin(pluginPackage).onErr { cleanup -> if (cleanup !== error) error.addSuppressed(cleanup) }
                        return@runSuspendCatching Err(error)
                    }
                    synchronized(loadedPlugins) {
                        loadedPlugins[pluginPackage] =
                            LoadedPlugin(pluginContext.id, created, scope)
                    }
                    pluginWork.activate(pluginPackage)
                    activated = true
                    Ok(metadata)
                } finally {
                    if (!activated) {
                        runCatching { instance?.onUnload() }
                            .onErr { Log.e(TAG, "Could not unload plugin $pluginPackage after loading failed", it) }
                        runCatching { scope.close() }
                            .onErr { Log.e(TAG, "Could not release plugin scope $pluginPackage", it) }
                    }
                }
            }.flatten()
        }.onErr { error ->
            Log.e(
                TAG,
                "loadPlugin($pluginPackage) failed: ${error.message ?: error.toString()}",
                error
            )
            markPluginError(pluginPackage, error.toString())
        }
    }

    suspend fun deletePlugin(packageName: String, force: Boolean = false): Result<Unit, Throwable> =
        pluginLifecycle.withLock {
            val dir = getPluginDir(packageName)
            if (packageName in installingPlugins) {
                return@withLock Err(IllegalStateException("Plugin installation is in progress"))
            }
            if (getPluginRemovalMarker(dir).exists()) return@withLock Ok(Unit)
            if (force) return@withLock forceDeletePlugin(packageName, dir)
            disablePlugin(packageName).andThen { unloadPluginRuntime(packageName) }
                .andThen { removePluginFiles(packageName) }
        }

    private suspend fun forceDeletePlugin(packageName: String, dir: File): Result<Unit, Throwable> =
        disablePlugin(packageName).andThen {
            runSuspendCatching {
                val marker = getPluginRemovalMarker(dir)
                marker.createNewFile() || marker.isFile
            }.andThen { recorded ->
                if (!recorded) return@andThen Err(IOException("Could not record deferred plugin removal"))
                pluginWork.closeAdmission(packageName)
                val loaded = synchronized(loadedPlugins) { loadedPlugins.remove(packageName) }
                loaded?.scope?.deactivate()
                allPluginList.removeAll { it.packageName == packageName }
                deferredCleanup.launch {
                    val stopped = pluginWork.stop(packageName)
                    pluginWork.awaitWorkers(packageName)
                    loaded?.scope?.awaitTermination()
                    val released = loaded?.let(::releaseRuntime) ?: Ok(Unit)
                    stopped.andThen { released }
                        .andThen { pluginLifecycle.withLock { removePluginFiles(packageName) } }
                        .onErr { Log.e(TAG, "Deferred plugin removal failed for $packageName", it) }
                }
                Ok(Unit)
            }
        }

    private fun removePluginFiles(packageName: String): Result<Unit, Throwable> = runSuspendCatching {
        val dir = getPluginDir(packageName)
        val marker = getPluginRemovalMarker(dir)
        if (!marker.exists()) {
            dir.deleteRecursively()
        } else {
            val contents = dir.listFiles() ?: return@runSuspendCatching false
            contents.filterNot { it == marker }.all { it.deleteRecursively() } && marker.delete() && dir.delete()
        }
    }.andThen { removed ->
        if (!removed) return@andThen Err(IOException("Could not remove plugin files: $packageName"))
        allPluginList.removeAll { it.packageName == packageName }
        Ok(Unit)
    }

    private fun getPluginMetadata(
        file: File,
        packageName: String
    ): Result<PluginMetadata, Throwable> =
        runCatching {
            if (file.canWrite() && !file.setReadOnly()) error("Failed to set read-only plugin file")
            val pluginClassName = appContext.packageManager
                .getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA)
                ?.applicationInfo?.metaData?.getString("lnr_plugin")
                ?: error("lnr_plugin not found in manifest meta-data of ${file.name}")
            val cl = classLoader(file.absolutePath, null, this.javaClass.classLoader)
            cl.loadClass(pluginClassName)
        }.andThen {
            runCatching {
                val plugin = it.getAnnotation(Plugin::class.java)
                    ?: return@andThen Err(Error("Failed to get plugin annotation from the plugin class"))
                PluginMetadata.parse(
                    plugin,
                    packageName,
                    getApkSignatures(file)?.isNotEmpty() == true
                )
            }
        }

    private fun getPluginMetadataAndPluginClass(packageName: String): Result<Pair<PluginMetadata, Class<*>>, Throwable> =
        runCatching {
            val pluginDir = getPluginDir(packageName)
            val pluginFile = getPluginFile(pluginDir)
            val pluginClassName = appContext.packageManager
                .getPackageArchiveInfo(pluginFile.absolutePath, PackageManager.GET_META_DATA)
                ?.applicationInfo?.metaData?.getString("lnr_plugin")
                ?: error("lnr_plugin not found in manifest meta-data of $packageName")
            val cl = classLoader(
                pluginFile.absolutePath,
                getPluginLibsDir(pluginDir).absolutePath,
                this.javaClass.classLoader
            )
            Pair(cl, pluginClassName)
        }.andThen { (cl, pluginClassName) ->
            runCatching {
                val clazz = cl.loadClass(pluginClassName)
                val plugin = clazz.getAnnotation(Plugin::class.java)
                    ?: return@andThen Err(Error("Failed to get plugin annotation from the plugin class"))
                Pair(
                    PluginMetadata.parse(
                        plugin,
                        packageName,
                        getApkSignatures(getPluginFile(getPluginDir(packageName)))?.isNotEmpty() == true
                    ),
                    clazz
                )
            }
        }

    @Composable
    fun PluginContent(packageName: String, paddingValues: PaddingValues) {
        val plugin = synchronized(loadedPlugins) { loadedPlugins[packageName]?.instance }
        plugin?.PageContent(paddingValues)
    }

    fun NavEntryScope.onBuildNavHost() {
        val plugins = synchronized(loadedPlugins) { loadedPlugins.values.map { it.instance } }
        plugins.forEach {
            with(it) {
                onBuildNavHost()
            }
        }
    }
}
