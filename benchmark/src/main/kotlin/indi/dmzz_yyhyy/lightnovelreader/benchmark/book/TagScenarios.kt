package indi.dmzz_yyhyy.lightnovelreader.benchmark.book

import indi.dmzz_yyhyy.lightnovelreader.benchmark.framework.BenchmarkTestCase
import org.junit.Test

class TagScenarios : BenchmarkTestCase() {
    @Test
    fun tagQueriesUseDatabaseMembershipAndSourceLifecycle() {
        launchApp()
        fixtureAction("VERIFY_TAGS", "tags=VERIFIED")
    }

    @Test
    fun bookShowsLocalizedClassificationAndLegacyTags() {
        openBook()
        visibleText("Light novel")
        visibleText("Benchmark")
    }
}
