package com.yomu.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.Library
import com.yomu.reader.data.MangaCache
import com.yomu.reader.data.Progress
import com.yomu.reader.model.Chapter
import com.yomu.reader.model.Manga
import com.yomu.reader.model.keyOf
import com.yomu.reader.source.SourceManager
import com.yomu.reader.source.langName
import com.yomu.reader.tachi.TachiExtensions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.FRANCE)

private fun formatDate(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dateFormat)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsScreen(
    sourceId: String,
    mangaId: String,
    onBack: () -> Unit,
    onRead: (String) -> Unit,
    onOpenManga: (String) -> Unit = {},
    onOpenWeb: (String) -> Unit = {},
) {
    val key = keyOf(sourceId, mangaId)
    val installed by TachiExtensions.installed.collectAsState()
    val extensionsLoaded by TachiExtensions.loaded.collectAsState()
    val source = remember(sourceId, installed) { SourceManager.get(sourceId) }
    var manga by remember(key) { mutableStateOf(MangaCache.get(key) ?: Library.mangaFor(key)) }
    var chapters by remember(key) { mutableStateOf(Library.chaptersFor(key)) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var descExpanded by remember { mutableStateOf(false) }
    var ascending by rememberSaveable { mutableStateOf(false) }
    var onlyUnread by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    var migrateDialog by remember { mutableStateOf(false) }
    // true = tout marquer comme lu, false = tout marquer comme non lu, null = rien à confirmer.
    var confirmReadAll by remember { mutableStateOf<Boolean?>(null) }

    val entries by Library.entries.collectAsState()
    val progressMap by Library.progress.collectAsState()
    val inLibrary = remember(entries, key) { Library.contains(key) }
    val progress = progressMap[key] ?: Progress()
    val list = chapters.orEmpty()
    val shown = remember(list, ascending, onlyUnread, progress.read) {
        val base = if (onlyUnread) list.filter { it.id !in progress.read } else list
        if (ascending) base.asReversed() else base
    }
    val unread = remember(list, progress.read) { list.count { it.id !in progress.read } }

    if (migrateDialog) {
        manga?.let { m ->
            MigrateDialog(
                manga = m,
                onDismiss = { migrateDialog = false },
                onMigrated = { newKey ->
                    migrateDialog = false
                    onOpenManga(newKey)
                },
            )
        }
    }

    confirmReadAll?.let { read ->
        val label = if (read) "Tout marquer comme lu" else "Tout marquer comme non lu"
        AlertDialog(
            onDismissRequest = { confirmReadAll = null },
            title = { Text("$label ?") },
            text = { Text("Cela change les ${list.size} chapitres de la série et ne peut pas être annulé.") },
            confirmButton = {
                TextButton(onClick = {
                    Library.setRead(key, list.map { it.id }, read)
                    confirmReadAll = null
                }) { Text("Tout marquer") }
            },
            dismissButton = { TextButton(onClick = { confirmReadAll = null }) { Text("Annuler") } },
        )
    }

    val missingSource = source == null && extensionsLoaded
    LaunchedEffect(key, reload, source, missingSource) {
        if (source == null) {
            loading = false
            error = if (missingSource) "Source introuvable" else null
            return@LaunchedEffect
        }
        // Sans isDetailed, une série sans description serait retéléchargée à chaque retour du lecteur.
        val complete = manga?.description != null || MangaCache.isDetailed(key)
        if (reload == 0 && chapters != null && complete) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        try {
            val m = source.details(mangaId).completedWith(manga)
            manga = m
            Library.updateManga(m)
            MangaCache.markDetailed(key)
            val ch = source.chapters(mangaId)
            chapters = ch
            Library.updateChapters(key, ch)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CrashLog.record("DetailsScreen $sourceId", e)
            error = e.message ?: e.toString()
        } finally {
            if (currentCoroutineContext().isActive) loading = false
        }
    }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${selected.size} sélectionné(s)") },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    navigationIcon = {
                        IconButton(onClick = { selected = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Annuler la sélection")
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            Library.setRead(key, selected, true)
                            selected = emptySet()
                        }) { Icon(YomuIcons.DoneAll, contentDescription = "Marquer comme lu") }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Plus")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Marquer comme non lu") }, onClick = {
                                    Library.setRead(key, selected, false)
                                    selected = emptySet()
                                    menu = false
                                })
                                DropdownMenuItem(text = { Text("Marquer les précédents comme lus") }, onClick = {
                                    val newest = list.indexOfFirst { it.id in selected }
                                    if (newest >= 0) Library.setRead(key, list.drop(newest).map { it.id }, true)
                                    selected = emptySet()
                                    menu = false
                                })
                                DropdownMenuItem(text = { Text("Tout sélectionner") }, onClick = {
                                    selected = list.mapTo(HashSet()) { it.id }
                                    menu = false
                                })
                                DropdownMenuItem(text = { Text("Inverser la sélection") }, onClick = {
                                    selected = list.mapTo(HashSet()) { it.id } - selected
                                    menu = false
                                })
                            }
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(manga?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Plus")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Actualiser") }, onClick = {
                                    reload++
                                    menu = false
                                })
                                if (inLibrary) {
                                    DropdownMenuItem(text = { Text("Changer de source") }, onClick = {
                                        migrateDialog = true
                                        menu = false
                                    })
                                }
                                DropdownMenuItem(text = { Text("Tout marquer comme lu") }, onClick = {
                                    if (list.isNotEmpty()) confirmReadAll = true
                                    menu = false
                                })
                                DropdownMenuItem(text = { Text("Tout marquer comme non lu") }, onClick = {
                                    if (list.isNotEmpty()) confirmReadAll = false
                                    menu = false
                                })
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (list.isNotEmpty() && selected.isEmpty()) {
                val started = progress.lastChapterId != null || progress.read.isNotEmpty()
                ExtendedFloatingActionButton(
                    onClick = { Library.resumeChapter(key, list)?.let { onRead(it.id) } },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    text = { Text(if (started) "Continuer" else "Commencer") },
                )
            }
        },
    ) { padding ->
        val m = manga
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (m == null) {
                if (error != null) {
                    ErrorMessage("Erreur : $error", onRetry = { reload++ }, onOpenWeb = onOpenWeb)
                } else {
                    Loading()
                }
            } else {
                PullToRefreshBox(
                    isRefreshing = loading,
                    onRefresh = { if (!loading) reload++ },
                    modifier = Modifier.fillMaxSize(),
                ) {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
                    item(key = "header") {
                        Header(
                            manga = m,
                            sourceLabel = source?.let { "${it.name} • ${langName(it.lang)}" }.orEmpty(),
                            inLibrary = inLibrary,
                            onToggle = { Library.toggle(m, chapters) },
                        )
                    }
                    m.description?.let { desc ->
                        item(key = "desc") {
                            Text(
                                desc,
                                maxLines = if (descExpanded) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { descExpanded = !descExpanded }
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (m.genres.isNotEmpty()) {
                        item(key = "genres") {
                            Text(
                                m.genres.joinToString(" • "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    item(key = "chapters_header") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (chapters == null) "Chapitres" else "${list.size} chapitres",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (list.isNotEmpty()) {
                                    Text(
                                        "$unread non lu(s) • appui long pour sélectionner",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (list.isNotEmpty()) {
                                FilterChip(
                                    selected = onlyUnread,
                                    onClick = { onlyUnread = !onlyUnread },
                                    label = { Text("Non lus") },
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            TextButton(onClick = { ascending = !ascending }) {
                                Text(if (ascending) "Anciens ↑" else "Récents ↓")
                            }
                        }
                        HorizontalDivider()
                    }
                    if (error != null) {
                        item(key = "error") {
                            TextButton(onClick = { reload++ }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text("Erreur : $error — réessayer")
                            }
                            verificationUrl(error)?.let { url ->
                                TextButton(onClick = { onOpenWeb(url) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                    Text("Ouvrir le navigateur intégré")
                                }
                            }
                        }
                    }
                    if (chapters != null && list.isEmpty()) {
                        item(key = "empty") {
                            Text("Aucun chapitre disponible.", modifier = Modifier.padding(16.dp))
                        }
                    } else if (onlyUnread && list.isNotEmpty() && shown.isEmpty()) {
                        item(key = "all_read") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Tous les chapitres sont lus.", modifier = Modifier.weight(1f))
                                TextButton(onClick = { onlyUnread = false }) { Text("Tout afficher") }
                            }
                        }
                    }
                    items(shown, key = { it.id }, contentType = { "chapter" }) { ch ->
                        ChapterRow(
                            chapter = ch,
                            read = ch.id in progress.read,
                            lastPage = if (ch.id == progress.lastChapterId) progress.lastPage else 0,
                            isSelected = ch.id in selected,
                            onClick = {
                                if (selected.isNotEmpty()) {
                                    selected = if (ch.id in selected) selected - ch.id else selected + ch.id
                                } else {
                                    onRead(ch.id)
                                }
                            },
                            onLongClick = {
                                selected = if (ch.id in selected) selected - ch.id else selected + ch.id
                            },
                        )
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun Header(
    manga: Manga,
    sourceLabel: String,
    inLibrary: Boolean,
    onToggle: () -> Unit,
) {
    Row(Modifier.padding(16.dp)) {
        AsyncImage(
            model = rememberCoverRequest(manga),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(110.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(manga.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            manga.author?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            manga.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (sourceLabel.isNotEmpty()) {
                Text(sourceLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onToggle) {
                Icon(
                    if (inLibrary) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(if (inLibrary) "Dans la bibliothèque" else "Ajouter")
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    chapter: Chapter,
    read: Boolean,
    lastPage: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val titleColor = if (read) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f) else Color.Unspecified
    val sub = remember(chapter.date, chapter.scanlator, read, lastPage) {
        buildList(3) {
            chapter.date?.let { add(formatDate(it)) }
            chapter.scanlator?.let { add(it) }
            if (!read && lastPage > 0) add("page ${lastPage + 1}")
        }.joinToString(" • ")
    }
    ListItem(
        headlineContent = {
            Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleColor)
        },
        supportingContent = if (sub.isNotEmpty()) {
            {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (read) 0.5f else 1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            null
        },
        colors = ListItemDefaults.colors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
        ),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

/** Cherche la même série dans les autres extensions installées et y transfère les chapitres lus. */
@Composable
private fun MigrateDialog(manga: Manga, onDismiss: () -> Unit, onMigrated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<Manga>?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(manga.key) {
        results = coroutineScope {
            SourceManager.all.filter { it.id != manga.sourceId }.map { src ->
                async {
                    try {
                        src.search(manga.title, 1).mangas.take(5)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        emptyList<Manga>()
                    }
                }
            }.awaitAll().flatten()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Changer de source") },
        text = {
            Column {
                Text(
                    "Choisis la même série sur une autre extension. Tes chapitres lus seront transférés.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val list = results
                when {
                    working || list == null -> Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                    list.isEmpty() -> Text("Rien trouvé sur les autres sources.", modifier = Modifier.padding(top = 12.dp))
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(list, key = { it.key }) { m ->
                            ListItem(
                                leadingContent = {
                                    AsyncImage(
                                        model = rememberCoverRequest(m),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(44.dp)
                                            .aspectRatio(2f / 3f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    )
                                },
                                headlineContent = { Text(m.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(SourceManager.get(m.sourceId)?.name.orEmpty()) },
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        working = true
                                        error = null
                                        try {
                                            val src = SourceManager.get(m.sourceId) ?: error("source introuvable")
                                            val full = src.details(m.id).completedWith(m)
                                            val chapters = src.chapters(m.id)
                                            Library.migrate(manga.key, full, chapters)
                                            onMigrated(full.key)
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (e: Exception) {
                                            error = e.message ?: e.toString()
                                        } finally {
                                            working = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                error?.let { Text("Erreur : $it", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("Fermer") } },
    )
}
