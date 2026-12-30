package com.yomu.reader.data

import android.content.Context
import androidx.compose.runtime.Immutable
import com.yomu.reader.model.Chapter
import com.yomu.reader.model.Manga
import com.yomu.reader.source.SourceManager
import com.yomu.reader.tachi.TachiExtensions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@Immutable
data class LibraryEntry(
    val manga: Manga,
    val addedAt: Long,
    val unread: Int = 0,
)

@Immutable
data class Progress(
    val read: Set<String> = emptySet(),
    val lastChapterId: String? = null,
    val lastPage: Int = 0,
    val lastReadAt: Long = 0L,
)

@Immutable
data class UpdateItem(
    val mangaKey: String,
    val chapterId: String,
    val chapterTitle: String,
    val foundAt: Long,
)

data class RefreshResult(
    val added: Int,
    val failed: Int = 0,
    val missing: Int = 0,
    val firstError: String? = null,
)

fun splitKey(key: String): Pair<String, String> = key.substringBefore("::") to key.substringAfter("::")

/**
 * Bibliothèque, progression de lecture et historique.
 * Sauvegardé dans library.json ; les listes de chapitres des séries suivies dans chapters.json.
 */
object Library {
    private const val MAX_UPDATES = 200
    private val FINISHED_STATUSES = setOf("Terminé", "Publication terminée", "Annulé")

    fun isFinishedStatus(status: String?): Boolean = status in FINISHED_STATUSES

    private lateinit var file: File
    private lateinit var chaptersFile: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null
    private var chaptersSaveJob: Job? = null

    /** Chargement de chapters.json : à attendre avant de comparer ou de réécrire les chapitres. */
    private var chaptersLoadJob: Job? = null
    private val writeLock = Any()
    private val saveLock = Any()
    private val chaptersLock = Any()
    private val refreshMutex = Mutex()

    /** Chapitres modifiés pendant une vérification : écrits en une fois à la fin. */
    @Volatile
    private var chaptersPending = false
    @Volatile
    private var dirty = false
    @Volatile
    private var chaptersDirty = false

    private val _entries = MutableStateFlow<List<LibraryEntry>>(emptyList())
    val entries: StateFlow<List<LibraryEntry>> = _entries.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()

    /** Nouveaux chapitres détectés lors des vérifications (borné à [MAX_UPDATES]). */
    private val _updates = MutableStateFlow<List<UpdateItem>>(emptyList())
    val updates: StateFlow<List<UpdateItem>> = _updates.asStateFlow()

    /** Infos des séries lues hors bibliothèque, pour l'historique. */
    private val _mangas = MutableStateFlow<Map<String, Manga>>(emptyMap())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _chaptersLoaded = MutableStateFlow(false)
    val chaptersLoaded: StateFlow<Boolean> = _chaptersLoaded.asStateFlow()

    /** Toutes les séries, sans limite : sert à repérer les nouveaux chapitres et à écrire chapters.json. */
    private val storedChapters = ConcurrentHashMap<String, List<Chapter>>()

    /** Index des séries par clé, reconstruit à chaque modification : get/contains en O(1). */
    private val index = AtomicReference<Map<String, LibraryEntry>>(emptyMap())
    private val entriesLock = Any()

    fun init(context: Context) {
        file = File(context.filesDir, "library.json")
        chaptersFile = File(context.filesDir, "chapters.json")
        // Chargé tout de suite, exprès : une sauvegarde ou un ajout fait avant la fin du chargement
        // écraserait la bibliothèque.
        if (file.exists()) {
            runCatching { load(JSONObject(file.readText())) }
                .onFailure { CrashLog.record("Library.init", it) }
        }
        // Le gros fichier des chapitres se charge en arrière-plan : démarrage plus rapide.
        chaptersLoadJob = scope.launch {
            try {
                if (chaptersFile.exists()) {
                    runCatching { loadChapters(JSONObject(chaptersFile.readText())) }
                        .onFailure { CrashLog.record("Library.loadChapters", it) }
                }
            } finally {
                _chaptersLoaded.value = true
            }
        }
    }

    // ------------------------------------------------------------ lecture

