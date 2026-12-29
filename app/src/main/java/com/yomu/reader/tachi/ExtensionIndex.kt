package com.yomu.reader.tachi

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.zip.GZIPInputStream

/** Contenu d'un index de dépôt, quel que soit son format. */
internal sealed interface ExtensionIndex {
    /** Ancien format : « index.min.json » (tableau JSON). */
    data class Legacy(val extensions: JSONArray) : ExtensionIndex

    /** Un « repo.json » qui renvoie vers un index au nouveau format. */
    data class Redirect(val url: String) : ExtensionIndex

    /** Nouveau format de Mihon : « index.pb » (protobuf) ou son équivalent « index.json ». */
    data class Store(
        val name: String,
        val website: String?,
        /** Empreinte SHA-256 de la clé qui signe les extensions. */
        val signingKey: String?,
        /** null si la liste est publiée à part, à l'adresse [extensionListUrl]. */
        val extensions: List<Entry>?,
        val extensionListUrl: String?,
    ) : ExtensionIndex

    data class Entry(
        val name: String,
        val pkgName: String,
        val apkUrl: String,
        val iconUrl: String,
        val libVersion: String,
        val versionCode: Long,
        val versionName: String,
        val nsfw: Boolean,
        val langs: List<String>,
        val sourceNames: List<String>,
    )

    companion object {
        /** Dans l'index : 1 = tout public, 2 = mixte, 3 = 18+ (attention, dans les APK 18+ vaut 2). */
        private const val WARNING_NSFW = 3L

        fun parse(raw: ByteArray): ExtensionIndex {
            val data = gunzip(raw)
            return when (firstChar(data)) {
                '[' -> Legacy(JSONArray(String(data)))
                '{' -> parseJson(JSONObject(String(data)))
                else -> parseProto(data)
            }
        }

        /** Liste publiée à part (voir [Store.extensionListUrl]). */
        fun parseList(raw: ByteArray): List<Entry> {
            val data = gunzip(raw)
            return if (firstChar(data) == '{') jsonEntries(JSONObject(String(data))) else protoEntries(data)
        }

        /** Le fichier peut être compressé tel quel dans le dépôt, sans en-tête HTTP pour le dire. */
        private fun gunzip(raw: ByteArray): ByteArray =
            if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                GZIPInputStream(raw.inputStream()).use { it.readBytes() }
            } else {
                raw
            }

        private fun firstChar(data: ByteArray): Char? = data.firstOrNull()?.toInt()?.toChar()

        // ------------------------------------------------------------------ JSON

        private fun parseJson(o: JSONObject): ExtensionIndex {
            o.text("index_v2")?.let { return Redirect(it) }
            val list = o.optJSONObject("extensionList")
            val listUrl = o.text("extensionListUrl")
            if (list == null && listUrl == null) throw IOException("ce fichier JSON n'est pas un index d'extensions")
            return Store(
                name = o.text("name").orEmpty(),
                website = o.optJSONObject("contact")?.text("website"),
                signingKey = o.text("signingKey"),
                extensions = list?.let(::jsonEntries),
                extensionListUrl = listUrl,
            )
        }

        private fun jsonEntries(list: JSONObject): List<Entry> = list.optJSONArray("extensions").objects().mapNotNull { e ->
            val res = e.optJSONObject("resources")
            val sources = e.optJSONArray("sources").objects()
            entry(
                name = e.text("name"),
                pkgName = e.text("packageName"),
                apkUrl = res?.text("apkUrl"),
                iconUrl = res?.text("iconUrl"),
                libVersion = e.text("extensionLib"),
                versionCode = e.optLong("versionCode"),
                versionName = e.text("versionName"),
                nsfw = e.text("contentWarning") in setOf("CONTENT_WARNING_NSFW", "NSFW", "$WARNING_NSFW"),
                langs = sources.mapNotNull { it.text("language") },
                sourceNames = sources.mapNotNull { it.text("name") },
            )
        }

        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        // ------------------------------------------------------------------ protobuf

