package com.yomu.reader.ui

import android.app.Activity
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.Disposable
import coil.request.ImageRequest
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.Library
import com.yomu.reader.data.PageSizes
import com.yomu.reader.data.Prefs
import com.yomu.reader.data.ReaderMode
import com.yomu.reader.model.Chapter
import com.yomu.reader.model.keyOf
import com.yomu.reader.net.SkipDecoding
import com.yomu.reader.source.SourceManager
import com.yomu.reader.tachi.TachiExtensions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(
    sourceId: String,
    mangaId: String,
    initialChapterId: String,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val key = keyOf(sourceId, mangaId)
    val installed by TachiExtensions.installed.collectAsState()
    val extensionsLoaded by TachiExtensions.loaded.collectAsState()
    val source = remember(sourceId, installed) { SourceManager.get(sourceId) }
    val headers = remember(source) { source?.imageHeaders ?: emptyMap() }
    val context = LocalContext.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val screenWidthPx = remember(config.screenWidthDp, density) { with(density) { config.screenWidthDp.dp.roundToPx().coerceAtLeast(1) } }
    val screenHeightPx = remember(config.screenHeightDp, density) { with(density) { config.screenHeightDp.dp.roundToPx().coerceAtLeast(1) } }

    fun startPageFor(id: String): Int =
        Library.progress.value[key]?.takeIf { it.lastChapterId == id && id !in it.read }?.lastPage ?: 0

    var chapterId by rememberSaveable { mutableStateOf(initialChapterId) }
    var currentPage by rememberSaveable { mutableIntStateOf(startPageFor(initialChapterId)) }
    var chapters by remember(key) { mutableStateOf(Library.chaptersFor(key).orEmpty()) }
    var loaded by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var mode by remember(key) { mutableStateOf(Prefs.modeFor(key)) }
    var showUi by remember { mutableStateOf(false) }
    var jumpTo by remember { mutableStateOf<Int?>(null) }
    val continuous = remember { Prefs.continuousWebtoon }

    // Pages du chapitre suivant chargées à l'avance (borné aux 2 derniers chapitres).
    val prefetched = remember { LinkedHashMap<String, List<String>>(4) }
    val prefetchedMemory = remember(chapterId, mode) { HashSet<String>() }
    val prefetchedDisk = remember(chapterId) { HashSet<String>() }

    val targetW = if (mode == ReaderMode.WEBTOON) screenWidthPx else screenWidthPx * 2
    val targetH = if (mode == ReaderMode.WEBTOON) 0 else screenHeightPx * 2

    // Préchargements en cours, arrêtés en quittant le lecteur.
    val preloads = remember { ArrayList<Disposable>() }
    val touches = remember { mutableIntStateOf(0) }

    ImmersiveMode()
    KeepScreenOnWhileReading(touches)
    DisposableEffect(Unit) {
        onDispose {
            preloads.forEach { it.dispose() }
            Library.flushSave()
        }
    }

    // Liste des chapitres (si l'appli a été relancée directement sur le lecteur).
    LaunchedEffect(key, source) {
        if (chapters.isEmpty() && source != null) {
            try {
                val ch = source.chapters(mangaId)
                Library.updateChapters(key, ch)
                chapters = ch
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                CrashLog.record("ReaderScreen.chapters $sourceId", e)
            }
        }
    }

    // Pages du chapitre courant.
    val missingSource = source == null && extensionsLoaded
    LaunchedEffect(chapterId, attempt, source, missingSource) {
        error = null
        if (loaded?.first == chapterId) return@LaunchedEffect
        if (source == null) {
            if (missingSource) error = "Source introuvable"
            return@LaunchedEffect
        }
        try {
            val cached = prefetched[chapterId]
            loaded = chapterId to (cached ?: source.pages(chapterId))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CrashLog.record("ReaderScreen.pages $sourceId", e)
            error = e.message ?: e.toString()
        }
    }

    val pages = loaded?.takeIf { it.first == chapterId }?.second
    val index = remember(chapters, chapterId) { chapters.indexOfFirst { it.id == chapterId } }
    val chapter = chapters.getOrNull(index)
    // La liste va du plus récent au plus ancien.
    val nextChapter = if (index > 0) chapters[index - 1] else null
    val prevChapter = if (index >= 0) chapters.getOrNull(index + 1) else null
    val mangaTitle = remember(key) { Library.mangaFor(key)?.title.orEmpty() }

    val goTo = remember(key) {
        { ch: Chapter ->
            currentPage = startPageFor(ch.id)
            chapterId = ch.id
            jumpTo = null
        }
    }
    val onPageChanged = remember(key, chapterId, pages) {
        { p: Int ->
            currentPage = p
            pages?.let { Library.saveProgress(key, chapterId, p, it.size) }
            Unit // sinon le type devient (Int) -> Unit? et le lecteur le refuse
        }
    }
    val onToggleUi = remember { { showUi = !showUi } }
    val onJumpDone = remember { { jumpTo = null } }
    val onEndReached = remember(nextChapter, goTo) { { nextChapter?.let(goTo); Unit } }

    // Préchargement à deux niveaux :
    // - page +1 : décodée en RAM à la taille d'affichage (affichage instantané sans flash)
    // - pages +2..+4 : téléchargées sur disque sans être décodées (déjà prêtes pour la suite)
    // Plus de pages en RAM se chasseraient l'une l'autre du cache et seraient décodées pour rien.
    LaunchedEffect(pages, currentPage, targetW, targetH) {
        val list = pages ?: return@LaunchedEffect
        val loader = context.imageLoader
        preloads.removeAll { it.isDisposed }
        val memEnd = minOf(currentPage + 1, list.lastIndex)
        for (i in (currentPage + 1)..memEnd) {
            val url = list[i]
            if (prefetchedMemory.add(url)) {
                preloads += loader.enqueue(buildPageRequest(context, url, headers, targetW, targetH))
            }
        }
        val diskEnd = minOf(currentPage + 4, list.lastIndex)
        for (i in (memEnd + 1)..diskEnd) {
            val url = list[i]
            if (url !in prefetchedMemory && prefetchedDisk.add(url)) {
                preloads += loader.enqueue(buildDiskPreload(context, url, headers))
            }
        }
    }

    // Près de la fin : prépare le chapitre suivant (liste des pages + 2 premières images sur disque).
    val nearChapterEnd = pages != null && currentPage >= pages.size - 4
    LaunchedEffect(nearChapterEnd, nextChapter?.id) {
        if (!nearChapterEnd) return@LaunchedEffect
        val next = nextChapter ?: return@LaunchedEffect
        if (source == null || next.id in prefetched) return@LaunchedEffect
        try {
            val nextPages = source.pages(next.id)
            if (prefetched.size >= 2) {
                prefetched.keys.firstOrNull { it != chapterId }?.let { prefetched.remove(it) }
            }
            prefetched[next.id] = nextPages
            val loader = context.imageLoader
            nextPages.take(2).forEach { url ->
                preloads += loader.enqueue(buildDiskPreload(context, url, headers))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    Surface(color = Color.Black, contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                // Observe seulement les touchers, sans rien bloquer.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touches.intValue++
                    }
                }
        ) {
            when {
                error != null -> ErrorMessage(
                    "Impossible de charger le chapitre\n$error",
                    onRetry = { attempt++ },
                    onOpenWeb = onOpenWeb,
                )
                pages == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                pages.isEmpty() -> CenterMessage("Ce chapitre n'a aucune page.")
                else -> key(chapterId, mode) {
                    // Figé à l'ouverture du chapitre : évite de recomposer le lecteur à chaque page tournée.
                    val startPage = remember { currentPage }
                    if (mode == ReaderMode.WEBTOON) {
                        WebtoonReader(
                            pages = pages,
                            headers = headers,
                            initialPage = startPage,
                            jumpTo = jumpTo,
                            onJumpDone = onJumpDone,
                            onTap = onToggleUi,
                            onPageChanged = onPageChanged,
                            nextChapter = nextChapter,
                            onNext = goTo,
                            continuous = continuous,
                            targetWidthPx = targetW,
                            onOpenWeb = onOpenWeb,
                        )
                    } else {
                        PagedReader(
                            pages = pages,
                            headers = headers,
                            initialPage = startPage,
                            rtl = mode == ReaderMode.PAGED_RTL,
                            jumpTo = jumpTo,
                            onJumpDone = onJumpDone,
                            onTap = onToggleUi,
                            onPageChanged = onPageChanged,
                            onEndReached = onEndReached,
                            targetWidthPx = targetW,
                            targetHeightPx = targetH,
                            onOpenWeb = onOpenWeb,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showUi,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                TopOverlay(
                    mangaTitle = mangaTitle,
                    chapterTitle = chapter?.title.orEmpty(),
                    mode = mode,
                    onBack = onBack,
                    onMode = { m ->
                        mode = m
                        Prefs.setModeFor(key, m)
                    },
                )
            }

            AnimatedVisibility(
                visible = showUi,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                BottomOverlay(
                    currentPage = currentPage,
                    total = pages?.size ?: 0,
                    rtl = mode == ReaderMode.PAGED_RTL,
                    hasPrev = prevChapter != null,
                    hasNext = nextChapter != null,
                    onPrev = { prevChapter?.let(goTo) },
                    onNext = { nextChapter?.let(goTo) },
                    onSeek = { jumpTo = it },
                )
            }
        }
    }
}

@Composable
private fun ImmersiveMode() {
    val view = LocalView.current
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Après ce délai sans toucher l'écran, Android peut de nouveau l'éteindre. */
private const val SCREEN_ON_MS = 5 * 60_000L

/** Garde l'écran allumé pendant la lecture, mais pas toute la nuit si le téléphone est posé. */
@Composable
private fun KeepScreenOnWhileReading(touches: IntState) {
    val view = LocalView.current
    LaunchedEffect(view, touches) {
        snapshotFlow { touches.intValue }.collectLatest {
            view.keepScreenOn = true
            delay(SCREEN_ON_MS)
            view.keepScreenOn = false
        }
    }
    DisposableEffect(view) {
        onDispose { view.keepScreenOn = false }
    }
}

/** Télécharge une page dans le cache disque, sans la décoder. */
private fun buildDiskPreload(context: Context, url: String, headers: Map<String, String>): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
        .memoryCachePolicy(CachePolicy.DISABLED)
        .decoderFactory(SkipDecoding)
        .build()

@Composable
private fun TopOverlay(
    mangaTitle: String,
    chapterTitle: String,
    mode: ReaderMode,
    onBack: () -> Unit,
    onMode: (ReaderMode) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(color = Color.Black.copy(alpha = 0.85f), contentColor = Color.White) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Column(Modifier.weight(1f)) {
                Text(mangaTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(
                    chapterTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Mode de lecture")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ReaderMode.entries.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label) },
                            onClick = {
                                onMode(m)
                                menu = false
                            },
                            trailingIcon = {
                                if (m == mode) Icon(Icons.Default.Check, contentDescription = null)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomOverlay(
    currentPage: Int,
    total: Int,
    rtl: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Int) -> Unit,
) {
    Surface(color = Color.Black.copy(alpha = 0.85f), contentColor = Color.White) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            if (total > 1) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Slider(
                        value = currentPage.coerceIn(0, total - 1).toFloat(),
                        onValueChange = { onSeek(it.roundToInt()) },
                        valueRange = 0f..(total - 1).toFloat(),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onPrev, enabled = hasPrev) {
                    Icon(Icons.Default.KeyboardArrowLeft, contentDescription = null)
                    Text("Préc.")
                }
                Text(
                    if (total > 0) "${currentPage + 1} / $total" else "",
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onNext, enabled = hasNext) {
                    Text("Suiv.")
                    Icon(Icons.Default.KeyboardArrowRight, contentDescription = null)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Webtoon

@Composable
private fun WebtoonReader(
    pages: List<String>,
    headers: Map<String, String>,
    initialPage: Int,
    jumpTo: Int?,
    onJumpDone: () -> Unit,
    onTap: () -> Unit,
    onPageChanged: (Int) -> Unit,
    nextChapter: Chapter?,
    onNext: (Chapter) -> Unit,
    continuous: Boolean,
    targetWidthPx: Int,
    onOpenWeb: (String) -> Unit,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = initialPage.coerceIn(0, pages.lastIndex))
    val nextCallback by rememberUpdatedState(onNext)
    val pageCallback by rememberUpdatedState(onPageChanged)
    val tapCallback by rememberUpdatedState(onTap)

    // Lecture en continu : arrivé tout en bas, on enchaîne sur le chapitre suivant.
    LaunchedEffect(state, nextChapter?.id, continuous) {
        val next = nextChapter ?: return@LaunchedEffect
        if (!continuous) return@LaunchedEffect
        snapshotFlow {
            val info = state.layoutInfo
            val end = info.visibleItemsInfo.lastOrNull { it.index == pages.size }
            // Dernière page vraiment chargée : sinon un chapitre très court (ou en erreur) défilerait
            // aussitôt vers le suivant, puis le suivant…
            end != null && end.offset + end.size / 2 <= info.viewportEndOffset && !state.canScrollForward &&
                PageSizes.get(pages.last()) != null
        }.distinctUntilChanged().collectLatest { atEnd ->
            if (atEnd) {
                delay(700)
                nextCallback(next)
            }
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }

    LaunchedEffect(state, pages) {
        snapshotFlow {
            val info = state.layoutInfo
            if (info.visibleItemsInfo.isEmpty()) return@snapshotFlow null
            val last = info.visibleItemsInfo.lastOrNull { it.index == pages.lastIndex }
            if (last != null && last.offset + last.size <= info.viewportEndOffset + 4) {
                pages.lastIndex
            } else {
                state.firstVisibleItemIndex.coerceAtMost(pages.lastIndex)
            }
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { pageCallback(it) }
    }

    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        state.scrollToItem(target.coerceIn(0, pages.lastIndex))
        onJumpDone()
    }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { width = it.width }
            // Zoom à deux doigts + déplacement horizontal quand on est zoomé.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.size >= 2) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 3f)
                            val maxX = width * (scale - 1f) / 2f
                            offsetX = (offsetX + event.calculatePan().x).coerceIn(-maxX, maxX)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (scale > 1f) {
                            val maxX = width * (scale - 1f) / 2f
                            offsetX = (offsetX + event.calculatePan().x).coerceIn(-maxX, maxX)
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offsetX
            }
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tapCallback() },
                        onDoubleTap = {
                            scale = if (scale > 1f) 1f else 2f
                            offsetX = 0f
                        },
                    )
                },
        ) {
            itemsIndexed(pages, key = { i, _ -> i }, contentType = { _, _ -> "page" }) { _, url ->
                PageImage(
                    url = url,
                    headers = headers,
                    modifier = Modifier.fillMaxWidth(),
                    targetWidthPx = targetWidthPx,
                    onOpenWeb = onOpenWeb,
                )
            }
            item(key = "end", contentType = "end") {
                ChapterEnd(nextChapter, onNext, continuous)
            }
        }
    }
}

@Composable
private fun ChapterEnd(next: Chapter?, onNext: (Chapter) -> Unit, continuous: Boolean = false) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Fin du chapitre", style = MaterialTheme.typography.titleMedium, color = Color.White)
        Spacer(Modifier.height(12.dp))
        if (next != null) {
            if (continuous) {
                Text("Chapitre suivant…", color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.height(8.dp))
            }
            Button(onClick = { onNext(next) }) {
                Text("Suivant : ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text("Pas de chapitre suivant pour l'instant.", color = Color.White.copy(alpha = 0.6f))
        }
        Spacer(Modifier.height(120.dp))
    }
}

// ------------------------------------------------------------------- Pages

@Composable
private fun PagedReader(
    pages: List<String>,
    headers: Map<String, String>,
    initialPage: Int,
    rtl: Boolean,
    jumpTo: Int?,
    onJumpDone: () -> Unit,
    onTap: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onEndReached: () -> Unit,
    targetWidthPx: Int,
    targetHeightPx: Int,
    onOpenWeb: (String) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, pages.lastIndex)) { pages.size }
    val scope = rememberCoroutineScope()
    val pageCallback by rememberUpdatedState(onPageChanged)
    val endCallback by rememberUpdatedState(onEndReached)
    var zoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect {
                zoomed = false
                pageCallback(it)
            }
    }

    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        pagerState.scrollToPage(target.coerceIn(0, pages.lastIndex))
        onJumpDone()
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        reverseLayout = rtl,
        userScrollEnabled = !zoomed,
        // 1 page avant + 1 après = 40 % de mémoire GPU/RAM en moins par rapport à 2.
        beyondViewportPageCount = 1,
        key = { it },
    ) { page ->
        ZoomablePage(
            url = pages[page],
            headers = headers,
            page = page,
            pagerState = pagerState,
            targetWidthPx = targetWidthPx,
            targetHeightPx = targetHeightPx,
            onOpenWeb = onOpenWeb,
            onZoomChange = { zoomed = it },
            onTap = { x, width ->
                val third = width / 3f
                val leftZone = x < third
                val rightZone = x > width - third
                val forward = if (rtl) leftZone else rightZone
                val backward = if (rtl) rightZone else leftZone
                val current = pagerState.currentPage
                when {
                    forward && current >= pages.lastIndex -> endCallback()
                    forward -> scope.launch { pagerState.animateScrollToPage(current + 1) }
                    backward && current > 0 -> scope.launch { pagerState.animateScrollToPage(current - 1) }
                    backward -> Unit
                    else -> onTap()
                }
            },
        )
    }
}

@Composable
private fun ZoomablePage(
    url: String,
    headers: Map<String, String>,
    page: Int,
    pagerState: PagerState,
    targetWidthPx: Int,
    targetHeightPx: Int,
    onOpenWeb: (String) -> Unit,
    onZoomChange: (Boolean) -> Unit,
    onTap: (Float, Float) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val zoomCallback by rememberUpdatedState(onZoomChange)
    val tapCallback by rememberUpdatedState(onTap)
    val isSettledCurrent by remember(page, pagerState) { derivedStateOf { pagerState.settledPage == page } }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    LaunchedEffect(isSettledCurrent) {
        if (!isSettledCurrent && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { pos -> tapCallback(pos.x, size.width.toFloat()) },
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                        zoomCallback(scale > 1f)
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size >= 2 || scale > 1f) {
                            val newScale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            offset = if (newScale > 1f) clamp(offset + event.calculatePan(), newScale) else Offset.Zero
                            if ((newScale > 1f) != (scale > 1f)) zoomCallback(newScale > 1f)
                            scale = newScale
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        contentAlignment = Alignment.Center,
    ) {
        PageImage(
            url = url,
            headers = headers,
            modifier = Modifier.fillMaxSize(),
            scale = ContentScale.Fit,
            targetWidthPx = targetWidthPx,
            targetHeightPx = targetHeightPx,
            onOpenWeb = onOpenWeb,
        )
    }
}