    private fun updateEntries(transform: (List<LibraryEntry>) -> List<LibraryEntry>) {
        synchronized(entriesLock) {
            val next = transform(_entries.value)
            index.set(next.associateBy { it.manga.key })
            _entries.value = next
        }
    }

    fun get(key: String): LibraryEntry? = index.get()[key]

    fun contains(key: String): Boolean = index.get().containsKey(key)

    fun mangaFor(key: String): Manga? = get(key)?.manga ?: _mangas.value[key] ?: MangaCache.get(key)

    fun chaptersFor(key: String): List<Chapter>? = storedChapters[key] ?: ChapterCache.get(key)

    /** Date (ms) du chapitre le plus récent connu pour cette série, ou 0. */
    fun latestChapterDate(key: String): Long =
        storedChapters[key]?.maxOfOrNull { it.date ?: 0L } ?: 0L

    /** Chapitre à ouvrir avec « Continuer ». La liste va du plus récent au plus ancien. */
    fun resumeChapter(key: String, list: List<Chapter>? = chaptersFor(key)): Chapter? {
        if (list.isNullOrEmpty()) return null
        val p = _progress.value[key] ?: Progress()
        val idx = list.indexOfFirst { it.id == p.lastChapterId }
        if (idx >= 0) {
            if (list[idx].id !in p.read) return list[idx]
            if (idx > 0) return list[idx - 1]
            return list[idx]
        }
        return list.lastOrNull { it.id !in p.read } ?: list.first()
    }

    // ------------------------------------------------------- bibliothèque

    fun toggle(manga: Manga, chapters: List<Chapter>?) {
        if (contains(manga.key)) {
            rememberManga(manga) // la série reste dans l'historique
            updateEntries { list -> list.filterNot { it.manga.key == manga.key } }
            storedChapters.remove(manga.key)?.let { ChapterCache.put(manga.key, it) } // pour « Continuer » dans l'historique
            _updates.update { list -> list.filterNot { it.mangaKey == manga.key } }
        } else {
            updateEntries { list -> list + LibraryEntry(manga, System.currentTimeMillis()) }
            if (chapters != null) {
                storedChapters[manga.key] = chapters
            }
            recomputeUnread(manga.key)
        }
        saveChapters()
        save()
    }

    fun updateManga(manga: Manga) {
        MangaCache.put(manga)
        if (_mangas.value.containsKey(manga.key)) rememberManga(manga)
        if (!contains(manga.key)) return
        val current = get(manga.key)?.manga
        if (current == manga) return
        updateEntries { list -> list.map { if (it.manga.key == manga.key) it.copy(manga = manga) else it } }
        save()
    }

    private fun rememberManga(manga: Manga) {
        _mangas.update { if (it[manga.key] == manga) it else it + (manga.key to manga) }
    }

    /** Enregistre une nouvelle liste de chapitres. Renvoie le nombre de nouveaux chapitres. */
    fun updateChapters(key: String, chapters: List<Chapter>): Int {
        if (!contains(key)) {
            ChapterCache.put(key, chapters)
            return 0
        }
        val previous = storedChapters[key]
        // Panne du site : garder l'ancienne liste, sinon tout reviendrait comme « nouveau » la fois d'après.
        if (chapters.isEmpty() && !previous.isNullOrEmpty()) return 0
        storedChapters[key] = chapters
        var fresh = 0
        if (previous != null) {
            val old = previous.mapTo(HashSet(previous.size * 2)) { it.id }
            val freshChapters = chapters.filter { it.id !in old }
            fresh = freshChapters.size
            if (freshChapters.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val addedItems = freshChapters.map { UpdateItem(key, it.id, it.title, now) }
                _updates.update { current ->
                    (addedItems + current).distinctBy { it.mangaKey to it.chapterId }.take(MAX_UPDATES)
                }
            }
        }
        val unreadChanged = recomputeUnread(key)
        if (previous != chapters) {
            // chapters.json contient toutes les séries : le réécrire après chacune coûte cher.
            if (_refreshing.value) chaptersPending = true else saveChapters()
        }
        if (fresh > 0 || unreadChanged) save()
        return fresh
    }

