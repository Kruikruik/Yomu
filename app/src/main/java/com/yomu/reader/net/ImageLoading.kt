package com.yomu.reader.net

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.intercept.Interceptor
import coil.request.ImageResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Une seule requête à la fois par image. Coil 2 ne regroupe pas les demandes identiques : une page
 * affichée pendant son préchargement était téléchargée et décodée deux fois. La deuxième demande attend
 * maintenant la première, puis trouve l'image dans le cache.
 */
class SingleFlightInterceptor : Interceptor {
    private class Slot {
        val mutex = Mutex()
        var users = 0
    }

    private val slots = HashMap<String, Slot>()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed(chain.request)
        val slot = synchronized(slots) { slots.getOrPut(url) { Slot() }.also { it.users++ } }
        try {
            return slot.mutex.withLock { chain.proceed(chain.request) }
        } finally {
            synchronized(slots) { if (--slot.users == 0) slots.remove(url) }
        }
    }
}

/**
 * Pour un préchargement sur disque seulement : à ce stade l'image est déjà dans le cache disque,
 * la décoder ne servirait qu'à user la batterie.
 */
val SkipDecoding = Decoder.Factory { _, _, _ ->
    Decoder { DecodeResult(ColorDrawable(Color.TRANSPARENT), isSampled = false) }
}
