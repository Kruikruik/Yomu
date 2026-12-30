package com.yomu.reader.tachi

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.pm.PackageInfoCompat
import com.yomu.reader.data.CrashLog
import com.yomu.reader.net.Http
import com.yomu.reader.source.READING_LANG
import com.yomu.reader.source.Source
import dalvik.system.DelegateLastClassLoader
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import eu.kanade.tachiyomi.source.Source as TachiApiSource

/** Un dépôt ajouté par l'utilisateur (formats « index.pb » et « index.min.json » de Tachiyomi/Mihon). */
@Immutable
data class TachiRepo(
    val baseUrl: String,
    val name: String,
    val website: String?,
    /** Empreinte SHA-256 de la clé qui signe les extensions du dépôt (null si le dépôt n'en publie pas). */
    val fingerprint: String?,
    /** Adresse de l'index au nouveau format (index.pb). null = ancien format, « index.min.json ». */
    val indexUrl: String? = null,
)

/** Une extension proposée par un dépôt. */
@Immutable
data class AvailableExtension(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: Double?,
    val lang: String,
    /** Propose au moins une source en anglais. */
    val english: Boolean,
    val nsfw: Boolean,
    val apkUrl: String,
    val iconUrl: String,
    val repo: TachiRepo,
    val sourceNames: List<String>,
)

/** Une extension installée dans Yomu. */
@Immutable
data class InstalledTachiExtension(
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val lang: String,
    val nsfw: Boolean,
    val signature: String?,
    val sources: List<TachiSource>,
    /** Raison pour laquelle l'extension ne fonctionne pas (null = chargée). */
    val error: String?,
) {
    /** Une extension multilingue crée une source par langue : on ne montre que l'anglais. */
    val englishSources: List<TachiSource> get() = sources.filter { it.lang == READING_LANG }
}

/** Résultat d'une installation. */
sealed interface InstallResult {
    data object Done : InstallResult
    /** Signature inconnue : l'utilisateur doit l'approuver, puis relancer l'installation. */
    data class NeedsTrust(val pkgName: String, val signature: String) : InstallResult
    data class Failed(val message: String) : InstallResult
}

/**
 * Dépôts et extensions Tachiyomi/Mihon (APK) : lecture des dépôts, installation privée
 * dans le dossier de l'appli, contrôle de signature et chargement du code des extensions.
 */
object TachiExtensions {
    private const val EXTENSION_FEATURE = "tachiyomi.extension"
    private const val METADATA_SOURCE_CLASS = "tachiyomi.extension.class"
    private const val METADATA_NSFW = "tachiyomi.extension.nsfw"
    private const val METADATA_NAME = "tachiyomix.name"
    private const val METADATA_EXTENSION_LIB = "tachiyomix.extensionLib"
    private const val METADATA_CONTENT_WARNING = "tachiyomix.contentWarning"

    private const val AVAILABLE_TTL_MS = 60 * 60_000L

    /** Versions de la bibliothèque d'extensions gérées (les mêmes que Mihon 0.21). */
    val SUPPORTED_LIB_VERSIONS = listOf(1.4, 1.6)

    @Suppress("DEPRECATION")
    private val PACKAGE_FLAGS = PackageManager.GET_CONFIGURATIONS or
        PackageManager.GET_META_DATA or
        PackageManager.GET_SIGNATURES or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    private lateinit var app: Context
    private lateinit var extDir: File
    private lateinit var stateFile: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val loadLatch = CountDownLatch(1)
    private var loadJob: Job? = null

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _repos = MutableStateFlow<List<TachiRepo>>(emptyList())
    val repos: StateFlow<List<TachiRepo>> = _repos.asStateFlow()

    private val _installed = MutableStateFlow<List<InstalledTachiExtension>>(emptyList())
    val installed: StateFlow<List<InstalledTachiExtension>> = _installed.asStateFlow()

    /** Index O(1) id → source : évite un scan linéaire sur chaque image chargée. */
    private val sourceIndex = AtomicReference<Map<String, TachiSource>>(emptyMap())

