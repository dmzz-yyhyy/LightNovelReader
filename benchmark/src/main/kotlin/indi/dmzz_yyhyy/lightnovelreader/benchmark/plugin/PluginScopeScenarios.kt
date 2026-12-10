package indi.dmzz_yyhyy.lightnovelreader.benchmark.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import indi.dmzz_yyhyy.lightnovelreader.benchmark.framework.BenchmarkTestCase
import org.junit.Test
import org.junit.runner.RunWith

/** 插件作用域的归属清理、父子级联与资源生命周期测试 */
@RunWith(AndroidJUnit4::class)
class PluginScopeScenarios : BenchmarkTestCase() {
    @Test
    fun registrationsFollowTheirScopeWithoutDeletingOtherOwners() {
        fixtureAction("VERIFY_PLUGIN_SCOPE_OWNERSHIP", "scope=OWNERSHIP_VERIFIED")
    }

    @Test
    fun childScopesAndResourcesCloseDespiteCleanupFailures() {
        fixtureAction("VERIFY_PLUGIN_SCOPE_RESOURCES", "scope=RESOURCES_VERIFIED")
    }

    @Test
    fun pluginWorkRetainsFailureAndDefersForcedRemovalUntilCleanup() {
        fixtureAction("VERIFY_PLUGIN_WORK", "work=VERIFIED")
    }

    @Test
    fun pluginTransferRunsOnThePlatformBackend() {
        launchApp()
        fixtureAction("VERIFY_PLUGIN_TRANSFER", "transfer=VERIFIED")
    }
}
