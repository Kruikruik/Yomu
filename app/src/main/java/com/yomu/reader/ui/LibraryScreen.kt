package com.yomu.reader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yomu.reader.data.Library
import com.yomu.reader.data.LibraryEntry
import com.yomu.reader.data.LibrarySort
import com.yomu.reader.data.Prefs
import com.yomu.reader.model.Manga
import com.yomu.reader.source.SourceManager
import com.yomu.reader.tachi.TachiExtensions
import kotlinx.coroutines.launch

private enum class LibraryReadFilter(val label: String) {
    ALL("Toutes"),
    STARTED("Commencées"),
    UNSTARTED("Pas commencées"),
}

private enum class LibraryStatusFilter(val label: String) {
    ALL("Tous"),
    ONGOING("En cours"),
    COMPLETED("Terminées"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpen: (Manga) -> Unit,
    onRead: (key: String, chapterId: String) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val entries by Library.entries.collectAsState()
    val progress by Library.progress.collectAsState()
    val updates by Library.updates.collectAsState()
    val refreshing by Library.refreshing.collectAsState()
    val chaptersLoaded by Library.chaptersLoaded.collectAsState()
    val installed by TachiExtensions.installed.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(Prefs.librarySort) }
    var onlyUnread by remember { mutableStateOf(Prefs.filterUnread) }
    var readFilter by rememberSaveable { mutableStateOf(LibraryReadFilter.ALL) }
    var statusFilter by rememberSaveable { mutableStateOf(LibraryStatusFilter.ALL) }
    var selectedSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedGenre by rememberSaveable { mutableStateOf<String?>(null) }

    val hasActiveFilter = onlyUnread ||
        readFilter != LibraryReadFilter.ALL ||
        statusFilter != LibraryStatusFilter.ALL ||
        selectedSourceId != null ||
        selectedGenre != null