    private fun recomputeUnread(key: String): Boolean {
        val chapters = storedChapters[key] ?: ChapterCache.get(key) ?: return false
        val read = _progress.value[key]?.read ?: emptySet()
        val unread = chapters.count { it.id !in read }
        if (get(key)?.unread == unread) return false
        updateEntries { list -> list.map { if (it.manga.key == key) it.copy(unread = unread) else it } }
        return true
    }

    /** Vérification lancée depuis un écran : elle va au bout même si on change d'écran entre-temps. */
    suspend fun refreshFromScreen(): RefreshResult = scope.async { refreshAll() }.await()

    suspend fun refreshAll(): RefreshResult = refreshMutex.withLock {
        _refreshing.value = true
        val total = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val missing = AtomicInteger(0)
        val firstError = AtomicReference<String?>(null)
        try {
            chaptersLoadJob?.join() // sans les anciennes listes, les nouveaux chapitres passeraient inaperçus
            TachiExtensions.awaitLoaded()
            val targets = if (Prefs.skipCompletedOnRefresh) {
                _entries.value.filterNot { isFinishedStatus(it.manga.status) }
            } else {
                _entries.value
            }
            coroutineScope {
                targets.groupBy { it.manga.sourceId }.map { (sourceId, list) ->
                    async {
                        val source = SourceManager.get(sourceId)
                        if (source == null) {
                            missing.addAndGet(list.size)
                            return@async
                        }
                        var sourceFailures = 0
                        var firstSourceError: Throwable? = null
                        for (entry in list) {
                            try {
                                val n = updateChapters(entry.manga.key, source.chapters(entry.manga.id))
                                if (n > 0) total.addAndGet(n)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                failed.incrementAndGet()
                                sourceFailures++
                                if (firstSourceError == null) firstSourceError = e
                                val msg = e.message ?: e.toString()
                                if ("vérification Cloudflare" in msg) {
                                    firstError.set(msg)
                                } else {
                                    firstError.compareAndSet(null, msg)
                                }
                            }
                            delay(200L) // reste gentil avec les sites
                        }
                        // Une seule entrée par source en échec pour ne pas saturer le journal de 64 Ko.
                        firstSourceError?.let { CrashLog.record("Library.refresh ${source.name} ($sourceFailures échec(s))", it) }
                    }
                }.awaitAll()
            }
        } finally {
            _refreshing.value = false
            if (chaptersPending) {
                chaptersPending = false
                saveChapters()
            }
        }
        RefreshResult(total.get(), failed.get(), missing.get(), firstError.get())
    }

    // ---------------------------------------------------------- lecture

    fun setRead(key: String, chapterIds: Collection<String>, read: Boolean) {
        val ids = chapterIds.toSet()
        _progress.update { map ->
            val p = map[key] ?: Progress()
            map + (key to p.copy(read = if (read) p.read + ids else p.read - ids))
        }
        recomputeUnread(key)
        save()
    }

    fun saveProgress(key: String, chapterId: String, page: Int, total: Int) {
        val finished = total > 0 && page >= total - 1
        val cur = _progress.value[key]
        if (!contains(key)) mangaFor(key)?.let { rememberManga(it) }
        // lastReadAt = 0 : série retirée de l'historique, elle doit y revenir dès qu'on la relit.
        if (cur != null && cur.lastReadAt > 0L && cur.lastChapterId == chapterId && cur.lastPage == page && (!finished || chapterId in cur.read)) {
            return
        }
        _progress.update { map ->
            val p = map[key] ?: Progress()
            map + (key to p.copy(
                lastChapterId = chapterId,
                lastPage = page,
                lastReadAt = System.currentTimeMillis(),
                read = if (finished) p.read + chapterId else p.read,
            ))
        }
        if (finished) {
            recomputeUnread(key)
            save(400L)
        } else {
            // Défilement en cours : espace les écritures disque pour économiser batterie et GC.
            save(2_500L)
        }
    }

    /** Numéro du dernier chapitre lu (sert aux changements de source). */
    private fun maxReadNumber(key: String): Float? {
        val read = _progress.value[key]?.read ?: return null
        return chaptersFor(key).orEmpty().filter { it.id in read }.mapNotNull { it.number }.maxOrNull()
    }

