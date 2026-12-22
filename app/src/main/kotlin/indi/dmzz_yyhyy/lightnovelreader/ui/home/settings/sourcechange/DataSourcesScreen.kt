package indi.dmzz_yyhyy.lightnovelreader.ui.home.settings.sourcechange

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import indi.dmzz_yyhyy.lightnovelreader.R
import indi.dmzz_yyhyy.lightnovelreader.ui.components.SectionHeader
import io.nightfish.lightnovelreader.api.identifier.Identifier.DataSource
import io.nightfish.lightnovelreader.api.web.WebDataSourceItem

/** A source and its conflict declarations from the settings snapshot. */
internal data class SourceOption(
    val item: WebDataSourceItem,
    val conflictingSources: Set<DataSource> = emptySet(),
    val conflictingPluginNamespaces: Set<String> = emptySet()
)

internal class SourceSelection(sources: List<SourceOption>, selectedIds: Set<DataSource>) {
    val selected = sources.filter { it.item.id in selectedIds }
    val conflicts: Map<DataSource, Set<WebDataSourceItem>> = buildMap<DataSource, MutableSet<WebDataSourceItem>> {
        for ((item, conflictingSources, conflictingPluginNamespaces) in selected) {
            if (conflictingSources.isEmpty() && conflictingPluginNamespaces.isEmpty()) continue
            for ((other) in selected) {
                if (other.id == item.id) continue
                if (other.id in conflictingSources || other.id.namespace in conflictingPluginNamespaces) {
                    getOrPut(item.id) { linkedSetOf() }.add(other)
                    getOrPut(other.id) { linkedSetOf() }.add(item)
                }
            }
        }
    }
    val valid = selected.isNotEmpty() && selected.size == selectedIds.size && conflicts.isEmpty()
}

@Composable
internal fun DataSourcesScreen(
    sources: List<SourceOption>,
    appliedIds: Set<DataSource>,
    selectedIds: Set<DataSource>,
    onSelectionChange: (Set<DataSource>) -> Unit,
    onApplyClick: (Set<DataSource>) -> Unit,
    onClickBack: () -> Unit
) {
    val selection = remember(sources, selectedIds) { SourceSelection(sources, selectedIds) }
    val conflicts = selection.conflicts
    val hasChanges = selectedIds != appliedIds

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.settings_data_sources), style = typography.displayLarge)
                },
                navigationIcon = {
                    IconButton(onClick = onClickBack) {
                        Icon(painterResource(R.drawable.arrow_back_24px), null)
                    }
                },
                actions = {
                    if (hasChanges) {
                        IconButton(onClick = { onSelectionChange(appliedIds) }) {
                            Icon(painterResource(R.drawable.refresh_24px), null)
                        }
                    }
                }
            )
        },
        bottomBar = {
            AnimatedVisibility(
                visible = hasChanges,
                enter = slideInVertically(tween(300)) { it },
                exit = slideOutVertically(tween(350)) { it }
            ) {
                SelectionBottomBar(
                    count = selection.selected.size,
                    hasConflicts = conflicts.isNotEmpty(),
                    enabled = hasChanges && selection.valid,
                    onApplyClick = { onApplyClick(selectedIds) }
                )
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            item {
                SectionHeader(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    text = stringResource(
                        if (sources.isEmpty()) R.string.settings_sources_empty else R.string.source_available_title
                    )
                )
            }
            items(sources, key = { it.item.id }) { source ->
                val id = source.item.id
                SourceSwitchRow(
                    item = source.item,
                    checked = id in selectedIds,
                    conflicts = conflicts[id].orEmpty(),
                    onCheckedChange = { checked ->
                        onSelectionChange(if (checked) selectedIds + id else selectedIds - id)
                    }
                )
            }
        }
    }
}

@Composable
private fun SourceSwitchRow(
    item: WebDataSourceItem,
    checked: Boolean,
    conflicts: Set<WebDataSourceItem>,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val density = LocalDensity.current
            val titleStyle = typography.titleMedium
            val subtitleStyle = typography.bodyMedium
            val hasConflicts = conflicts.isNotEmpty()
            Text(
                text = item.name,
                modifier = Modifier.height(with(density) { titleStyle.lineHeight.toDp() }),
                style = titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (hasConflicts) {
                    stringResource(R.string.settings_sources_conflict_with, conflicts.joinToString { it.name })
                } else {
                    stringResource(R.string.data_source_provider, item.provider)
                },
                modifier = Modifier.height(with(density) { subtitleStyle.lineHeight.toDp() }),
                style = subtitleStyle,
                color = if (hasConflicts) colorScheme.error else colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SelectionBottomBar(
    count: Int,
    hasConflicts: Boolean,
    enabled: Boolean,
    onApplyClick: () -> Unit
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.book_manager_selected_count, count),
                    style = typography.titleMedium
                )
                if (hasConflicts || count == 0) {
                    Text(
                        stringResource(
                            if (hasConflicts) R.string.settings_sources_resolve_conflicts
                            else R.string.settings_sources_required
                        ),
                        style = typography.bodyMedium,
                        color = colorScheme.error
                    )
                }
            }
            Button(onClick = onApplyClick, enabled = enabled) {
                Text(stringResource(R.string.apply))
            }
        }
    }
}
