package indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.sourcechange

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import indi.dmzz_yyhyy.lightnovelreader.theme.DefaultDarkColorScheme
import indi.dmzz_yyhyy.lightnovelreader.theme.DefaultLightColorScheme
import io.nightfish.lightnovelreader.api.identifier.Identifier.DataSource
import io.nightfish.lightnovelreader.api.ui.theme.AppTypography
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem

private val wenku = DataSource("lightnovelreader", "Wenku8")
private val archive = DataSource("namespace", "b")
private val mirror = DataSource("namespace", "c")
private val garden = DataSource("asdf", "d")
private val classics = DataSource("qwer", "e")
private val library = DataSource("abcd", "f")

private val previewSources = listOf(
    SourceOption(WebDataSourceItem(wenku, "Test1", "LightNovelReader")),
    SourceOption(
        WebDataSourceItem(archive, "Test2", "Provider2"),
        conflictingSources = setOf(mirror)
    ),
    SourceOption(WebDataSourceItem(mirror, "Test3", "Provider3")),
    SourceOption(WebDataSourceItem(garden, "Test4", "Provider4")),
    SourceOption(WebDataSourceItem(classics, "Test5", "Provider5")),
    SourceOption(
        WebDataSourceItem(library, "Test6", "Provider6"),
        conflictingPluginNamespaces = setOf(garden.namespace)
    )
)

@Composable
private fun SourceSelectionPreview(initialSelection: Set<DataSource>) {
    var applied by remember { mutableStateOf(setOf(wenku)) }
    var draft by remember { mutableStateOf(initialSelection) }

    MaterialExpressiveTheme(
        colorScheme = if (isSystemInDarkTheme()) DefaultDarkColorScheme else DefaultLightColorScheme,
        typography = AppTypography
    ) {
        DataSourcesScreen(
            sources = previewSources,
            appliedIds = applied,
            selectedIds = draft,
            onSelectionChange = { draft = it },
            onApplyClick = { applied = it },
            onClickBack = { draft = applied }
        )
    }
}

@Preview(name = "Conflicting sources", showBackground = true)
@Composable
private fun DataSourcesPreview() {
    SourceSelectionPreview(setOf(wenku, archive, mirror))
}
