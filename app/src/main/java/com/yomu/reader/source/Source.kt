package com.yomu.reader.source

import eu.kanade.tachiyomi.source.model.FilterList
import com.yomu.reader.model.Chapter
import com.yomu.reader.model.Manga
import com.yomu.reader.model.MangasPage
import com.yomu.reader.tachi.TachiExtensions

/** Une source de lecture fournie par une extension Tachiyomi/Mihon. */
interface Source {
    /** Identifiant unique et stable (sert de clé dans la bibliothèque). */
    val id: String
    val name: String
    val lang: String

    /** En-têtes HTTP à envoyer avec chaque image (routage vers le client de l'extension). */
    val imageHeaders: Map<String, String> get() = emptyMap()

    /** Filtres propres à l'extension (vide si elle n'en propose pas). */
    fun filters(): FilterList = FilterList()

    suspend fun popular(page: Int): MangasPage
    suspend fun latest(page: Int): MangasPage
    suspend fun search(query: String, page: Int, filters: FilterList = filters()): MangasPage
    suspend fun details(mangaId: String): Manga

    /** Chapitres triés du plus récent au plus ancien. */
    suspend fun chapters(mangaId: String): List<Chapter>

    /** URLs des images d'un chapitre, dans l'ordre de lecture. */
    suspend fun pages(chapterId: String): List<String>
}

/** Seule langue proposée : Yomu ne montre que les sources et extensions en anglais. */
const val READING_LANG = "en"

object SourceManager {
    /** Sources en anglais installées par l'utilisateur, triées par nom. */
    val all: List<Source>
        get() = TachiExtensions.sources().distinctBy { it.id }.sortedBy { it.name.lowercase() }

    /** Cherche toutes langues confondues (non bloquant) pour qu'une série en bibliothèque reste lisible. */
    fun get(id: String): Source? = TachiExtensions.sourceById(id)
}

fun langName(code: String): String = when (code) {
    "fr" -> "Français"
    "en" -> "Anglais"
    else -> code.uppercase()
}
