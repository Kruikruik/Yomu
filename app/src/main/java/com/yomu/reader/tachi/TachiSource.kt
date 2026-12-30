package com.yomu.reader.tachi

import com.yomu.reader.model.Chapter
import com.yomu.reader.model.Manga
import com.yomu.reader.model.MangasPage
import com.yomu.reader.source.Source
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import eu.kanade.tachiyomi.source.model.MangasPage as TachiMangasPage

/**
 * Adapte une source d'extension Tachiyomi/Mihon à l'interface [Source] de Yomu.
 * Identifiants : l'URL relative de la série / du chapitre, comme dans Mihon.
 */
class TachiSource(val tachi: CatalogueSource, val pkgName: String, memoDir: File) : Source {
    override val id: String = sourceIdOf(tachi.id)
    override val name: String = tachi.name
    override val lang: String = tachi.lang

    private val http: HttpSource? = tachi as? HttpSource
    internal val isHttp: Boolean get() = http != null

    /**
     * Les images passent par le client de l'extension (en-têtes, intercepteurs, déchiffrement…).
     * L'en-tête [ROUTE_HEADER] dit à [TachiImageInterceptor] quelle source utiliser.
     */
    override val imageHeaders: Map<String, String> get() = mapOf(ROUTE_HEADER to id)

    private val memo = TachiMemo(File(memoDir, "$id.json"))

