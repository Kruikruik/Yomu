package com.yomu.reader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yomu.reader.data.Library
import com.yomu.reader.data.MangaCache
import com.yomu.reader.model.Manga
import com.yomu.reader.source.FilterGroup
import com.yomu.reader.source.FilterState
import com.yomu.reader.source.SourceManager
import com.yomu.reader.source.activeCount
import kotlinx.coroutines.CancellationException

private const val POPULAR = 0
private const val LATEST = 1
private const val SEARCH = 2
private const val FILTERED = 3

/** Garde le catalogue pendant qu'on regarde une série : au retour, on retrouve la même liste au même endroit. */
class BrowseState : ViewModel() {
    val results = mutableStateListOf<Manga>()
    var page by mutableIntStateOf(0)
    var hasNext by mutableStateOf(true)
    var reloadKey by mutableIntStateOf(0)
    var applied by mutableStateOf<FilterState>(emptyMap())

    /** Liste (onglet, recherche, actualisation) déjà chargée dans [results], null si aucune. */
    var loadedFor: Triple<Int, String, Int>? = null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(sourceId: String, onBack: () -> Unit, onOpen: (Manga) -> Unit, onOpenWeb: (String) -> Unit) {
    val source = remember(sourceId) { SourceManager.get(sourceId) }
    if (source == null) {
        CenterMessage("Source introuvable", "Retour", onBack)
        return
    }

    var listing by rememberSaveable { mutableIntStateOf(POPULAR) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val state = viewModel { BrowseState() }
    val results = state.results
    val wanted = Triple(listing, submitted, state.reloadKey)
    var loading by remember { mutableStateOf(state.loadedFor != wanted) }
    var error by remember { mutableStateOf<String?>(null) }
    var groups by remember { mutableStateOf<List<FilterGroup>?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    val activeFilters = state.applied.activeCount()

    LaunchedEffect(sourceId) {
        groups = try {
            source.filters()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    if (showFilters) {
        val g = groups
        if (g.isNullOrEmpty()) {
            showFilters = false
        } else {
            FilterSheet(
                groups = g,
                initial = state.applied,
                onApply = { f ->
                    state.applied = f
                    showFilters = false
                    if (listing != SEARCH) listing = FILTERED
                    state.reloadKey++
                },
                onDismiss = { showFilters = false },
            )
        }
    }
    val gridState = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val library by Library.entries.collectAsState()
    val libraryKeys = remember(library) { library.map { it.manga.key }.toSet() }

    suspend fun fetch(p: Int) {
        loading = true
        error = null
        try {
            val res = when (listing) {
                LATEST -> source.latest(p)
                SEARCH -> if (state.applied.isEmpty()) source.search(submitted, p) else source.browse(p, submitted, state.applied)
                FILTERED -> source.browse(p, "", state.applied)
                else -> source.popular(p)
            }
            res.mangas.forEach { MangaCache.put(it) }
            val known = results.map { it.id }.toSet()
            results.addAll(res.mangas.filter { it.id !in known })
            state.hasNext = res.hasNextPage && res.mangas.isNotEmpty()
            state.page = p
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            error = e.message ?: e.toString()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(wanted) {
        if (state.loadedFor == wanted) return@LaunchedEffect
        state.loadedFor = null
        results.clear()
        state.page = 0
        state.hasNext = true
        fetch(1)
        if (error == null) state.loadedFor = wanted
    }

    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            results.isNotEmpty() && last >= results.size - 6
        }
    }
    LaunchedEffect(nearEnd, loading, state.hasNext, error, listing, submitted) {
        if (nearEnd && !loading && state.hasNext && error == null && state.page > 0) fetch(state.page + 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(source.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                },
                actions = {
                    if (!groups.isNullOrEmpty()) {
                        IconButton(onClick = { showFilters = true }) {
                            BadgedBox(badge = { if (activeFilters > 0) Badge { Text("$activeFilters") } }) {
                                Icon(YomuIcons.FilterList, contentDescription = "Filtres")
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                placeholder = { Text("Rechercher un titre…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            query = ""
                            if (listing == SEARCH) listing = POPULAR
                        }) { Icon(Icons.Default.Close, contentDescription = "Effacer") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (query.isNotBlank()) {
                        submitted = query.trim()
                        listing = SEARCH
                        focus.clearFocus()
                    }
                }),
            )
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = listing == POPULAR, onClick = { listing = POPULAR }, label = { Text("Populaires") })
                FilterChip(selected = listing == LATEST, onClick = { listing = LATEST }, label = { Text("Récents") })
                if (!groups.isNullOrEmpty()) {
                    FilterChip(
                        selected = listing == FILTERED,
                        onClick = { if (activeFilters > 0 && listing != FILTERED) listing = FILTERED else showFilters = true },
                        label = { Text(if (activeFilters > 0) "Catalogue filtré ($activeFilters)" else "Catalogue + filtres") },
                        leadingIcon = { Icon(YomuIcons.FilterList, contentDescription = null) },
                    )
                }
                if (submitted.isNotEmpty()) {
                    FilterChip(selected = listing == SEARCH, onClick = { listing = SEARCH }, label = { Text("« $submitted »") })
                }
            }
            Box(Modifier.fillMaxSize()) {
                when {
                    results.isEmpty() && loading -> Loading()
                    results.isEmpty() && error != null ->
                        ErrorMessage("Erreur : $error", onRetry = { state.reloadKey++ }, onOpenWeb = onOpenWeb)
                    results.isEmpty() -> CenterMessage("Aucun résultat")
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(110.dp),
                        state = gridState,
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        items(results, key = { it.id }) { manga ->
                            MangaCard(
                                manga = manga,
                                badge = if (manga.key in libraryKeys) "♥" else null,
                                onClick = { onOpen(manga) },
                            )
                        }
                        if (loading || error != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (error != null) {
                                        TextButton(onClick = { error = null }) { Text("Erreur — réessayer") }
                                    } else {
                                        CircularProgressIndicator()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
