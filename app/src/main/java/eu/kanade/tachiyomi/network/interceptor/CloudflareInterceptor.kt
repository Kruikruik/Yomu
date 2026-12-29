package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Les extensions exigent que l'appli s'occupe des vérifications Cloudflare avant de leur passer la réponse.
 *
 * Contrairement à Mihon, Yomu ne les résout pas automatiquement : la requête échoue avec un message
 * clair, et l'utilisateur fait la vérification lui-même dans le navigateur intégré (cookies partagés).
 */
class CloudflareInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        // En-tête officiel de Cloudflare : la réponse est une page de vérification, pas le contenu demandé.
        if (!response.header("cf-mitigated").equals("challenge", ignoreCase = true)) return response
        val url = response.request.url
        response.close()
        throw IOException(
            "Ce site demande une vérification Cloudflare. Ouvre ${url.scheme}://${url.host} dans le navigateur intégré, " +
                "termine la vérification, puis réessaie.",
        )
    }
}
