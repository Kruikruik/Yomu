package com.yomu.reader.data

import android.util.LruCache
import com.yomu.reader.model.Chapter
import com.yomu.reader.model.Manga

/** Cache mémoire borné des séries vues pendant la session (évite l'accumulation en RAM). */
object MangaCache {
    private val cache = LruCache<String, Manga>(400)
    fun put(manga: Manga) { cache.put(manga.key, manga) }
    fun get(key: String): Manga? = cache.get(key)

    /** Fiches complètes déjà téléchargées pendant la session, même si la source n'a pas de description. */
    private val detailed = LruCache<String, Boolean>(400)
    fun markDetailed(key: String) { detailed.put(key, true) }
    fun isDetailed(key: String): Boolean = detailed.get(key) == true
}

/** Cache mémoire borné des listes de chapitres consultées hors bibliothèque. */
object ChapterCache {
    private val cache = LruCache<String, List<Chapter>>(80)
    fun put(key: String, chapters: List<Chapter>) { cache.put(key, chapters) }
    fun get(key: String): List<Chapter>? = cache.get(key)
}

/** Proportions des pages déjà vues : évite que le lecteur « saute » quand on remonte. */
object PageSizes {
    private val cache = LruCache<String, Float>(1500)
    fun get(url: String): Float? = cache.get(url)
    fun put(url: String, ratio: Float) { if (ratio > 0f) cache.put(url, ratio) }
}
