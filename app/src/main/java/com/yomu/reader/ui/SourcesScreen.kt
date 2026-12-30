package com.yomu.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.MangaCache
import com.yomu.reader.model.Manga
import com.yomu.reader.source.READING_LANG
import com.yomu.reader.source.Source
import com.yomu.reader.source.SourceManager
import com.yomu.reader.source.langName
import com.yomu.reader.tachi.TachiExtensions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    onOpen: (Source) -> Unit,
    onGlobalSearch: (String) -> Unit,
    onOpenTachi: () -> Unit,
) {
    val tachiExtensions by TachiExtensions.installed.collectAsState()
    val sources = remember(tachiExtensions) { SourceManager.all }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current

    Scaffold(topBar = { TopAppBar(title = { Text("Explorer") }) }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            if (sources.isNotEmpty()) {
                item(key = "search") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        placeholder = { Text("Rechercher dans toutes les sources…") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            if (query.isNotBlank()) {
                                focus.clearFocus()
                                onGlobalSearch(query.trim())
                            }
                        }),
                    )
                }
                item(key = "titre-sources") {
                    Text(
                        "Sources (${sources.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(sources, key = { it.id }, contentType = { "source" }) { source ->
                    ListItem(
                        headlineContent = { Text(source.name) },
                        supportingContent = if (source.lang == READING_LANG) null else ({ Text(langName(source.lang)) }),
                        leadingContent = { SourceBadge(source) },
                        modifier = Modifier.clickable { onOpen(source) },
                    )
                    HorizontalDivider()
                }
            } else {
                item(key = "vide") {
                    Column(
                        Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Aucune source installée pour l'instant.\nAjoute un dépôt et installe tes extensions dans l'onglet Extensions.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenTachi) { Text("Installer des extensions") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceBadge(source: Source) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            source.name.take(2).uppercase(),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private sealed interface SearchResult {
    data object Loading : SearchResult
    data class Done(val mangas: List<Manga>) : SearchResult
    data class Failed(val message: String) : SearchResult
}

/**
 * Garde les résultats, et les recherches en cours, quand une ligne sort de l'écran ou qu'on regarde une série :
 * chaque source n'est interrogée qu'une fois.
 */
private class SearchState : ViewModel() {
    val results = mutableStateMapOf<String, SearchResult>()

    fun search(source: Source, query: String, retry: Boolean = false) {
        val current = results[source.id]
        if (current != null && !(retry && current is SearchResult.Failed)) return
        results[source.id] = SearchResult.Loading
        viewModelScope.launch {
            results[source.id] = try {
                val r = source.search(query, 1).mangas
                r.forEach { MangaCache.put(it) }
                SearchResult.Done(r)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                CrashLog.record("GlobalSearch ${source.id}", e)
                SearchResult.Failed(e.message ?: e.toString())
            }
        }
    }
}

/** Recherche dans toutes les sources à la fois (une ligne par source). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSearchScreen(
    query: String,
    onBack: () -> Unit,
    onOpen: (Manga) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val state = viewModel { SearchState() }
    val installed by TachiExtensions.installed.collectAsState()
    val sources = remember(installed) { SourceManager.all }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("« $query »") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            items(sources, key = { it.id }) { source ->
                SourceResults(source, query, state, onOpen, onOpenWeb)
            }
        }
    }
}

@Composable
private fun SourceResults(
    source: Source,
    query: String,
    state: SearchState,
    onOpen: (Manga) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val result = state.results[source.id] ?: SearchResult.Loading
    LaunchedEffect(source.id, query) { state.search(source, query) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                source.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (result is SearchResult.Loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        when (val r = result) {
            is SearchResult.Loading -> Box(Modifier.height(8.dp))
            is SearchResult.Failed -> Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Erreur : ${r.message}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    verificationUrl(r.message)?.let { url ->
                        TextButton(onClick = { onOpenWeb(url) }) { Text("Ouvrir le navigateur") }
                    }
                    TextButton(onClick = { state.search(source, query, retry = true) }) { Text("Réessayer") }
                }
            }
            is SearchResult.Done -> if (r.mangas.isEmpty()) {
                Text(
                    "Aucun résultat",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            } else {
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(r.mangas, key = { it.id }, contentType = { "manga" }) { m ->
                        Box(Modifier.width(110.dp)) {
                            MangaCard(manga = m, onClick = { onOpen(m) })
                        }
                    }
                }
            }
        }
    }
}