    val sourceOptions = remember(entries, installed) {
        entries.map { it.manga.sourceId }
            .distinct()
            .map { id -> id to (SourceManager.get(id)?.name ?: id) }
            .sortedBy { it.second.lowercase() }
    }
    val genreOptions = remember(entries) {
        entries.flatMap { it.manga.genres }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key }
    }

    val latestByKey = remember(entries, updates, chaptersLoaded, sort) {
        if (sort != LibrarySort.LAST_UPDATE) return@remember emptyMap()
        val fromUpdates = HashMap<String, Long>()
        updates.forEach { u ->
            val cur = fromUpdates[u.mangaKey] ?: 0L
            if (u.foundAt > cur) fromUpdates[u.mangaKey] = u.foundAt
        }
        entries.associate { e ->
            val k = e.manga.key
            k to maxOf(Library.latestChapterDate(k), fromUpdates[k] ?: 0L)
        }
    }

    val shown = remember(entries, progress, sort, onlyUnread, readFilter, statusFilter, selectedSourceId, selectedGenre, query, latestByKey) {
        val trimmed = query.trim()
        entries
            .asSequence()
            .filter { trimmed.isEmpty() || it.manga.title.contains(trimmed, ignoreCase = true) }
            .filter { !onlyUnread || it.unread > 0 }
            .filter { entry ->
                when (readFilter) {
                    LibraryReadFilter.ALL -> true
                    LibraryReadFilter.STARTED -> {
                        val p = progress[entry.manga.key]
                        p != null && (p.read.isNotEmpty() || p.lastChapterId != null)
                    }
                    LibraryReadFilter.UNSTARTED -> {
                        val p = progress[entry.manga.key]
                        p == null || (p.read.isEmpty() && p.lastChapterId == null)
                    }
                }
            }
            .filter { entry ->
                when (statusFilter) {
                    LibraryStatusFilter.ALL -> true
                    LibraryStatusFilter.COMPLETED -> Library.isFinishedStatus(entry.manga.status)
                    LibraryStatusFilter.ONGOING -> entry.manga.status == "En cours" || entry.manga.status == "En pause"
                }
            }
            .filter { selectedSourceId == null || it.manga.sourceId == selectedSourceId }
            .filter { selectedGenre == null || selectedGenre in it.manga.genres }
            .sortedWith(
                when (sort) {
                    LibrarySort.LAST_UPDATE -> compareByDescending<LibraryEntry> { latestByKey[it.manga.key] ?: 0L }
                        .thenByDescending { it.unread }
                        .thenBy { it.manga.title.lowercase() }
                    LibrarySort.TITLE -> compareBy<LibraryEntry> { it.manga.title.lowercase() }
                    LibrarySort.UNREAD -> compareByDescending<LibraryEntry> { it.unread }.thenBy { it.manga.title.lowercase() }
                    LibrarySort.LAST_READ -> compareByDescending<LibraryEntry> { progress[it.manga.key]?.lastReadAt ?: 0L }
                    LibrarySort.ADDED -> compareByDescending<LibraryEntry> { it.addedAt }
                }
            )
            .toList()
    }

    fun resetFilters() {
        onlyUnread = false
        Prefs.filterUnread = false
        readFilter = LibraryReadFilter.ALL
        statusFilter = LibraryStatusFilter.ALL
        selectedSourceId = null
        selectedGenre = null
    }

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

    if (showFilters) {
        LibraryFilterSheet(
            sort = sort,
            onlyUnread = onlyUnread,
            readFilter = readFilter,
            statusFilter = statusFilter,
            sourceOptions = sourceOptions,
            selectedSourceId = selectedSourceId,
            genreOptions = genreOptions,
            selectedGenre = selectedGenre,
            hasActiveFilter = hasActiveFilter,
            onSort = {
                sort = it
                Prefs.librarySort = it
            },
            onOnlyUnread = {
                onlyUnread = it
                Prefs.filterUnread = it
            },
            onReadFilter = { readFilter = it },
            onStatusFilter = { statusFilter = it },
            onSource = { selectedSourceId = it },
            onGenre = { selectedGenre = it },
            onReset = ::resetFilters,
            onDismiss = { showFilters = false },
        )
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
                    IconButton(onClick = { showFilters = true }) {
                        BadgedBox(badge = { if (hasActiveFilter) Badge() }) {
                            Icon(
                                YomuIcons.FilterList,
                                contentDescription = if (hasActiveFilter) "Trier et filtrer (filtre actif)" else "Trier et filtrer",
                            )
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
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = ::doRefresh,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            when {
                entries.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Box(Modifier.fillParentMaxSize()) {
                            CenterMessage("Ta bibliothèque est vide.\nVa dans Explorer et ajoute des séries avec ♥.")
                        }
                    }
                }
                shown.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Box(Modifier.fillParentMaxSize()) {
                            CenterMessage("Aucune série ne correspond à ta recherche ou à tes filtres.", "Tout afficher") {
                                query = ""
                                searching = false
                                resetFilters()
                            }
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(110.dp),
                    contentPadding = PaddingValues(8.dp),
                    modifier = Modifier.fillMaxSize(),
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LibraryFilterSheet(
    sort: LibrarySort,
    onlyUnread: Boolean,
    readFilter: LibraryReadFilter,
    statusFilter: LibraryStatusFilter,
    sourceOptions: List<Pair<String, String>>,
    selectedSourceId: String?,
    genreOptions: List<String>,
    selectedGenre: String?,
    hasActiveFilter: Boolean,
    onSort: (LibrarySort) -> Unit,
    onOnlyUnread: (Boolean) -> Unit,
    onReadFilter: (LibraryReadFilter) -> Unit,
    onStatusFilter: (LibraryStatusFilter) -> Unit,
    onSource: (String?) -> Unit,
    onGenre: (String?) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Trier et filtrer", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (hasActiveFilter) {
                    TextButton(onClick = onReset) { Text("Réinitialiser") }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SheetSection("Trier par")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibrarySort.entries.forEach { s ->
                    FilterChip(
                        selected = s == sort,
                        onClick = { onSort(s) },
                        label = { Text(s.label) },
                    )
                }
            }

            SheetSection("Lecture")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = onlyUnread,
                    onClick = { onOnlyUnread(!onlyUnread) },
                    label = { Text("Non lus seulement") },
                )
                LibraryReadFilter.entries.filter { it != LibraryReadFilter.ALL }.forEach { f ->
                    FilterChip(
                        selected = readFilter == f,
                        onClick = { onReadFilter(if (readFilter == f) LibraryReadFilter.ALL else f) },
                        label = { Text(f.label) },
                    )
                }
            }

            SheetSection("Statut")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryStatusFilter.entries.forEach { f ->
                    FilterChip(
                        selected = statusFilter == f,
                        onClick = { onStatusFilter(f) },
                        label = { Text(f.label) },
                    )
                }
            }

            if (sourceOptions.size >= 2) {
                SheetSection("Source")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sourceOptions.forEach { (id, name) ->
                        FilterChip(
                            selected = selectedSourceId == id,
                            onClick = { onSource(if (selectedSourceId == id) null else id) },
                            label = { Text(name) },
                        )
                    }
                }
            }

            if (genreOptions.isNotEmpty()) {
                SheetSection("Genre")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    genreOptions.take(24).forEach { genre ->
                        FilterChip(
                            selected = selectedGenre == genre,
                            onClick = { onGenre(if (selectedGenre == genre) null else genre) },
                            label = { Text(genre) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SheetSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
    )
}
