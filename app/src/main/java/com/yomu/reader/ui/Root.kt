package com.yomu.reader.ui

import android.app.Activity
import android.net.Uri
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yomu.reader.data.AppRelease
import com.yomu.reader.data.AppUpdater
import com.yomu.reader.data.Prefs
import com.yomu.reader.data.splitKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val YomuColors = darkColorScheme(
    primary = Color(0xFFFF8A65),
    onPrimary = Color(0xFF2B0E00),
    primaryContainer = Color(0xFF5A2A18),
    onPrimaryContainer = Color(0xFFFFDBCF),
    secondary = Color(0xFFFFB74D),
    background = Color(0xFF121212),
    surface = Color(0xFF121212),
    surfaceVariant = Color(0xFF2A2A2A),
)

private val AmoledColors = YomuColors.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF0D0D0D),
    surfaceContainerLow = Color(0xFF050505),
    surfaceContainerHigh = Color(0xFF141414),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFC2471B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCF),
    onPrimaryContainer = Color(0xFF3A0B00),
    secondary = Color(0xFFB26A00),
)

@Composable
fun YomuTheme(content: @Composable () -> Unit) {
    val theme by Prefs.theme.collectAsState()
    val light = theme == "light"
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
        }
    }
    MaterialTheme(
        colorScheme = when (theme) {
            "light" -> LightColors
            "amoled" -> AmoledColors
            else -> YomuColors
        },
        content = content,
    )
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private fun mangaRoute(sourceId: String, mangaId: String) =
    "manga/${Uri.encode(sourceId)}/${Uri.encode(mangaId)}"

private fun readerRoute(sourceId: String, mangaId: String, chapterId: String) =
    "reader/${Uri.encode(sourceId)}/${Uri.encode(mangaId)}/${Uri.encode(chapterId)}"

private fun webRoute(url: String) = "web?url=${Uri.encode(url)}"

private fun NavHostController.openManga(key: String) {
    val (s, m) = splitKey(key)
    navigate(mangaRoute(s, m))
}

private fun NavHostController.openReader(key: String, chapterId: String) {
    val (s, m) = splitKey(key)
    navigate(readerRoute(s, m, chapterId))
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun YomuRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val tabs = remember {
        listOf(
            Tab("library", "Biblio", Icons.Default.Favorite),
            Tab("activity", "Suivi", YomuIcons.History),
            Tab("sources", "Explorer", Icons.Default.Search),
            Tab("tachi", "Extensions", YomuIcons.Extension),
            Tab("more", "Réglages", Icons.Default.Settings),
        )
    }

    // Vérification différée de mise à jour (au plus toutes les 6 h) pour ne pas ralentir l'ouverture.
    var release by remember { mutableStateOf<AppRelease?>(null) }
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (now - Prefs.lastAppUpdateCheck > 6 * 3600_000L) {
            delay(2_000L)
            Prefs.lastAppUpdateCheck = System.currentTimeMillis()
            try {
                release = AppUpdater.check()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
        }
    }
    release?.let { AppUpdateDialog(it, onDismiss = { release = null }) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { if (route != tab.route) nav.switchTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "library",
            modifier = Modifier.padding(padding),
        ) {
            composable("library") {
                LibraryScreen(
                    onOpen = { m -> nav.navigate(mangaRoute(m.sourceId, m.id)) },
                    onRead = { key, chapterId -> nav.openReader(key, chapterId) },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
            composable("activity") {
                ActivityScreen(
                    onOpenManga = { key -> nav.openManga(key) },
                    onRead = { key, chapterId -> nav.openReader(key, chapterId) },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
            composable("sources") {
                SourcesScreen(
                    onOpen = { s -> nav.navigate("browse/${Uri.encode(s.id)}") },
                    onGlobalSearch = { q -> nav.navigate("search/${Uri.encode(q)}") },
                    onOpenTachi = { nav.switchTab("tachi") },
                )
            }
            composable("tachi") { TachiScreen() }
            composable("more") { MoreScreen() }
            composable(
                "web?url={url}",
                arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" }),
            ) { entry ->
                WebViewScreen(
                    initialUrl = entry.arguments?.getString("url").orEmpty(),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("search/{query}") { entry ->
                GlobalSearchScreen(
                    query = entry.arguments?.getString("query").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpen = { m -> nav.navigate(mangaRoute(m.sourceId, m.id)) },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
            composable("browse/{sourceId}") { entry ->
                BrowseScreen(
                    sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpen = { m -> nav.navigate(mangaRoute(m.sourceId, m.id)) },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
            composable("manga/{sourceId}/{mangaId}") { entry ->
                val sourceId = entry.arguments?.getString("sourceId").orEmpty()
                val mangaId = entry.arguments?.getString("mangaId").orEmpty()
                DetailsScreen(
                    sourceId = sourceId,
                    mangaId = mangaId,
                    onBack = { nav.popBackStack() },
                    onRead = { chapterId -> nav.navigate(readerRoute(sourceId, mangaId, chapterId)) },
                    onOpenManga = { key ->
                        nav.popBackStack()
                        nav.openManga(key)
                    },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
            composable("reader/{sourceId}/{mangaId}/{chapterId}") { entry ->
                ReaderScreen(
                    sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                    mangaId = entry.arguments?.getString("mangaId").orEmpty(),
                    initialChapterId = entry.arguments?.getString("chapterId").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpenWeb = { url -> nav.navigate(webRoute(url)) },
                )
            }
        }
    }
}