        private fun parseProto(data: ByteArray): Store {
            val root = try {
                ProtoMessage(data)
            } catch (e: IllegalArgumentException) {
                throw IOException("ce fichier n'est pas un index d'extensions", e)
            }
            val list = root.bytes(101)
            val listUrl = root.text(102)
            if (list == null && listUrl == null) throw IOException("ce fichier n'est pas un index d'extensions")
            return Store(
                name = root.text(1).orEmpty(),
                website = root.message(4)?.text(1),
                signingKey = root.text(3),
                extensions = list?.let(::protoEntries),
                extensionListUrl = listUrl,
            )
        }

        private fun protoEntries(data: ByteArray): List<Entry> = try {
            ProtoMessage(data).messages(1).mapNotNull { e ->
                val res = e.message(3)
                val sources = e.messages(8)
                entry(
                    name = e.text(1),
                    pkgName = e.text(2),
                    apkUrl = res?.text(1),
                    iconUrl = res?.text(2),
                    libVersion = e.text(4),
                    versionCode = e.number(5),
                    versionName = e.text(6),
                    nsfw = e.number(7) == WARNING_NSFW,
                    langs = sources.mapNotNull { it.text(3) },
                    sourceNames = sources.mapNotNull { it.text(2) },
                )
            }
        } catch (e: IllegalArgumentException) {
            throw IOException("la liste d'extensions est illisible", e)
        }

        /** null si une information indispensable manque : l'extension est ignorée, pas tout le dépôt. */
        private fun entry(
            name: String?, pkgName: String?, apkUrl: String?, iconUrl: String?, libVersion: String?,
            versionCode: Long, versionName: String?, nsfw: Boolean, langs: List<String>, sourceNames: List<String>,
        ): Entry? {
            if (pkgName == null || apkUrl == null) return null
            return Entry(
                name = name ?: pkgName,
                pkgName = pkgName,
                apkUrl = apkUrl,
                iconUrl = iconUrl.orEmpty(),
                libVersion = libVersion.orEmpty(),
                versionCode = versionCode,
                versionName = versionName.orEmpty(),
                nsfw = nsfw,
                langs = langs.distinct(),
                sourceNames = sourceNames.distinct(),
            )
        }
    }
}

/** Lecture minimale d'un message protobuf : nombres, textes et sous-messages. Lève IllegalArgumentException si invalide. */
private class ProtoMessage(private val data: ByteArray) {
    private val fields = HashMap<Int, MutableList<Any>>()
    private var pos = 0

    init {
        while (pos < data.size) {
            val tag = varint()
            val value: Any? = when ((tag and 7).toInt()) {
                0 -> varint()
                1 -> { skip(8); null }
                2 -> {
                    val length = varint()
                    val start = pos
                    skip(length)
                    data.copyOfRange(start, pos)
                }
                5 -> { skip(4); null }
                else -> throw IllegalArgumentException("champ protobuf invalide")
            }
            if (value != null) fields.getOrPut((tag ushr 3).toInt()) { ArrayList() }.add(value)
        }
    }

    fun number(field: Int): Long = fields[field]?.lastOrNull() as? Long ?: 0L
    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray
    fun text(field: Int): String? = bytes(field)?.let { String(it) }?.ifBlank { null }
    fun message(field: Int): ProtoMessage? = bytes(field)?.let(::ProtoMessage)
    fun messages(field: Int): List<ProtoMessage> = fields[field].orEmpty().filterIsInstance<ByteArray>().map(::ProtoMessage)

    private fun skip(count: Long) {
        require(count >= 0 && count <= data.size - pos) { "message protobuf tronqué" }
        pos += count.toInt()
    }

    private fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            require(pos < data.size && shift < 64) { "nombre protobuf invalide" }
            val b = data[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }
}
