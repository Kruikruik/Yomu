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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.Library
import com.yomu.reader.data.MangaCache
import com.yomu.reader.model.Manga
import com.yomu.reader.source.SourceManager
import com.yomu.reader.tachi.TachiExtensions
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive

private const val POPULAR = 0
private const val LATEST = 1
private const val SEARCH = 2

/** Clé immuable (évite FilterList dont equals() renvoie toujours false). */
internal data class BrowseRequest(
    val listing: Int,
    val submitted: String,
    val filterVersion: Int,
    val reloadKey: Int,
)

/** Garde le catalogue et les filtres pendant qu'on regarde une série : au retour, on retrouve la même liste au même endroit. */
class BrowseState : ViewModel() {
    val results = mutableStateListOf<Manga>()
    var page by mutableIntStateOf(0)
    var hasNext by mutableStateOf(true)
    var reloadKey by mutableIntStateOf(0)
    var filterVersion by mutableIntStateOf(0)
    var filtersActive by mutableStateOf(false)
    var filterList: FilterList? = null
    var filterSourceId: String? = null
    internal var loadedFor: BrowseRequest? = null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(sourceId: String, onBack: () -> Unit, onOpen: (Manga) -> Unit, onOpenWeb: (String) -> Unit) {
    val installed by TachiExtensions.installed.collectAsState()
    val extensionsLoaded by TachiExtensions.loaded.collectAsState()
    val source = remember(sourceId, installed) { SourceManager.get(sourceId) }
    if (source == null) {
        if (!extensionsLoaded) Loading() else CenterMessage("Source introuvable", "Retour", onBack)
        return
    }

    var listing by rememberSaveable { mutableIntStateOf(POPULAR) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }
    val state = viewModel { BrowseState() }
    val filters = remember(source, state.filterVersion) {
        if (state.filterList == null || state.filterSourceId != source.id) {
            state.filterList = source.filters()
            state.filterSourceId = source.id
            state.filtersActive = false
        }
        state.filterList!!
    }
    val hasFilters = filters.isNotEmpty()
    val results = state.results
    val wanted = BrowseRequest(listing, submitted, state.filterVersion, state.reloadKey)
    var loading by remember { mutableStateOf(state.loadedFor != wanted) }
    var error by remember { mutableStateOf<String?>(null) }

    val gridState = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val library by Library.entries.collectAsState()
    val libraryKeys = remember(library) { library.mapTo(HashSet(library.size * 2)) { it.manga.key } }

    suspend fun fetch(p: Int) {
        loading = true
        error = null
        try {
            val res = when (listing) {
                LATEST -> source.latest(p)
                SEARCH -> source.search(submitted, p, if (state.filtersActive) filters else source.filters())
                else -> source.popular(p)
            }
            res.mangas.forEach { MangaCache.put(it) }
            val known = results.mapTo(HashSet(results.size * 2)) { it.id }
            val fresh = res.mangas.filter { it.id !in known }
            results.addAll(fresh)
            // Une source qui renvoie toujours les mêmes séries ferait tourner les pages sans fin.
            state.hasNext = res.hasNextPage && fresh.isNotEmpty()
            state.page = p
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CrashLog.record("BrowseScreen $sourceId", e)
            error = e.message ?: e.toString()
        } finally {
            // Annulé par un changement d'onglet : c'est le nouveau chargement qui gère l'indicateur.
            if (currentCoroutineContext().isActive) loading = false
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
    // Ne jamais mettre « loading » dans les clés de cet effet : fetch() le modifie, l'effet se relancerait
    // en annulant sa propre requête, en boucle tant que l'écran est ouvert (batterie et données).
    LaunchedEffect(wanted) {
        snapshotFlow { state.page.takeIf { it > 0 && nearEnd && state.hasNext && error == null } }
            .filterNotNull()
            .collect { fetch(it + 1) }
    }

    if (showFilters && hasFilters) {
        TachiFilterSheet(
            filters = filters,
            filterVersion = state.filterVersion,
            onApply = {
                submitted = query.trim()
                listing = SEARCH
                state.filtersActive = true
                state.filterVersion++
                showFilters = false
                focus.clearFocus()
            },
            onReset = {
                state.filterList = source.filters()
                state.filtersActive = false
                state.filterVersion++
                showFilters = false
                if (submitted.isEmpty()) listing = POPULAR
            },
            onDismiss = { showFilters = false },
        )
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
                    if (hasFilters) {
                        IconButton(onClick = { showFilters = true }) {
                            BadgedBox(badge = { if (listing == SEARCH && state.filtersActive) Badge() }) {
                                Icon(
                                    YomuIcons.FilterList,
                                    contentDescription = if (state.filtersActive) "Filtres (actifs)" else "Filtres",
                                )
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
                            submitted = ""
                            if (listing == SEARCH && !state.filtersActive) listing = POPULAR
                        }) { Icon(Icons.Default.Close, contentDescription = "Effacer") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (query.isNotBlank() || state.filtersActive) {
                        submitted = query.trim()
                        listing = SEARCH
                        focus.clearFocus()
                    }
                }),
            )
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = listing == POPULAR, onClick = { listing = POPULAR }, label = { Text("Populaires") })
                FilterChip(selected = listing == LATEST, onClick = { listing = LATEST }, label = { Text("Récents") })
                if (submitted.isNotEmpty() || state.filtersActive) {
                    val label = when {
                        submitted.isNotEmpty() && state.filtersActive -> "« $submitted » • Filtré"
                        submitted.isNotEmpty() -> "« $submitted »"
                        else -> "Filtré"
                    }
                    FilterChip(selected = listing == SEARCH, onClick = { listing = SEARCH }, label = { Text(label) })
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
                        items(results, key = { it.id }, contentType = { "manga" }) { manga ->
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
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            verificationUrl(error)?.let { url ->
                                                TextButton(onClick = { onOpenWeb(url) }) { Text("Ouvrir le navigateur intégré") }
                                            }
                                            TextButton(onClick = { error = null }) { Text("Erreur — réessayer") }
                                        }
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
