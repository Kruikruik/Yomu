package com.yomu.reader.tachi

import com.yomu.reader.data.CrashLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Données que l'extension attache à une série ou à un chapitre (champ « memo ») et qu'elle veut
 * retrouver plus tard : sans elles, certaines ne savent plus ouvrir un chapitre.
 * Un fichier par source, à part de la bibliothèque.
 */
internal class TachiMemo(private val file: File) {
    private val mangas = HashMap<String, JsonObject>()
    private val chapters = HashMap<String, JsonObject>()
    private var loaded = false

    /** Séries vues dans le catalogue : gardées en mémoire seulement, tant qu'elles ne sont pas ouvertes. */
    private val seen = object : LinkedHashMap<String, JsonObject>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JsonObject>?) = size > 200
    }

    @Synchronized
    fun manga(url: String): JsonObject? {
        load()
        return seen[url] ?: mangas[url]
    }

    @Synchronized
    fun chapter(url: String): JsonObject? {
        load()
        return chapters[url]
    }

    @Synchronized
    fun see(url: String, memo: JsonObject) {
        if (memo.isNotEmpty()) seen[url] = memo
    }

    @Synchronized
    fun save(mangaUrl: String, mangaMemo: JsonObject, chapterMemos: Map<String, JsonObject>) {
        load()
        var changed = false
        if (mangaMemo.isNotEmpty()) {
            seen.remove(mangaUrl)
            changed = mangas.put(mangaUrl, mangaMemo) != mangaMemo
        }
        chapterMemos.forEach { (url, memo) ->
            if (memo.isNotEmpty() && chapters.put(url, memo) != memo) changed = true
        }
        if (changed) write()
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        runCatching {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            root["mangas"]?.jsonObject?.forEach { (url, memo) -> mangas[url] = memo.jsonObject }
            root["chapters"]?.jsonObject?.forEach { (url, memo) -> chapters[url] = memo.jsonObject }
        }.onFailure { CrashLog.record("TachiMemo.load", it) }
    }

    private fun write() {
        runCatching {
            file.parentFile?.mkdirs()
            val text = JsonObject(mapOf("mangas" to JsonObject(mangas), "chapters" to JsonObject(chapters))).toString()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                tmp.delete()
            }
        }.onFailure { CrashLog.record("TachiMemo.write", it) }
    }
}