    private fun updateInstalled(transform: (List<InstalledTachiExtension>) -> List<InstalledTachiExtension>) {
        synchronized(lock) {
            val next = transform(_installed.value)
            val map = HashMap<String, TachiSource>()
            next.forEach { ext -> ext.sources.forEach { map[it.id] = it } }
            sourceIndex.set(map)
            _installed.value = next
        }
    }

    /** Signatures approuvées à la main, sous la forme « paquet:empreinte ». */
    @Volatile
    private var trusted: Set<String> = emptySet()

    fun init(context: Context) {
        app = context.applicationContext
        extDir = File(app.filesDir, "tachi-exts").apply { mkdirs() }
        stateFile = File(app.filesDir, "tachi-state.json")
        readState()
        loadJob = scope.launch {
            try {
                reloadInstalled()
            } finally {
                _loaded.value = true
                loadLatch.countDown()
            }
        }
    }

    /** Attend la fin du chargement initial (10 s max) sans bloquer le thread appelant. */
    suspend fun awaitLoaded() {
        withTimeoutOrNull(10_000L) { loadJob?.join() }
    }

    // =================================================================== sources

    /** Sources en anglais de toutes les extensions chargées (tournent déjà sur Dispatchers.IO). */
    fun sources(): List<Source> = _installed.value.flatMap { it.englishSources }

    /** Lookup non bloquant, toutes langues confondues (pour l'UI : observer [installed] et [loaded]). */
    fun sourceById(id: String): Source? = sourceNow(id)

    fun sourceNow(id: String): TachiSource? =
        if (id.startsWith("tachi-")) sourceIndex.get()[id] else null

    /**
     * Réservé aux threads réseau ([TachiImageInterceptor]) : attend le chargement initial
     * des extensions au démarrage avant de router l'image. Ne jamais appeler sur le thread UI.
     */
    fun tachiSource(id: String): TachiSource? {
        if (!id.startsWith("tachi-")) return null
        if (loadLatch.count > 0) loadLatch.await(10, TimeUnit.SECONDS)
        return sourceIndex.get()[id]
    }

    // =================================================================== dépôts

    /**
     * Ajoute un dépôt. Accepte l'adresse de son index (« index.pb », « index.json », « index.min.json »),
     * de « repo.json » ou du dossier. Lève une exception lisible si le dépôt est introuvable ou invalide.
     */
    suspend fun addRepo(input: String): TachiRepo = withContext(Dispatchers.IO) {
        val url = normalizeUrl(input) ?: throw IOException("Adresse invalide : colle le lien qui finit par index.pb ou index.min.json")
        val isFile = url.endsWith(".pb") || url.endsWith(".json")
        val base = if (isFile) url.substringBeforeLast('/') else url
        // Le lien donné d'abord, puis les noms habituels : un dépôt a pu passer de l'ancien format au nouveau.
        val candidates = (listOfNotNull(url.takeIf { isFile && !it.endsWith("/repo.json") }) +
            listOf("$base/index.min.json", "$base/index.pb")).distinct()
        var firstError: Exception? = null
        val repo = candidates.firstNotNullOfOrNull { candidate ->
            try {
                readRepo(base, candidate)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (firstError == null) firstError = e
                null
            }
        } ?: throw firstError ?: IOException("Dépôt introuvable")
        _repos.update { list -> list.filterNot { it.baseUrl == repo.baseUrl } + repo }
        writeState()
        repo
    }