    /**
     * Change la source d'une série en gardant les chapitres lus (d'après leur numéro).
     */
    fun migrate(oldKey: String, manga: Manga, chapters: List<Chapter>) {
        val old = get(oldKey) ?: return
        val maxRead = maxReadNumber(oldKey)
        val oldProgress = _progress.value[oldKey]
        val readIds: Set<String> = if (maxRead == null) {
            emptySet()
        } else {
            chapters.filter { c -> val n = c.number; n != null && n <= maxRead }.mapTo(HashSet()) { it.id }
        }
        MangaCache.put(manga)
        storedChapters[manga.key] = chapters
        storedChapters.remove(oldKey)
        _updates.update { list -> list.filterNot { it.mangaKey == oldKey } }
        updateEntries { list ->
            list.filterNot { it.manga.key == oldKey || it.manga.key == manga.key } + old.copy(manga = manga)
        }
        val newest = chapters.firstOrNull { it.id in readIds }
        _progress.update { map ->
            val p = map[manga.key] ?: Progress()
            // L'ancienne source quitte l'historique, sinon la série y serait en double.
            val base = if (oldProgress == null) map else map + (oldKey to oldProgress.copy(lastReadAt = 0L))
            base + (manga.key to p.copy(
                read = p.read + readIds,
                lastChapterId = newest?.id ?: p.lastChapterId,
                lastReadAt = maxOf(p.lastReadAt, oldProgress?.lastReadAt ?: 0L),
            ))
        }
        recomputeUnread(manga.key)
        saveChapters()
        save()
    }

    // -------------------------------------------------------- historique

    /** Retire une série de l'historique, sans toucher aux chapitres lus. */
    fun removeFromHistory(key: String) {
        _progress.update { map ->
            val p = map[key] ?: return@update map
            map + (key to p.copy(lastReadAt = 0L))
        }
        save()
    }

    /** Vide l'historique, sans toucher aux chapitres lus. */
    fun clearHistory() {
        _progress.update { map -> map.mapValues { it.value.copy(lastReadAt = 0L) } }
        save()
    }

    /** Vide la liste des mises à jour détectées, sans toucher aux chapitres lus. */
    fun clearUpdates() {
        _updates.value = emptyList()
        save()
    }

    // ------------------------------------------------------- sauvegarde

    fun exportJson(): String = toJson().toString(2)

    /** Fusionne une sauvegarde avec les données actuelles. Renvoie le nombre de séries ajoutées. */
    fun importJson(text: String): Int {
        val json = JSONObject(text)
        val imported = parseEntries(json)
        var addedCount = 0
        updateEntries { current ->
            val existing = current.mapTo(HashSet(current.size * 2)) { it.manga.key }
            val added = imported.filter { it.manga.key !in existing }
            addedCount = added.size
            current + added
        }
        val importedProgress = parseProgress(json)
        _progress.update { map ->
            val out = map.toMutableMap()
            importedProgress.forEach { (k, p) ->
                val cur = out[k]
                out[k] = if (cur == null) p else cur.copy(
                    read = cur.read + p.read,
                    lastChapterId = if (p.lastReadAt > cur.lastReadAt) p.lastChapterId else cur.lastChapterId,
                    lastPage = if (p.lastReadAt > cur.lastReadAt) p.lastPage else cur.lastPage,
                    lastReadAt = maxOf(p.lastReadAt, cur.lastReadAt),
                )
            }
            out
        }
        _mangas.update { parseMangas(json) + it }
        val importedUpdates = parseUpdates(json)
        if (importedUpdates.isNotEmpty()) {
            _updates.update { cur ->
                (cur + importedUpdates)
                    .distinctBy { it.mangaKey to it.chapterId }
                    .sortedByDescending { it.foundAt }
                    .take(MAX_UPDATES)
            }
        }
        _entries.value.forEach { recomputeUnread(it.manga.key) }
        save()
        return addedCount
    }

    // ------------------------------------------------------- persistance

