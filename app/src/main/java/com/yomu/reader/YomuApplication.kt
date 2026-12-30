package com.yomu.reader

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.yomu.reader.data.CrashLog
import com.yomu.reader.data.Library
import com.yomu.reader.data.Prefs
import com.yomu.reader.net.Http
import com.yomu.reader.net.SingleFlightInterceptor
import com.yomu.reader.tachi.TachiExtensions
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton

class YomuApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Prefs.init(this)
        setupTachiyomiApi()
        TachiExtensions.init(this)
        Library.init(this)
    }

    /** Objets que les extensions Tachiyomi/Mihon demandent à l'appli (via Injekt). */
    @OptIn(ExperimentalSerializationApi::class)
    private fun setupTachiyomiApi() {
        val app = this
        Injekt.addSingleton<Application>(app)
        Injekt.addSingleton<Context>(app)
        // Tout dans NetworkHelper est initialisé paresseusement (by lazy) : coût nul et thread-safe.
        Injekt.addSingleton<NetworkHelper>(NetworkHelper(app))
        Injekt.addSingleton<Json>(
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            },
        )
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            // Initialisation différée hors du thread principal.
            .okHttpClient { Http.client }
            .components { add(SingleFlightInterceptor()) }
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("images"))
                    .maxSizeBytes(200L * 1024 * 1024)
                    .build()
            }
            .build()
}