    private fun readRepo(base: String, indexUrl: String): TachiRepo {
        val hostName = base.toHttpUrlOrNull()?.host ?: base
        val (finalUrl, index) = fetchIndex(indexUrl)
        if (index is ExtensionIndex.Store) {
            return TachiRepo(
                baseUrl = base,
                name = index.name.ifBlank { hostName },
                website = index.website,
                fingerprint = index.signingKey?.lowercase(),
                indexUrl = finalUrl,
            )
        }
        val info = runCatching { JSONObject(String(fetchBytes("$base/repo.json"))) }.getOrNull()
        // Le dépôt publie aussi un index au nouveau format : on le préfère.
        info?.optString("index_v2")?.takeIf { it.startsWith("http") }?.let { v2 ->
            runCatching { readRepo(base, v2) }.getOrNull()?.let { return it }
        }
        val meta = info?.optJSONObject("meta")
        return TachiRepo(
            baseUrl = base,
            name = meta?.optString("name")?.ifBlank { null } ?: hostName,
            website = meta?.optString("website")?.ifBlank { null },
            fingerprint = meta?.optString("signingKeyFingerprint")?.ifBlank { null }?.lowercase(),
        )
    }

    /** Lit un index, en suivant au plus une redirection vers le nouveau format. Renvoie aussi son adresse finale. */
    private fun fetchIndex(url: String): Pair<String, ExtensionIndex> {
        val index = ExtensionIndex.parse(fetchBytes(url))
        if (index !is ExtensionIndex.Redirect) return url to index
        val target = ExtensionIndex.parse(fetchBytes(index.url))
        if (target is ExtensionIndex.Redirect) throw IOException("L'index du dépôt renvoie en boucle vers un autre")
        return index.url to target
    }

    fun removeRepo(baseUrl: String) {
        _repos.update { list -> list.filterNot { it.baseUrl == baseUrl } }
        writeState()
    }

    /** Dernière liste téléchargée : les index sont gros, inutile de les reprendre à chaque ouverture de l'onglet. */
    private class AvailableCache(val repos: List<TachiRepo>, val at: Long, val extensions: List<AvailableExtension>)

    @Volatile
    private var availableCache: AvailableCache? = null

    /** Liste déjà en cache pour les dépôts actuels (évite un flash de chargement au retour sur l'onglet). */
    fun cachedAvailable(): List<AvailableExtension>? {
        val c = availableCache ?: return null
        return if (c.repos == _repos.value && SystemClock.elapsedRealtime() - c.at < AVAILABLE_TTL_MS) c.extensions else null
    }