    /** [content] est calculé dans le verrou : une écriture ne peut pas être écrasée par une version plus ancienne. */
    private inline fun writeAtomic(target: File, content: () -> String) {
        synchronized(writeLock) {
            val text = content()
            val tmp = File(target.path + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
        }
    }

    private fun save(delayMs: Long = 400L) {
        if (!::file.isInitialized) return
        synchronized(saveLock) {
            dirty = true
            saveJob?.cancel()
            saveJob = scope.launch {
                delay(delayMs)
                writeLibraryIfDirty()
            }
        }
    }

    private fun writeLibraryIfDirty() {
        val shouldWrite = synchronized(saveLock) {
            if (dirty) {
                dirty = false
                true
            } else {
                false
            }
        }
        if (!shouldWrite) return
        runCatching { writeAtomic(file) { toJson().toString() } }
            .onFailure {
                synchronized(saveLock) { dirty = true }
                CrashLog.record("Library.save", it)
            }
    }

    /** Écrit immédiatement les changements en attente (appelé en quittant le lecteur ou l'appli). */
    fun flushSave() {
        if (::file.isInitialized) {
            val shouldWrite = synchronized(saveLock) {
                if (!dirty) return@synchronized false
                saveJob?.cancel()
                true
            }
            if (shouldWrite) {
                scope.launch { writeLibraryIfDirty() }
            }
        }
        if (::chaptersFile.isInitialized) {
            val shouldWriteChapters = synchronized(chaptersLock) {
                if (chaptersPending) {
                    chaptersPending = false
                    chaptersDirty = true
                }
                if (!chaptersDirty) return@synchronized false
                chaptersSaveJob?.cancel()
                true
            }
            if (shouldWriteChapters) {
                scope.launch { writeChaptersIfDirty() }
            }
        }
    }

    private fun saveChapters() {
        if (!::chaptersFile.isInitialized) return
        synchronized(chaptersLock) {
            chaptersDirty = true
            chaptersSaveJob?.cancel()
            chaptersSaveJob = scope.launch {
                delay(1000)
                writeChaptersIfDirty()
            }
        }
    }

    private suspend fun writeChaptersIfDirty() {
        chaptersLoadJob?.join()
        val shouldWrite = synchronized(chaptersLock) {
            if (chaptersDirty) {
                chaptersDirty = false
                true
            } else {
                false
            }
        }
        if (!shouldWrite) return
        runCatching {
            writeAtomic(chaptersFile) {
                val obj = JSONObject()
                val keys = index.get().keys
                storedChapters.forEach { (k, list) ->
                    if (k in keys) {
                        val arr = JSONArray()
                        list.forEach { arr.put(chapterToJson(it)) }
                        obj.put(k, arr)
                    }
                }
                obj.toString()
            }
        }.onFailure {
            synchronized(chaptersLock) { chaptersDirty = true }
            CrashLog.record("Library.saveChapters", it)
        }
    }

    private fun toJson(): JSONObject {
        val entriesArr = JSONArray()
        _entries.value.forEach { e ->
            entriesArr.put(JSONObject().apply {
                put("manga", mangaToJson(e.manga))
                put("addedAt", e.addedAt)
                put("unread", e.unread)
            })
        }
        val progressObj = JSONObject()
        _progress.value.forEach { (key, p) ->
            progressObj.put(key, JSONObject().apply {
                put("read", JSONArray(p.read.toList()))
                put("lastChapterId", p.lastChapterId)
                put("lastPage", p.lastPage)
                put("lastReadAt", p.lastReadAt)
            })
        }
        // Seulement les séries de l'historique hors bibliothèque : les autres sont déjà dans « entries ».
        val mangasObj = JSONObject()
        _mangas.value.forEach { (key, m) ->
            if (!contains(key) && (_progress.value[key]?.lastReadAt ?: 0L) > 0L) mangasObj.put(key, mangaToJson(m))
        }
        val updatesArr = JSONArray()
        _updates.value.forEach { u ->
            updatesArr.put(JSONObject().apply {
                put("mangaKey", u.mangaKey)
                put("chapterId", u.chapterId)
                put("chapterTitle", u.chapterTitle)
                put("foundAt", u.foundAt)
            })
        }
        return JSONObject().apply {
            put("version", 2)
            put("entries", entriesArr)
            put("progress", progressObj)
            put("mangas", mangasObj)
            put("updates", updatesArr)
        }
    }

    private fun load(json: JSONObject) {
        synchronized(entriesLock) {
            val parsed = parseEntries(json)
            index.set(parsed.associateBy { it.manga.key })
            _entries.value = parsed
        }
        _progress.value = parseProgress(json)
        _mangas.value = parseMangas(json)
        _updates.value = parseUpdates(json)
    }

    private fun parseEntries(json: JSONObject): List<LibraryEntry> {
        val out = mutableListOf<LibraryEntry>()
        val arr = json.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val manga = mangaFromJson(o.optJSONObject("manga") ?: continue) ?: continue
            out += LibraryEntry(
                manga = manga,
                addedAt = o.optLong("addedAt"),
                unread = o.optInt("unread"),
            )
        }
        return out.distinctBy { it.manga.key }
    }

