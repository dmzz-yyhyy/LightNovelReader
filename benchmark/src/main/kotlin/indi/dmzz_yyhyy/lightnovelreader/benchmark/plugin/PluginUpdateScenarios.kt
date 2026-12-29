package indi.dmzz_yyhyy.lightnovelreader.benchmark.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import indi.dmzz_yyhyy.lightnovelreader.benchmark.framework.BenchmarkTestCase
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginUpdateScenarios : BenchmarkTestCase() {
    @Test
    fun checksOnlyConfiguredSourcesAndValidatesManifest() {
        fixtureAction("VERIFY_PLUGIN_UPDATE", "update=VERIFIED")
    }

    @Test
    fun boundsManifestReadsAndCancelsBlockedChecks() {
        fixtureAction("VERIFY_PLUGIN_UPDATE_LIMITS", "limits=VERIFIED")
    }

    @Test
    fun checksConcurrentlyAndDiscardsStaleResults() {
        fixtureAction("VERIFY_PLUGIN_UPDATE_SESSION", "session=VERIFIED")
    }

    @Test
    fun rejectsWrongPackageAndMissingOriginalAfterConfirmation() {
        fixtureAction("VERIFY_PLUGIN_UPDATE_GUARD", "guard=VERIFIED")
    }

    @Test
    fun verifiesChecksumAndCleansUpIncompleteArchives() {
        fixtureAction("VERIFY_PLUGIN_DOWNLOAD", "download=VERIFIED")
    }

    @Test
    fun cancellationStopsRequestAndRemovesPartialFiles() {
        fixtureAction("VERIFY_PLUGIN_DOWNLOAD_CANCEL", "cancel=VERIFIED")
    }

    @Test
    fun cancellingConfirmationRemovesInstallerCopy() {
        fixtureAction("VERIFY_PLUGIN_INSTALL_CANCEL", "installer=CANCELLED")
    }
}
