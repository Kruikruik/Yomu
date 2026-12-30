package com.yomu.reader.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object Http {
    const val USER_AGENT = "Yomu/1.0 (Android)"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 12
            })
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            // Même cookies que la WebView : les sessions Cloudflare servent aussi ici.
            .cookieJar(WebCookies)
            // Propage l'annulation (scroll rapide, sortie du lecteur) vers l'appel interne des extensions.
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) {
                    com.yomu.reader.tachi.TachiImageInterceptor.cancelInner(call)
                }
            })
            // Images des extensions Tachiyomi : chargées par le client de l'extension.
            .addInterceptor(com.yomu.reader.tachi.TachiImageInterceptor)
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.header("User-Agent") != null) return@addInterceptor chain.proceed(req)
                chain.proceed(req.newBuilder().header("User-Agent", USER_AGENT).build())
            }
            .build()
    }

    suspend fun getString(url: HttpUrl, headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            client.newCall(request).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) throw IOException("Erreur HTTP ${resp.code}")
                body
            }
        }

    suspend fun getJson(url: HttpUrl): JSONObject {
        val text = getString(url)
        return withContext(Dispatchers.Default) { JSONObject(text) }
    }
}