    private fun parseProgress(json: JSONObject): Map<String, Progress> {
        val out = mutableMapOf<String, Progress>()
        val pObj = json.optJSONObject("progress") ?: return out
        val keys = pObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val o = pObj.optJSONObject(key) ?: continue
            val readArr = o.optJSONArray("read") ?: JSONArray()
            val read = HashSet<String>(readArr.length() * 2).apply {
                for (i in 0 until readArr.length()) add(readArr.getString(i))
            }
            out[key] = Progress(read, o.str("lastChapterId"), o.optInt("lastPage"), o.optLong("lastReadAt"))
        }
        return out
    }

    private fun parseMangas(json: JSONObject): Map<String, Manga> {
        val out = mutableMapOf<String, Manga>()
        val obj = json.optJSONObject("mangas") ?: return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            mangaFromJson(obj.optJSONObject(key) ?: continue)?.let { out[key] = it }
        }
        return out
    }

    private fun parseUpdates(json: JSONObject): List<UpdateItem> {
        val arr = json.optJSONArray("updates") ?: return emptyList()
        val out = ArrayList<UpdateItem>(minOf(arr.length(), MAX_UPDATES))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mangaKey = o.str("mangaKey") ?: continue
            val chapterId = o.str("chapterId") ?: continue
            out += UpdateItem(
                mangaKey = mangaKey,
                chapterId = chapterId,
                chapterTitle = o.str("chapterTitle") ?: "Chapitre",
                foundAt = o.optLong("foundAt"),
            )
        }
        return out.distinctBy { it.mangaKey to it.chapterId }.take(MAX_UPDATES)
    }

    private fun loadChapters(json: JSONObject) {
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val arr = json.optJSONArray(key) ?: continue
            storedChapters.putIfAbsent(key, (0 until arr.length()).mapNotNull { chapterFromJson(arr.getJSONObject(it)) }.distinctBy { it.id })
        }
    }

    private fun chapterToJson(c: Chapter) = JSONObject().apply {
        put("id", c.id)
        put("title", c.title)
        c.number?.let { put("number", it.toDouble()) }
        put("date", c.date)
        put("scanlator", c.scanlator)
    }

    private fun chapterFromJson(o: JSONObject): Chapter? {
        val id = o.str("id") ?: return null
        val num = o.optDouble("number", Double.NaN)
        return Chapter(
            id = id,
            title = o.str("title").orEmpty(),
            number = if (num.isNaN()) null else num.toFloat(),
            date = if (o.isNull("date")) null else o.optLong("date"),
            scanlator = o.str("scanlator"),
        )
    }

    private fun mangaToJson(m: Manga) = JSONObject().apply {
        put("sourceId", m.sourceId)
        put("id", m.id)
        put("title", m.title)
        put("cover", m.cover)
        put("author", m.author)
        put("description", m.description)
        put("status", m.status)
        put("genres", JSONArray(m.genres))
    }

    private fun mangaFromJson(o: JSONObject): Manga? {
        val sourceId = o.str("sourceId") ?: return null
        val id = o.str("id") ?: return null
        val genresArr = o.optJSONArray("genres") ?: JSONArray()
        return Manga(
            sourceId = sourceId,
            id = id,
            title = o.str("title") ?: "Sans titre",
            cover = o.str("cover"),
            author = o.str("author"),
            description = o.str("description"),
            status = o.str("status"),
            genres = (0 until genresArr.length()).map { genresArr.getString(it) },
        )
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).ifEmpty { null }
}