    /** Une extension peut refuser deux mises à jour simultanées de la même série. */
    private val updateLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * URL renvoyée au lecteur → page d'origine (pour imageRequest / getImageUrl).
     * Doit rester bien plus grand qu'un chapitre : une page oubliée ne peut plus être chargée.
     */
    private val pagesByUrl = object : LinkedHashMap<String, Page>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Page>?) = size > 3000
    }

    // ------------------------------------------------------------------ catalogue

    override fun filters(): FilterList = runCatching { tachi.getFilterList() }.getOrElse { FilterList() }

    override suspend fun popular(page: Int): MangasPage = io { tachi.getPopularManga(page).toYomu() }

    override suspend fun latest(page: Int): MangasPage = io {
        if (tachi.supportsLatest) tachi.getLatestUpdates(page).toYomu() else tachi.getPopularManga(page).toYomu()
    }

    override suspend fun search(query: String, page: Int, filters: FilterList): MangasPage =
        io { tachi.getSearchManga(page, query, filters).toYomu() }

    // ------------------------------------------------------------------ fiche et chapitres

    override suspend fun details(mangaId: String): Manga = io {
        update(sManga(mangaId), fetchDetails = true).manga.toYomu(mangaId)
    }

    override suspend fun chapters(mangaId: String): List<Chapter> = io {
        val manga = sManga(mangaId)
        // Deux chapitres avec la même adresse feraient planter les listes, qui s'en servent de clé.
        update(manga, fetchDetails = false).chapters.distinctBy { it.url }.map { ch ->
            http?.prepareNewChapter(ch, manga)
            Chapter(
                id = ch.url,
                title = ch.name.ifBlank { "Chapitre" },
                number = ch.chapter_number.takeIf { it >= 0f },
                date = ch.date_upload.takeIf { it > 0L },
                scanlator = ch.scanlator?.ifBlank { null },
            )
        }
    }

    /** Demande la fiche ou les chapitres, et garde les « memo » que l'extension y attache. */
    private suspend fun update(manga: SManga, fetchDetails: Boolean): SMangaUpdate {
        val update = updateLocks.getOrPut(manga.url) { Mutex() }.withLock {
            tachi.getMangaUpdate(manga, emptyList(), fetchDetails = fetchDetails, fetchChapters = !fetchDetails)
        }
        memo.save(manga.url, update.manga.memo, update.chapters.associate { it.url to it.memo })
        return update
    }

    // ------------------------------------------------------------------ images

    override suspend fun pages(chapterId: String): List<String> = io {
        val chapter = SChapter.create().apply {
            url = chapterId
            name = ""
            this@TachiSource.memo.chapter(chapterId)?.let { memo = it }
        }
        val pages = tachi.getPageList(chapter)
        if (pages.isEmpty()) throw IOException("Aucune page renvoyée par l'extension")
        pages.mapNotNull { p ->
            // Sans imageUrl, on renvoie l'URL de la page : l'image sera résolue au moment de l'afficher.
            val raw = p.imageUrl?.takeIf { it.isNotBlank() } ?: p.url.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            // Même écriture que dans la requête OkHttp (espaces, accents…), sinon fetchImage() ne retrouve pas la page.
            val key = raw.toHttpUrlOrNull()?.toString() ?: raw
            synchronized(pagesByUrl) { pagesByUrl[key] = p }
            key
        }
    }

    /**
     * Télécharge une image de page avec le client et les règles de l'extension.
     * Ne lève que des IOException : dans un intercepteur, OkHttp relance toute autre erreur (par exemple
     * HttpException pour un 403 ou un 404) sur son propre thread, ce qui ferme l'appli.
     */
    internal fun fetchImage(url: String, outerCall: Call): Response {
        val source = http ?: throw IOException("Cette extension ne fournit pas d'images HTTP")
        val known = synchronized(pagesByUrl) { pagesByUrl[url] }
        val page = known ?: Page(0, "", url)
        return try {
            guard {
                runBlocking {
                    val job = coroutineContext[Job]!!
                    val onCancel: () -> Unit = { job.cancel() }
                    TachiImageInterceptor.withCancelHook(outerCall, onCancel) {
                        if (page.imageUrl.isNullOrBlank()) page.imageUrl = source.getImageUrl(page)
                        source.getImage(page)
                    }
                }
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            throw IOException(e.message ?: e.toString(), e)
        }
    }

    /**
     * Télécharge une couverture avec le client et les en-têtes de l'extension (sans déchiffrement de page).
     * Ne lève que des IOException pour la même raison que [fetchImage].
     */
    internal fun fetchCover(url: HttpUrl, outerCall: Call): Response {
        val source = http ?: throw IOException("Cette extension ne fournit pas d'images HTTP")
        return try {
            guard {
                val req = Request.Builder().url(url).headers(source.headers).build()
                val inner = source.client.newBuilder().cache(null).build().newCall(req)
                TachiImageInterceptor.withCancelHook(outerCall, inner::cancel) {
                    inner.execute()
                }
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            throw IOException(e.message ?: e.toString(), e)
        }
    }

    // ------------------------------------------------------------------ conversions

    private fun sManga(url: String) = SManga.create().apply {
        this.url = url
        title = ""
        this@TachiSource.memo.manga(url)?.let { memo = it }
    }

    private fun TachiMangasPage.toYomu() = MangasPage(
        mangas = mangas.distinctBy { it.url }.map {
            memo.see(it.url, it.memo)
            it.toYomu(it.url)
        },
        hasNextPage = hasNextPage,
    )

    private fun SManga.toYomu(mangaId: String): Manga {
        // Les champs d'un SManga non initialisé lèvent une exception : on lit prudemment.
        val t = runCatching { title }.getOrDefault("")
        return Manga(
            sourceId = id,
            id = mangaId,
            title = t.ifBlank { mangaId },
            cover = thumbnail_url?.ifBlank { null },
            author = listOfNotNull(author, artist).flatMap { it.split(',') }.map { it.trim() }
                .filter { it.isNotEmpty() }.distinct().joinToString(", ").ifBlank { null },
            description = description?.ifBlank { null },
            status = statusLabel(status),
            genres = getGenres().orEmpty(),
        )
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { guard { block() } }

    /** Une extension qui appelle une fonction absente de Yomu lève une « Error » : elle fermerait l'appli. */
    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: LinkageError) {
        throw IOException("Cette extension a besoin d'une fonction que Yomu n'a pas (${e.message})", e)
    }

    companion object {
        const val ROUTE_HEADER = "X-Yomu-Tachi-Source"
        const val COVER_HEADER = "X-Yomu-Tachi-Cover"
        fun sourceIdOf(tachiId: Long) = "tachi-$tachiId"

        fun statusLabel(status: Int): String? = when (status) {
            SManga.ONGOING -> "En cours"
            SManga.COMPLETED -> "Terminé"
            SManga.LICENSED -> "Licencié"
            SManga.PUBLISHING_FINISHED -> "Publication terminée"
            SManga.CANCELLED -> "Annulé"
            SManga.ON_HIATUS -> "En pause"
            else -> null
        }
    }
}

/**
 * Branché sur [com.yomu.reader.net.Http.client] : les images des sources Tachiyomi (lecteur et
 * couvertures) sont chargées par le client de l'extension, avec propagation des annulations.
 */
object TachiImageInterceptor : Interceptor {
    private val activeCancels = ConcurrentHashMap<Call, () -> Unit>()

    internal fun cancelInner(outerCall: Call) {
        activeCancels.remove(outerCall)?.invoke()
    }

    internal inline fun <T> withCancelHook(outerCall: Call, noinline onCancel: () -> Unit, block: () -> T): T {
        activeCancels[outerCall] = onCancel
        if (outerCall.isCanceled()) {
            activeCancels.remove(outerCall, onCancel)
            onCancel()
            throw IOException("Canceled")
        }
        return try {
            block()
        } finally {
            activeCancels.remove(outerCall, onCancel)
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val sourceId = request.header(TachiSource.ROUTE_HEADER) ?: return chain.proceed(request)
        if (chain.call().isCanceled()) throw IOException("Canceled")
        val isCover = request.header(TachiSource.COVER_HEADER) != null
        val source = TachiExtensions.tachiSource(sourceId)
        if (source == null || (isCover && !source.isHttp)) {
            return chain.proceed(
                request.newBuilder()
                    .removeHeader(TachiSource.ROUTE_HEADER)
                    .removeHeader(TachiSource.COVER_HEADER)
                    .build(),
            )
        }
        return if (isCover) {
            source.fetchCover(request.url, chain.call())
        } else {
            source.fetchImage(request.url.toString(), chain.call())
        }
    }
}
