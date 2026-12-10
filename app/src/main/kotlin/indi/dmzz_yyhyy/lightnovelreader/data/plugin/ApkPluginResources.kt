package indi.dmzz_yyhyy.lightnovelreader.data.plugin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.runCatching
import io.nightfish.lightnovelreader.api.plugin.PluginResources
import java.io.File

internal class ApkPluginResources(
    private val appContext: Context,
    private val apk: File,
    private val scope: HostPluginScope
) : PluginResources() {
    private var archiveInfo: ApplicationInfo? = null
    private var cachedResources: Pair<Configuration, Resources>? = null

    override fun resolveResources(configuration: Configuration?): Result<Resources, Throwable> =
        runCatching {
            scope.register(this, ::clear) {
                loadResources(configuration ?: appContext.resources.configuration)
            }
        }.flatten()

    private fun loadResources(configuration: Configuration): Result<Resources, Throwable> {
        cachedResources?.let { (cachedConfiguration, resources) ->
            if (cachedConfiguration == configuration) return Ok(resources)
        }

        val packageManager = appContext.packageManager
        val info = archiveInfo ?: readArchiveInfo(packageManager).getOrElse { return Err(it) }
            .also { archiveInfo = it }
        val snapshot = Configuration(configuration)
        return runCatching {
            val resources = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                packageManager.getResourcesForApplication(info, snapshot)
            } else {
                packageManager.getResourcesForApplication(info)
            }
            cachedResources = snapshot to resources
            resources
        }
    }

    private fun readArchiveInfo(packageManager: PackageManager): Result<ApplicationInfo, Throwable> =
        runCatching {
            val apkPath = apk.absolutePath
            val info = packageManager.getPackageArchiveInfo(apkPath, 0)?.applicationInfo
                ?: return Err(PackageManager.NameNotFoundException(apkPath))
            info.sourceDir = apkPath
            info.publicSourceDir = apkPath
            info
        }

    private fun clear() {
        archiveInfo = null
        cachedResources = null
    }
}
