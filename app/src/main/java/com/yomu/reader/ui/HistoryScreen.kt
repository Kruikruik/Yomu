package com.yomu.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yomu.reader.data.Library
import com.yomu.reader.data.Progress
import com.yomu.reader.data.UpdateItem
import com.yomu.reader.model.Manga
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE)
private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.FRANCE)

private fun localTime(millis: Long): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

private fun dayLabel(millis: Long): String {
    val day = localTime(millis).toLocalDate()
    val today = LocalDate.now()
    return when (day) {
        today -> "Aujourd'hui"
        today.minusDays(1) -> "Hier"
        else -> day.format(dayFormat).replaceFirstChar { it.uppercase() }
    }
}

/** Une série lue, avec sa dernière lecture. */
private data class HistoryRow(val key: String, val manga: Manga, val progress: Progress)

/** Un nouveau chapitre détecté, résolu avec sa série. */
private data class UpdateRow(val item: UpdateItem, val manga: Manga)

/** Onglet « Suivi » : regroupe les mises à jour (à la demande) et l'historique de lecture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    onOpenManga: (String) -> Unit,
    onRead: (key: String, chapterId: String) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val updates by Library.updates.collectAsState()
    val progress by Library.progress.collectAsState()
    val entries by Library.entries.collectAsState()
    val refreshing by Library.refreshing.collectAsState()
    val chaptersLoaded by Library.chaptersLoaded.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmClearUpdates by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }

    val updateRows = remember(updates, entries) {
        updates.mapNotNull { u -> Library.mangaFor(u.mangaKey)?.let { UpdateRow(u, it) } }
    }
    val unreadUpdates = remember(updateRows, progress) {
        updateRows.count { row -> row.item.chapterId !in (progress[row.item.mangaKey]?.read ?: emptySet()) }
    }
    val groupedUpdates = remember(updateRows) { updateRows.groupBy { dayLabel(it.item.foundAt) } }

    val historyRows = remember(progress, entries) {
        progress.entries
            .filter { it.value.lastReadAt > 0 && it.value.lastChapterId != null }
            .sortedByDescending { it.value.lastReadAt }
            .mapNotNull { (key, p) -> Library.mangaFor(key)?.let { HistoryRow(key, it, p) } }
    }
    val groupedHistory = remember(historyRows) { historyRows.groupBy { dayLabel(it.progress.lastReadAt) } }

    fun doRefresh() {
        if (refreshing) return
        scope.launch {
            val (msg, cfUrl) = formatRefreshMessage(Library.refreshFromScreen())
            val res = snackbar.showSnackbar(
                message = msg,
                actionLabel = if (cfUrl != null) "Ouvrir" else null,
                duration = if (cfUrl != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed && cfUrl != null) onOpenWeb(cfUrl)
        }
    }

    if (confirmClearUpdates) {
        AlertDialog(
            onDismissRequest = { confirmClearUpdates = false },
            title = { Text("Effacer les mises à jour ?") },
            text = { Text("Ta bibliothèque et tes chapitres lus sont conservés.") },
            confirmButton = {
                TextButton(onClick = {
                    Library.clearUpdates()
                    confirmClearUpdates = false
                }) { Text("Effacer") }
            },
            dismissButton = { TextButton(onClick = { confirmClearUpdates = false }) { Text("Annuler") } },
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("Effacer l'historique ?") },
            text = { Text("Ta progression (chapitres lus) est conservée.") },
            confirmButton = {
                TextButton(onClick = {
                    Library.clearHistory()
                    confirmClearHistory = false
                }) { Text("Effacer") }
            },
            dismissButton = { TextButton(onClick = { confirmClearHistory = false }) { Text("Annuler") } },
        )
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Suivi") },
                    actions = {
                        if (tab == 0) {
                            if (updateRows.isNotEmpty()) {
                                IconButton(onClick = { confirmClearUpdates = true }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Effacer les mises à jour")
                                }
                            }
                            if (refreshing) {
                                Box(Modifier.padding(12.dp)) {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                IconButton(onClick = ::doRefresh) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Chercher les nouveaux chapitres")
                                }
                            }
                        } else if (historyRows.isNotEmpty()) {
                            IconButton(onClick = { confirmClearHistory = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "Effacer l'historique")
                            }
                        }
                    },
                )
                TabRow(selectedTabIndex = tab) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = { Text(if (unreadUpdates > 0) "Mises à jour ($unreadUpdates)" else "Mises à jour") },
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = { Text("Historique") },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (tab == 0) {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = ::doRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (updateRows.isEmpty()) {
                        LazyColumn(Modifier.fillMaxSize()) {
                            item {
                                Box(Modifier.fillParentMaxSize()) {
                                    CenterMessage(
                                        if (entries.isEmpty()) {
                                            "Ajoute des séries à ta bibliothèque :\nleurs nouveaux chapitres apparaîtront ici."
                                        } else {
                                            "Aucune mise à jour pour l'instant.\nTire vers le bas ou appuie sur ⟳ pour vérifier."
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            groupedUpdates.forEach { (day, items) ->
                                item(key = "u_$day", contentType = "day") {
                                    Text(
                                        day,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                                    )
                                }
                                items(items, key = { "${it.item.mangaKey}::${it.item.chapterId}" }, contentType = { "update" }) { row ->
                                    val u = row.item
                                    val read = u.chapterId in (progress[u.mangaKey]?.read ?: emptySet())
                                    val titleColor = if (read) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else Color.Unspecified
                                    ListItem(
                                        leadingContent = {
                                            AsyncImage(
                                                model = rememberCoverRequest(row.manga),
                                                contentDescription = "Voir la fiche",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .width(48.dp)
                                                    .aspectRatio(2f / 3f)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                                    .clickable { onOpenManga(u.mangaKey) },
                                            )
                                        },
                                        headlineContent = {
                                            Text(row.manga.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = titleColor)
                                        },
                                        supportingContent = {
                                            Text(
                                                "${u.chapterTitle} • ${localTime(u.foundAt).format(timeFormat)}",
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (read) 0.5f else 1f),
                                            )
                                        },
                                        trailingContent = if (!read) {
                                            {
                                                Box(
                                                    Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        modifier = Modifier.clickable { onRead(u.mangaKey, u.chapterId) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                if (historyRows.isEmpty()) {
                    CenterMessage("Rien lu pour l'instant.")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        groupedHistory.forEach { (day, items) ->
                            item(key = "h_$day", contentType = "day") {
                                Text(
                                    day,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                            items(items, key = { it.key }, contentType = { "row" }) { row ->
                                val p = row.progress
                                // Recalculé quand les listes de chapitres finissent de charger au démarrage.
                                val chapters = remember(row, chaptersLoaded) { Library.chaptersFor(row.key) }
                                val target = remember(row, chapters) {
                                    Library.resumeChapter(row.key, chapters)?.id ?: p.lastChapterId.orEmpty()
                                }
                                val detail = remember(row, chapters) {
                                    buildList(3) {
                                        chapters?.firstOrNull { it.id == p.lastChapterId }?.let { add(it.title) }
                                        if (p.lastChapterId !in p.read && p.lastPage > 0) add("page ${p.lastPage + 1}")
                                        add(localTime(p.lastReadAt).format(timeFormat))
                                    }.joinToString(" • ")
                                }
                                ListItem(
                                    leadingContent = {
                                        AsyncImage(
                                            model = rememberCoverRequest(row.manga),
                                            contentDescription = "Voir la fiche",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .width(48.dp)
                                                .aspectRatio(2f / 3f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .clickable { onOpenManga(row.key) },
                                        )
                                    },
                                    headlineContent = {
                                        Text(row.manga.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(
                                            detail,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    },
                                    trailingContent = {
                                        IconButton(onClick = { Library.removeFromHistory(row.key) }) {
                                            Icon(Icons.Default.Close, contentDescription = "Retirer de l'historique")
                                        }
                                    },
                                    modifier = Modifier.clickable { if (target.isNotEmpty()) onRead(row.key, target) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