    /**
     * Liste les extensions de tous les dépôts en parallèle. Les dépôts en erreur sont renvoyés à part.
     * La liste est gardée une heure, sauf si [force] est vrai (bouton « Actualiser »).
     */
    suspend fun fetchAvailable(force: Boolean = false): Pair<List<AvailableExtension>, List<String>> = withContext(Dispatchers.IO) {
        val repos = _repos.value
        availableCache?.let {
            if (!force && it.repos == repos && SystemClock.elapsedRealtime() - it.at < AVAILABLE_TTL_MS) {
                return@withContext it.extensions to emptyList<String>()
            }
        }
        val errors = Collections.synchronizedList(ArrayList<String>())
        val all = coroutineScope {
            repos.map { repo ->
                async {
                    try {
                        fetchExtensions(repo)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        errors += "${repo.name} : ${e.message ?: e.toString()}"
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
        val sorted = all.sortedWith(compareBy({ it.lang }, { it.name.lowercase() }))
        val errorList = errors.toList()
        if (errorList.isEmpty()) availableCache = AvailableCache(repos, SystemClock.elapsedRealtime(), sorted)
        sorted to errorList
    }

    private fun fetchExtensions(repo: TachiRepo): List<AvailableExtension> {
        val (_, index) = fetchIndex(repo.indexUrl ?: "${repo.baseUrl}/index.min.json")
        return when (index) {
            is ExtensionIndex.Legacy -> legacyExtensions(repo, index.extensions)
            is ExtensionIndex.Store -> {
                val entries = index.extensions
                    ?: index.extensionListUrl?.let { ExtensionIndex.parseList(fetchBytes(it)) }.orEmpty()
                entries.map { e ->
                    AvailableExtension(
                        name = e.name,
                        pkgName = e.pkgName,
                        versionName = e.versionName,
                        versionCode = e.versionCode,
                        libVersion = e.libVersion.toDoubleOrNull(),
                        lang = e.langs.singleOrNull() ?: "all",
                        english = READING_LANG in e.langs,
                        nsfw = e.nsfw,
                        apkUrl = e.apkUrl,
                        iconUrl = e.iconUrl,
                        repo = repo,
                        sourceNames = e.sourceNames,
                    )
                }.distinctBy { it.pkgName }
            }
            is ExtensionIndex.Redirect -> emptyList()
        }
    }

    private fun legacyExtensions(repo: TachiRepo, arr: JSONArray): List<AvailableExtension> {
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val pkg = o.optString("pkg").ifBlank { return@mapNotNull null }
            val apk = o.optString("apk").ifBlank { return@mapNotNull null }
            val version = o.optString("version")
            val sources = o.optJSONArray("sources")
            val lang = o.optString("lang")
            AvailableExtension(
                name = o.optString("name").substringAfter("Tachiyomi: "),
                pkgName = pkg,
                versionName = version,
                versionCode = o.optLong("code"),
                libVersion = version.substringBeforeLast('.').toDoubleOrNull(),
                lang = lang,
                english = lang == READING_LANG || sources != null &&
                    (0 until sources.length()).any { sources.optJSONObject(it)?.optString("lang") == READING_LANG },
                nsfw = o.optInt("nsfw") == 1,
                apkUrl = "${repo.baseUrl}/apk/$apk",
                iconUrl = "${repo.baseUrl}/icon/$pkg.png",
                repo = repo,
                sourceNames = if (sources == null) emptyList() else (0 until sources.length()).mapNotNull {
                    sources.optJSONObject(it)?.optString("name")
                }.distinct(),
            )
        }.distinctBy { it.pkgName }
    }

    private fun normalizeUrl(input: String): String? {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        val url = s.toHttpUrlOrNull() ?: return null
        return url.toString().trimEnd('/')
    }

    private fun fetchBytes(url: String): ByteArray {
        val request = Request.Builder().url(url).build()
        Http.client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} sur $url")
            return resp.body.bytes()
        }
    }

    // =================================================================== installation

    /** Télécharge, vérifie et installe (ou met à jour) une extension. */
    suspend fun install(ext: AvailableExtension): InstallResult = withContext(Dispatchers.IO) {
        val tmp = File(app.cacheDir, "tachi-${ext.pkgName}.apk")
        try {
            val request = Request.Builder().url(ext.apkUrl).build()
            Http.client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext InstallResult.Failed("Téléchargement impossible (HTTP ${resp.code})")
                tmp.outputStream().use { out -> resp.body.byteStream().copyTo(out) }
            }
            installFile(tmp, ext.repo.fingerprint)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CrashLog.record("TachiExtensions.install", e)
            InstallResult.Failed(e.message ?: e.toString())
        } finally {
            tmp.delete()
        }
    }

    private fun installFile(file: File, repoFingerprint: String?): InstallResult {
        val info = app.packageManager.getPackageArchiveInfo(file.absolutePath, PACKAGE_FLAGS)
            ?: return InstallResult.Failed("Fichier APK illisible")
        if (!isExtension(info)) return InstallResult.Failed("Ce fichier n'est pas une extension Tachiyomi/Mihon")
        val pkg = info.packageName
        val signatures = signaturesOf(info)
        val signature = signatures.lastOrNull() ?: return InstallResult.Failed("Extension non signée : installation refusée")

        val current = _installed.value.firstOrNull { it.pkgName == pkg }
        if (current != null) {
            if (PackageInfoCompat.getLongVersionCode(info) < current.versionCode) {
                return InstallResult.Failed("La version installée est plus récente")
            }
            if (current.signature != null && current.signature !in signatures) {
                return InstallResult.Failed("Signée avec une autre clé que la version installée : refusé")
            }
        }
        if (!isTrusted(pkg, signatures, repoFingerprint)) return InstallResult.NeedsTrust(pkg, signature)

        synchronized(lock) {
            val target = File(extDir, "$pkg.ext")
            val staged = File(extDir, "$pkg.ext.part")
            staged.delete()
            file.copyTo(staged, overwrite = true)
            // Android 14+ refuse de charger du code depuis un fichier modifiable.
            staged.setReadOnly()
            if (target.exists()) {
                target.setWritable(true)
                target.delete()
            }
            if (!staged.renameTo(target)) {
                staged.delete()
                return InstallResult.Failed("Impossible d'enregistrer l'extension")
            }
        }
        val loadedExt = loadFile(File(extDir, "$pkg.ext"))
        updateInstalled { list -> (list.filterNot { it.pkgName == pkg } + loadedExt).sortedBy { it.name.lowercase() } }
        return if (loadedExt.error == null) InstallResult.Done else InstallResult.Failed(loadedExt.error)
    }

