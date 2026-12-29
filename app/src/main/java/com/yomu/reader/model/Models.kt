package com.yomu.reader.model

import androidx.compose.runtime.Immutable

@Immutable
data class Manga(
    val sourceId: String,
    val id: String,
    val title: String,
    val cover: String? = null,
    val author: String? = null,
    val description: String? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
) {
    val key: String get() = keyOf(sourceId, id)

    /**
     * Beaucoup d'extensions ne redonnent ni le titre ni la couverture dans la fiche (Mihon garde alors
     * ceux de la liste) : on complète avec ce qu'on savait déjà. Un titre égal à l'id = titre manquant.
     */
    fun completedWith(known: Manga?): Manga = if (known == null) this else copy(
        title = if (title == id) known.title else title,
        cover = cover ?: known.cover,
        author = author ?: known.author,
        description = description ?: known.description,
        status = status ?: known.status,
        genres = genres.ifEmpty { known.genres },
    )
}

fun keyOf(sourceId: String, mangaId: String): String = "$sourceId::$mangaId"

@Immutable
data class Chapter(
    val id: String,
    val title: String,
    val number: Float? = null,
    val date: Long? = null,
    val scanlator: String? = null,
)

@Immutable
data class MangasPage(val mangas: List<Manga>, val hasNextPage: Boolean)
