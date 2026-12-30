package com.yomu.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

/**
 * Panneau des filtres propres à une extension Tachiyomi/Mihon (genres, statut, tri, texte…).
 * Utilise une LazyColumn pour rester fluide même sur les sources à 100+ genres.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TachiFilterSheet(
    filters: FilterList,
    filterVersion: Int,
    onApply: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // FilterList.equals() renvoie toujours false : utiliser filterVersion comme clé, jamais filters.
    // Filter.state n'est pas un State Compose : ce compteur force la mise à jour locale à chaque changement.
    var revision by remember(filterVersion) { mutableIntStateOf(0) }
    val expanded = remember(filterVersion) { mutableStateMapOf<Int, Boolean>() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onReset) { Text("Réinitialiser") }
                Spacer(Modifier.weight(1f))
                Button(onClick = onApply) { Text("Filtrer") }
            }
            HorizontalDivider()
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                itemsIndexed(filters.list, key = { i, _ -> i }) { index, filter ->
                    FilterRow(
                        filter = filter,
                        revision = revision,
                        isExpanded = expanded[index] == true,
                        onToggleExpand = { expanded[index] = !(expanded[index] == true) },
                        onChanged = { revision++ },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterRow(
    filter: Filter<*>,
    revision: Int,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onChanged: () -> Unit,
    indented: Boolean = false,
) {
    // Lit revision pour que Compose sache que l'état mutable de filter a pu changer.
    val rev = revision
    val startPad = if (indented) 28.dp else 16.dp

    when (filter) {
        is Filter.Header -> Text(
            filter.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = startPad, end = 16.dp, top = 14.dp, bottom = 4.dp),
        )

        is Filter.Separator -> HorizontalDivider(Modifier.padding(vertical = 8.dp))

        is Filter.CheckBox -> {
            val checked = remember(filter, rev) { filter.state }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        filter.state = !filter.state
                        onChanged()
                    }
                    .padding(start = startPad, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text(filter.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        is Filter.TriState -> {
            val state = remember(filter, rev) { filter.state }
            val toggleState = when (state) {
                Filter.TriState.STATE_INCLUDE -> ToggleableState.On
                Filter.TriState.STATE_EXCLUDE -> ToggleableState.Indeterminate
                else -> ToggleableState.Off
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        filter.state = when (filter.state) {
                            Filter.TriState.STATE_IGNORE -> Filter.TriState.STATE_INCLUDE
                            Filter.TriState.STATE_INCLUDE -> Filter.TriState.STATE_EXCLUDE
                            else -> Filter.TriState.STATE_IGNORE
                        }
                        onChanged()
                    }
                    .padding(start = startPad, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TriStateCheckbox(state = toggleState, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    filter.name,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when (state) {
                    Filter.TriState.STATE_INCLUDE -> Text(
                        "Inclus",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Filter.TriState.STATE_EXCLUDE -> Text(
                        "Exclu",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        is Filter.Select<*> -> {
            var menu by remember { mutableStateOf(false) }
            val idx = remember(filter, rev) { filter.state }
            val current = filter.values.getOrNull(idx)?.toString().orEmpty()
            Box(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { menu = true }
                        .padding(start = startPad, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        filter.name,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        current,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    filter.values.forEachIndexed { i, value ->
                        DropdownMenuItem(
                            text = { Text(value?.toString().orEmpty()) },
                            onClick = {
                                filter.state = i
                                onChanged()
                                menu = false
                            },
                        )
                    }
                }
            }
        }

        is Filter.Text -> {
            val value = remember(filter, rev) { filter.state }
            OutlinedTextField(
                value = value,
                onValueChange = {
                    filter.state = it
                    onChanged()
                },
                label = { Text(filter.name) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = startPad, end = 16.dp, top = 6.dp, bottom = 6.dp),
            )
        }

        is Filter.Sort -> {
            val sel = remember(filter, rev) { filter.state }
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .padding(start = startPad, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        filter.name,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    sel?.let { s ->
                        val label = filter.values.getOrNull(s.index).orEmpty()
                        if (label.isNotEmpty()) {
                            Text(
                                "$label ${if (s.ascending) "↑" else "↓"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                    }
                    Icon(
                        if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                        contentDescription = null,
                    )
                }
                if (isExpanded) {
                    filter.values.forEachIndexed { idx, label ->
                        val selected = sel?.index == idx
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val asc = if (selected) !sel.ascending else false
                                    filter.state = Filter.Sort.Selection(idx, asc)
                                    onChanged()
                                }
                                .padding(start = startPad + 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                label,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(
                                    if (sel.ascending) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        is Filter.Group<*> -> {
            val activeCount = remember(filter, rev) {
                filter.state.count { child ->
                    when (child) {
                        is Filter.CheckBox -> child.state
                        is Filter.TriState -> !child.isIgnored()
                        is Filter.Select<*> -> child.state != 0
                        is Filter.Text -> child.state.isNotBlank()
                        else -> false
                    }
                }
            }
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .padding(start = startPad, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        filter.name,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (activeCount > 0) {
                        Text(
                            "$activeCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                    Icon(
                        if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                        contentDescription = null,
                    )
                }
                if (isExpanded) {
                    filter.state.forEach { child ->
                        if (child is Filter<*>) {
                            FilterRow(
                                filter = child,
                                revision = rev,
                                isExpanded = true,
                                onToggleExpand = {},
                                onChanged = onChanged,
                                indented = true,
                            )
                        }
                    }
                }
            }
        }
    }
}
