package com.yomu.reader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.yomu.reader.BuildConfig
import com.yomu.reader.data.AppRelease
import com.yomu.reader.data.AppUpdater
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.Library
import com.yomu.reader.data.Prefs
import com.yomu.reader.data.ReaderMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalCoilApi::class)
@Composable
fun MoreScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var theme by remember { mutableStateOf(Prefs.theme.value) }
    var mode by remember { mutableStateOf(Prefs.defaultMode) }
    var continuous by remember { mutableStateOf(Prefs.continuousWebtoon) }
    var skipCompleted by remember { mutableStateOf(Prefs.skipCompletedOnRefresh) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<AppRelease?>(null) }
    var showLog by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Long)
            message = null
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val text = Library.exportJson()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                        ?: throw IllegalStateException("impossible d'ouvrir le fichier")
                }
                "Sauvegarde exportée"
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                "Échec de l'export : ${e.message}"
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            message = try {
                val n = withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                        ?: throw IllegalStateException("fichier illisible")
                    Library.importJson(text)
                }
                "Sauvegarde restaurée ($n série(s) ajoutée(s))"
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                "Échec de la restauration : ${e.message}"
            }
        }
    }

    if (showLog) {
        val log = remember { CrashLog.read() }
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Journal des erreurs") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        log.ifEmpty { "Aucune erreur enregistrée" },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = log.isNotEmpty(), onClick = {
                    clipboard.setText(AnnotatedString(log))
                    message = "Journal copié"
                    showLog = false
                }) { Text("Copier") }
            },
            dismissButton = {
                Row {
                    if (log.isNotEmpty()) {
                        TextButton(onClick = {
                            CrashLog.clear()
                            showLog = false
                        }) { Text("Effacer") }
                    }
                    TextButton(onClick = { showLog = false }) { Text("Fermer") }
                }
            },
        )
    }

    release?.let { AppUpdateDialog(it, onDismiss = { release = null }) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Réglages") }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SectionTitle("Apparence")
            listOf("dark" to "Sombre", "amoled" to "Noir pur (AMOLED)", "light" to "Clair").forEach { (value, label) ->
                ListItem(
                    headlineContent = { Text(label) },
                    leadingContent = { RadioButton(selected = theme == value, onClick = null) },
                    modifier = Modifier.clickable {
                        theme = value
                        Prefs.setTheme(value)
                    },
                )
            }

            SectionTitle("Lecteur")
            ListItem(
                headlineContent = { Text("Webtoon : lecture en continu") },
                supportingContent = { Text("Enchaîne tout seul sur le chapitre suivant en bas de page") },
                trailingContent = { Switch(checked = continuous, onCheckedChange = null) },
                modifier = Modifier.clickable {
                    continuous = !continuous
                    Prefs.continuousWebtoon = continuous
                },
            )
            ReaderMode.entries.forEach { m ->
                ListItem(
                    headlineContent = { Text(m.label) },
                    leadingContent = { RadioButton(selected = m == mode, onClick = null) },
                    modifier = Modifier.clickable {
                        mode = m
                        Prefs.defaultMode = m
                    },
                )
            }

            SectionTitle("Bibliothèque")
            ListItem(
                headlineContent = { Text("Ignorer les séries terminées") },
                supportingContent = { Text("Ne vérifie pas les séries terminées ou annulées lors de l'actualisation") },
                trailingContent = { Switch(checked = skipCompleted, onCheckedChange = null) },
                modifier = Modifier.clickable {
                    skipCompleted = !skipCompleted
                    Prefs.skipCompletedOnRefresh = skipCompleted
                },
            )
            ListItem(
                headlineContent = { Text("Exporter une sauvegarde") },
                supportingContent = { Text("Bibliothèque, chapitres lus et historique (.json)") },
                modifier = Modifier.clickable {
                    exportLauncher.launch("yomu-sauvegarde-${LocalDate.now()}.json")
                },
            )
            ListItem(
                headlineContent = { Text("Restaurer une sauvegarde") },
                supportingContent = { Text("Fusionne avec ta bibliothèque actuelle") },
                modifier = Modifier.clickable { importLauncher.launch(arrayOf("application/json", "*/*")) },
            )

            SectionTitle("Stockage")
            ListItem(
                headlineContent = { Text("Vider le cache des images") },
                supportingContent = { Text("Libère l'espace disque des pages en cache (200 Mo max)") },
                modifier = Modifier.clickable {
                    scope.launch {
                        withContext(Dispatchers.IO) { context.imageLoader.diskCache?.clear() }
                        context.imageLoader.memoryCache?.clear()
                        message = "Cache des images vidé"
                    }
                },
            )

            SectionTitle("Application")
            ListItem(
                leadingContent = { Icon(YomuIcons.SystemUpdate, contentDescription = null) },
                headlineContent = { Text("Mettre à jour l'appli") },
                supportingContent = {
                    Text(if (checking) "Vérification…" else "Version installée : ${BuildConfig.VERSION_NAME}")
                },
                modifier = Modifier.clickable(enabled = !checking) {
                    scope.launch {
                        checking = true
                        try {
                            val r = AppUpdater.check()
                            if (r != null) release = r else message = "Tu as déjà la dernière version"
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            message = "Impossible de vérifier : ${e.message}"
                        } finally {
                            checking = false
                        }
                    }
                },
            )
            ListItem(
                headlineContent = { Text("Journal des erreurs") },
                supportingContent = { Text("Utile pour déboguer si une extension ou un chapitre échoue") },
                modifier = Modifier.clickable { showLog = true },
            )
            ListItem(
                headlineContent = { Text("Yomu ${BuildConfig.VERSION_NAME}") },
                supportingContent = { Text("github.com/${AppUpdater.REPO}") },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}
