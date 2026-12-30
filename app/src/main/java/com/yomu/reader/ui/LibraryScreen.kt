package com.yomu.reader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yomu.reader.data.Library
import com.yomu.reader.data.LibraryEntry
import com.yomu.reader.data.LibrarySort
import com.yomu.reader.data.Prefs
import com.yomu.reader.model.Manga
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpen: (Manga) -> Unit,
    onRead: (key: String, chapterId: String) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val entries by Library.entries.collectAsState()
    val progress by Library.progress.collectAsState()
    val refreshing by Library.refreshing.collectAsState()
    val chaptersLoaded by Library.chaptersLoaded.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(Prefs.librarySort) }
    var onlyUnread by remember { mutableStateOf(Prefs.filterUnread) }

    val shown = remember(entries, progress, sort, onlyUnread, query) {
        val trimmed = query.trim()
        entries
            .asSequence()
            .filter { trimmed.isEmpty() || it.manga.title.contains(trimmed, ignoreCase = true) }
            .filter { !onlyUnread || it.unread > 0 }
            .sortedWith(
                when (sort) {
                    LibrarySort.TITLE -> compareBy<LibraryEntry> { it.manga.title.lowercase() }
                    LibrarySort.UNREAD -> compareByDescending<LibraryEntry> { it.unread }.thenBy { it.manga.title.lowercase() }
                    LibrarySort.LAST_READ -> compareByDescending<LibraryEntry> { progress[it.manga.key]?.lastReadAt ?: 0L }
                    LibrarySort.ADDED -> compareByDescending<LibraryEntry> { it.addedAt }
                }
            )
            .toList()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Rechercher dans la bibliothèque") },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                        )
                    } else {
                        Text(if (entries.isEmpty()) "Bibliothèque" else "Bibliothèque (${entries.size})")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        if (searching) query = ""
                        searching = !searching
                    }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = "Rechercher")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            BadgedBox(badge = { if (onlyUnread) Badge() }) {
                                Icon(
                                    YomuIcons.FilterList,
                                    contentDescription = if (onlyUnread) "Trier et filtrer (filtre actif)" else "Trier et filtrer",
                                )
                            }
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            Text(
                                "Trier par",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                            LibrarySort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    onClick = {
                                        sort = s
                                        Prefs.librarySort = s
                                    },
                                    trailingIcon = { if (s == sort) Icon(Icons.Default.Check, contentDescription = null) },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Non lus seulement") },
                                onClick = {
                                    onlyUnread = !onlyUnread
                                    Prefs.filterUnread = onlyUnread
                                },
                                leadingIcon = { Checkbox(checked = onlyUnread, onCheckedChange = null) },
                            )
                        }
                    }
                    if (refreshing) {
                        Box(Modifier.padding(12.dp)) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        IconButton(onClick = {
                            scope.launch {
                                val r = Library.refreshFromScreen()
                                val cfUrl = verificationUrl(r.firstError)
                                val notes = buildList {
                                    if (r.failed > 0) add("${r.failed} échec(s)")
                                    if (r.missing > 0) add("${r.missing} source(s) absente(s)")
                                    if (cfUrl != null && r.added > 0) add("vérification demandée")
                                }
                                val suffix = if (notes.isEmpty()) "" else " (${notes.joinToString(", ")})"
                                val msg = when {
                                    r.added == 1 -> "1 nouveau chapitre$suffix"
                                    r.added > 1 -> "${r.added} nouveaux chapitres$suffix"
                                    cfUrl != null -> "Vérification Cloudflare demandée$suffix"
                                    r.failed > 0 -> "Échec de la vérification$suffix"
                                    else -> "Pas de nouveaux chapitres$suffix"
                                }
                                val res = snackbar.showSnackbar(
                                    message = msg,
                                    actionLabel = if (cfUrl != null) "Ouvrir" else null,
                                    duration = if (cfUrl != null) SnackbarDuration.Long else SnackbarDuration.Short,
                                )
                                if (res == SnackbarResult.ActionPerformed && cfUrl != null) onOpenWeb(cfUrl)
                            }
                        }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Chercher les nouveaux chapitres")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when {
                entries.isEmpty() ->
                    CenterMessage("Ta bibliothèque est vide.\nVa dans Explorer et ajoute des séries avec ♥.")
                shown.isEmpty() -> CenterMessage("Aucune série ne correspond à ta recherche ou à ton filtre.", "Tout afficher") {
                    query = ""
                    searching = false
                    onlyUnread = false
                    Prefs.filterUnread = false
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(110.dp),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    items(shown, key = { it.manga.key }, contentType = { "manga" }) { entry ->
                        val key = entry.manga.key
                        val p = progress[key]
                        val resume = remember(key, entry.unread, p, chaptersLoaded) {
                            if (entry.unread > 0) Library.resumeChapter(key) else null
                        }
                        MangaCard(
                            manga = entry.manga,
                            badge = if (entry.unread > 0) entry.unread.toString() else null,
                            onContinue = resume?.let { ch -> { onRead(key, ch.id) } },
                            onClick = { onOpen(entry.manga) },
                        )
                    }
                }
            }
        }
    }
}
