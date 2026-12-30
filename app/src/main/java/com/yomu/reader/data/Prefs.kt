package com.yomu.reader.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

enum class ReaderMode(val label: String) {
    WEBTOON("Webtoon (haut → bas)"),
    PAGED_RTL("Manga (droite → gauche)"),
    PAGED_LTR("Pages (gauche → droite)"),
}

enum class LibrarySort(val label: String) {
    LAST_UPDATE("Dernière sortie"),
    LAST_READ("Dernière lecture"),
    UNREAD("Non lus"),
    TITLE("Titre"),
    ADDED("Date d'ajout"),
}

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("yomu", Context.MODE_PRIVATE)
        theme.value = sp.getString("theme", "dark") ?: "dark"
    }

    var defaultMode: ReaderMode
        get() = ReaderMode.entries.firstOrNull { it.name == sp.getString("mode", null) } ?: ReaderMode.WEBTOON
        set(value) { sp.edit().putString("mode", value.name).apply() }

    fun modeFor(key: String): ReaderMode =
        ReaderMode.entries.firstOrNull { it.name == sp.getString("mode_$key", null) } ?: defaultMode

    fun setModeFor(key: String, mode: ReaderMode) {
        sp.edit().putString("mode_$key", mode.name).apply()
    }

    var librarySort: LibrarySort
        get() = LibrarySort.entries.firstOrNull { it.name == sp.getString("lib_sort", null) } ?: LibrarySort.UNREAD
        set(value) { sp.edit().putString("lib_sort", value.name).apply() }

    var filterUnread: Boolean
        get() = sp.getBoolean("filter_unread", false)
        set(value) { sp.edit().putBoolean("filter_unread", value).apply() }

    /** Thème : "dark", "amoled" ou "light". */
    val theme = MutableStateFlow("dark")

    fun setTheme(value: String) {
        theme.value = value
        sp.edit().putString("theme", value).apply()
    }

    /** Webtoon : passe tout seul au chapitre suivant en bas de page. */
    var continuousWebtoon: Boolean
        get() = sp.getBoolean("continuous_webtoon", true)
        set(value) { sp.edit().putBoolean("continuous_webtoon", value).apply() }

    /** Ignore les séries terminées ou annulées lors de l'actualisation (économise batterie et requêtes). */
    var skipCompletedOnRefresh: Boolean
        get() = sp.getBoolean("skip_completed_refresh", true)
        set(value) { sp.edit().putBoolean("skip_completed_refresh", value).apply() }

    var lastAppUpdateCheck: Long
        get() = sp.getLong("last_app_check", 0L)
        set(value) { sp.edit().putLong("last_app_check", value).apply() }
}