    /** L'utilisateur approuve la signature d'une extension (à refaire si la clé change). */
    fun trust(pkgName: String, signature: String) {
        trusted = trusted + "$pkgName:$signature"
        writeState()
    }

    fun uninstall(pkgName: String) {
        synchronized(lock) {
            File(extDir, "$pkgName.ext").apply { setWritable(true) }.delete()
            trusted = trusted.filterNot { it.startsWith("$pkgName:") }.toSet()
        }
        writeState()
        updateInstalled { list -> list.filterNot { it.pkgName == pkgName } }
    }

    // =================================================================== chargement

    private suspend fun reloadInstalled() {
        val files = extDir.listFiles { f -> f.isFile && f.extension == "ext" }.orEmpty()
        if (files.isEmpty()) {
            updateInstalled { emptyList() }
            return
        }
        val list = coroutineScope {
            files.map { f ->
                async {
                    if (f.canWrite()) f.setReadOnly()
                    loadFile(f)
                }
            }.awaitAll()
        }
        updateInstalled { list.sortedBy { it.name.lowercase() } }
    }

    private fun loadFile(file: File): InstalledTachiExtension {
        val path = file.absolutePath
        val info = app.packageManager.getPackageArchiveInfo(path, PACKAGE_FLAGS)
        val appInfo = info?.applicationInfo
        val meta = appInfo?.metaData
        val pkg = info?.packageName ?: file.nameWithoutExtension
        appInfo?.apply {
            // Sur Android 13+, getPackageArchiveInfo ne remplit pas ces chemins.
            if (sourceDir == null) sourceDir = path
            if (publicSourceDir == null) publicSourceDir = path
        }
        val name = meta?.getString(METADATA_NAME)
            ?: appInfo?.let { app.packageManager.getApplicationLabel(it).toString().substringAfter("Tachiyomi: ") }
            ?: pkg
        val versionName = info?.versionName.orEmpty()
        val versionCode = info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
        val signatures = info?.let(::signaturesOf).orEmpty()
        val nsfw = meta != null && (meta.getInt(METADATA_NSFW) == 1 || meta.getInt(METADATA_CONTENT_WARNING) == 2)

        fun failed(reason: String) = InstalledTachiExtension(
            pkgName = pkg, name = name, versionName = versionName, versionCode = versionCode, lang = "",
            nsfw = nsfw, signature = signatures.lastOrNull(), sources = emptyList(), error = reason,
        )

        if (info == null || appInfo == null || meta == null) return failed("Fichier d'extension illisible")
        if (!isExtension(info)) return failed("Ce n'est pas une extension")
        val libVersion = meta.getFloat(METADATA_EXTENSION_LIB).takeUnless { it == 0f }?.toString()?.toDouble()
            ?: versionName.substringBeforeLast('.').toDoubleOrNull()
        if (libVersion == null || libVersion !in SUPPORTED_LIB_VERSIONS) {
            return failed("Version de bibliothèque $libVersion non gérée (gérées : ${SUPPORTED_LIB_VERSIONS.joinToString()})")
        }
        if (signatures.isEmpty()) return failed("Extension non signée")
        if (!isTrusted(pkg, signatures, null)) return failed("Signature non approuvée : réinstalle-la depuis son dépôt")

        val classLoader = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                DelegateLastClassLoader(appInfo.sourceDir, null, app.classLoader)
            } else {
                PathClassLoader(appInfo.sourceDir, null, app.classLoader)
            }
        } catch (e: Throwable) {
            return failed("Chargement impossible : ${e.message}")
        }

        val classNames = meta.getString(METADATA_SOURCE_CLASS)?.split(";")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.map { if (it.startsWith(".")) pkg + it else it }
        if (classNames.isNullOrEmpty()) return failed("Aucune classe de source déclarée")

        val tachiSources = try {
            classNames.flatMap { className ->
                when (val obj = Class.forName(className, false, classLoader).getDeclaredConstructor().newInstance()) {
                    is TachiApiSource -> listOf(obj)
                    is SourceFactory -> obj.createSources()
                    else -> throw IllegalStateException("Type de classe inconnu : ${obj.javaClass.name}")
                }
            }
        } catch (e: Throwable) {
            CrashLog.record("TachiExtensions.load $pkg", e)
            val root = generateSequence(e) { it.cause }.last()
            return failed("Erreur au chargement : ${root::class.simpleName}: ${root.message}")
        }

        val catalogues = tachiSources.filterIsInstance<CatalogueSource>().map { TachiSource(it, pkg, File(app.filesDir, "tachi-memo")) }
        val langs = catalogues.map { it.lang }.toSet()
        return InstalledTachiExtension(
            pkgName = pkg,
            name = name,
            versionName = versionName,
            versionCode = versionCode,
            lang = when (langs.size) { 0 -> ""; 1 -> langs.first(); else -> "all" },
            nsfw = nsfw,
            signature = signatures.last(),
            sources = catalogues,
            error = if (catalogues.isEmpty()) "Aucune source de lecture dans cette extension" else null,
        )
    }

    // =================================================================== signatures

    private fun isExtension(info: PackageInfo): Boolean = info.reqFeatures.orEmpty().any { it.name == EXTENSION_FEATURE }

    private fun isTrusted(pkg: String, signatures: List<String>, repoFingerprint: String?): Boolean {
        val repoKeys = _repos.value.mapNotNull { it.fingerprint } + listOfNotNull(repoFingerprint)
        return signatures.any { it in repoKeys || "$pkg:$it" in trusted }
    }

    private fun signaturesOf(info: PackageInfo): List<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            when {
                signingInfo == null -> null
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return sigs.orEmpty().map { sha256(it.toByteArray()) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // =================================================================== état

    private fun readState() {
        runCatching {
            if (!stateFile.exists()) return
            val o = JSONObject(stateFile.readText())
            val arr = o.optJSONArray("repos") ?: JSONArray()
            _repos.value = (0 until arr.length()).mapNotNull { i ->
                val r = arr.optJSONObject(i) ?: return@mapNotNull null
                TachiRepo(
                    baseUrl = r.optString("baseUrl"),
                    name = r.optString("name"),
                    website = r.optString("website").ifBlank { null },
                    fingerprint = r.optString("fingerprint").ifBlank { null },
                    indexUrl = r.optString("indexUrl").ifBlank { null },
                )
            }.filter { it.baseUrl.isNotBlank() }
            val t = o.optJSONArray("trusted") ?: JSONArray()
            trusted = (0 until t.length()).map { t.optString(it) }.toSet()
        }.onFailure { CrashLog.record("TachiExtensions.readState", it) }
    }

    private fun writeState() {
        val o = JSONObject()
            .put("repos", JSONArray().apply {
                _repos.value.forEach { r ->
                    put(
                        JSONObject()
                            .put("baseUrl", r.baseUrl)
                            .put("name", r.name)
                            .put("website", r.website ?: "")
                            .put("fingerprint", r.fingerprint ?: "")
                            .put("indexUrl", r.indexUrl ?: ""),
                    )
                }
            })
            .put("trusted", JSONArray(trusted.toList()))
        synchronized(lock) {
            val tmp = File(stateFile.path + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(o.toString())
                tmp.delete()
            }
        }
    }
}
