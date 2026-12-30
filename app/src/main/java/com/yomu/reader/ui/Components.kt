package com.yomu.reader.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Precision
import coil.size.Scale
import coil.size.Size
import com.yomu.reader.data.PageSizes
import com.yomu.reader.data.RefreshResult
import com.yomu.reader.model.Manga
import com.yomu.reader.tachi.TachiSource

private val URL_REGEX = Regex("https?://\\S+")

/** Construit une requête Coil pour une couverture, routée via le client et les en-têtes de l'extension. */
@Composable
fun rememberCoverRequest(manga: Manga): Any? {
    val url = manga.cover ?: return null
    if (!manga.sourceId.startsWith("tachi-")) return url
    val context = LocalContext.current
    return remember(url, manga.sourceId) {
        ImageRequest.Builder(context)
            .data(url)
            .addHeader(TachiSource.ROUTE_HEADER, manga.sourceId)
            .addHeader(TachiSource.COVER_HEADER, "1")
            .build()
    }
}

@Composable
fun MangaCard(
    manga: Manga,
    badge: String? = null,
    onContinue: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = rememberCoverRequest(manga),
                contentDescription = manga.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (badge != null) {
                Text(
                    badge,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (onContinue != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.92f))
                        .clickable(onClick = onContinue),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Continuer",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            manga.title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
fun CenterMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

/** Adresse à ouvrir quand un site demande une vérification (message de CloudflareInterceptor), sinon null. */
fun verificationUrl(error: String?): String? =
    error?.takeIf { "vérification Cloudflare" in it }?.let { URL_REGEX.find(it)?.value }

/** Formate le résultat d'une actualisation de la bibliothèque (message + éventuelle URL Cloudflare). */
fun formatRefreshMessage(r: RefreshResult): Pair<String, String?> {
    val cfUrl = verificationUrl(r.firstError)
    val notes = buildList {
        if (r.failed > 0) add("${r.failed} échec(s)")
        if (r.missing > 0) add("${r.missing} série(s) sans source")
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
    return msg to cfUrl
}

/** Erreur en plein écran. Si le site demande une vérification, propose de l'ouvrir directement. */
@Composable
fun ErrorMessage(text: String, onRetry: () -> Unit, onOpenWeb: (String) -> Unit) {
    val url = verificationUrl(text)
    if (url == null) {
        CenterMessage(text, "Réessayer", onRetry)
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { onOpenWeb(url) }) { Text("Ouvrir le navigateur intégré") }
        TextButton(onClick = onRetry) { Text("Réessayer") }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/**
 * Construit la requête Coil d'une page : partagée à l'identique entre [PageImage] et le préchargement
 * pour garantir des hits 100 % mémoire sans redécodage.
 */
fun buildPageRequest(
    context: Context,
    url: String,
    headers: Map<String, String>,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
    attempt: Int = 0,
): ImageRequest = ImageRequest.Builder(context)
    .data(url)
    .apply {
        headers.forEach { (k, v) -> addHeader(k, v) }
        if (targetWidthPx > 0) {
            val h = if (targetHeightPx > 0) Dimension.Pixels(targetHeightPx) else Dimension.Undefined
            size(Size(Dimension.Pixels(targetWidthPx), h))
        }
        if (attempt > 0) {
            setParameter("attempt", attempt, memoryCacheKey = null)
            diskCachePolicy(CachePolicy.WRITE_ONLY)
            memoryCachePolicy(CachePolicy.WRITE_ONLY)
        }
    }
    // Réduit les grandes images à la taille demandée, mais n'agrandit jamais les petites : sans ça, le
    // préchargement fabriquait des images géantes, refusées ensuite par l'affichage.
    .scale(Scale.FIT)
    .precision(Precision.INEXACT)
    .crossfade(false)
    .build()

/**
 * Une page de scan sans sous-composition (recyclage fluide dans LazyColumn),
 * avec mémoire des proportions pour éviter tout saut au défilement.
 */
@Composable
fun PageImage(
    url: String,
    headers: Map<String, String>,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.FillWidth,
    placeholderHeight: Dp = 480.dp,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
    onOpenWeb: ((String) -> Unit)? = null,
) {
    var attempt by remember(url) { mutableIntStateOf(0) }
    // 0 = chargement, 1 = succès, 2 = erreur
    var loadState by remember(url, attempt) { mutableIntStateOf(0) }
    var errorMsg by remember(url, attempt) { mutableStateOf<String?>(null) }
    val isFillWidth = scale == ContentScale.FillWidth
    var knownRatio by remember(url, isFillWidth) { mutableStateOf(if (isFillWidth) PageSizes.get(url) else null) }
    val context = LocalContext.current
    val request = remember(url, headers, attempt, targetWidthPx, targetHeightPx) {
        buildPageRequest(context, url, headers, targetWidthPx, targetHeightPx, attempt)
    }

    val sizeMod = when {
        !isFillWidth -> Modifier.fillMaxSize()
        knownRatio != null -> Modifier.fillMaxWidth().aspectRatio(knownRatio!!)
        loadState == 1 -> Modifier.fillMaxWidth()
        else -> Modifier.fillMaxWidth().height(placeholderHeight)
    }

    Box(modifier.then(sizeMod), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = scale,
            modifier = if (!isFillWidth || knownRatio != null) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            onLoading = { loadState = 0 },
            onSuccess = { state ->
                loadState = 1
                errorMsg = null
                if (isFillWidth) {
                    val d = state.result.drawable
                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                        val r = (d.intrinsicWidth.toFloat() / d.intrinsicHeight).coerceIn(0.02f, 50f)
                        PageSizes.put(url, r)
                        knownRatio = r
                    }
                }
            },
            onError = { state ->
                loadState = 2
                errorMsg = state.result.throwable.message
            },
        )
        when (loadState) {
            0 -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
            2 -> Column(
                Modifier
                    .matchParentSize()
                    .clickable { attempt++ }
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val cfUrl = verificationUrl(errorMsg)
                if (cfUrl != null && onOpenWeb != null) {
                    Text(
                        "Vérification Cloudflare demandée",
                        textAlign = TextAlign.Center,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { onOpenWeb(cfUrl) }) { Text("Ouvrir le navigateur") }
                    TextButton(onClick = { attempt++ }) { Text("Réessayer") }
                } else {
                    Text(
                        "Image non chargée\nToucher pour réessayer",
                        textAlign = TextAlign.Center,
                        color = Color.White,
                    )
                }
            }
        }
    }
}
