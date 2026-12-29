package io.github.myurar1a.moyorie.core.map

import android.content.Context
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

/**
 * Ensures MapLibre is initialized exactly once with a custom `User-Agent` OkHttp client
 * before any `MapView` is instantiated (docs/04 §1.1).
 *
 * CRITICAL: `MapLibre.getInstance(context.applicationContext)` MUST be called BEFORE
 * `HttpRequestUtil.setOkHttpClient(...)`, otherwise `HttpRequestImpl.<clinit>` throws
 * `MapLibreConfigurationException`.
 */
object MapLibreInitializer {
    @Volatile
    private var initialized = false
    const val DEFAULT_USER_AGENT = "Moyorie/0.1.0 (https://github.com/myurar1a/moyorie)"

    fun ensureInitialized(context: Context, userAgent: String = DEFAULT_USER_AGENT) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            MapLibre.getInstance(context.applicationContext)
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request().newBuilder()
                        .header("User-Agent", userAgent)
                        .build()
                    chain.proceed(req)
                }
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            initialized = true
        }
    }
}
