package com.yomu.reader.net

import android.webkit.CookieManager
import android.webkit.WebView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Cookies partagés entre la WebView Cloudflare et OkHttp.
 */
object WebCookies : CookieJar {

    /** Null si le composant WebView du système est absent ou désactivé. */
    private val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance().apply { setAcceptCookie(true) } }.getOrNull()
    }

    /** À appeler sur chaque WebView créée. */
    fun attach(webView: WebView) {
        manager?.let {
            it.setAcceptCookie(true)
            it.setAcceptThirdPartyCookies(webView, true)
        }
    }

    /** Force l'écriture sur le disque (sinon Android le fait toutes les ~30 s). */
    fun flush() {
        runCatching { manager?.flush() }
    }

    private fun rawFor(url: String): String? = runCatching { manager?.getCookie(url) }.getOrNull()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val m = manager ?: return
        val target = url.toString()
        cookies.forEach { m.setCookie(target, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val raw = rawFor(url.toString()) ?: return emptyList()
        return raw.split(";").mapNotNull { Cookie.parse(url, it.trim()) }
    }
}
