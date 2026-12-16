package com.carhub.app.ui.components

import android.content.Context
import android.util.LruCache
import android.webkit.WebResourceResponse
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shared OSM/Carto tile fetcher with in-memory LRU + 32 MB persistent disk cache.
 * Eliminates duplicate per-component tile clients and dramatically lowers upstream tile requests
 * when many users run CarHub locally without any backend tile proxy.
 */
object CarHubMapTileClient {
    private const val DISK_CACHE_BYTES = 32L * 1024L * 1024L
    private const val TILE_USER_AGENT = "CarHub-Android/1.3 (+https://github.com/pasitpattha-hue/CarHub)"

    private val memoryCache = LruCache<String, ByteArray>(128)

    @Volatile
    private var sharedClient: OkHttpClient? = null

    fun getHttpClient(context: Context): OkHttpClient {
        sharedClient?.let { return it }
        return synchronized(this) {
            sharedClient ?: OkHttpClient.Builder()
                .cache(Cache(File(context.applicationContext.cacheDir, "osm_tile_cache"), DISK_CACHE_BYTES))
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
                .also { sharedClient = it }
        }
    }

    fun fetchTileResponse(
        context: Context,
        z: String,
        x: String,
        yPng: String,
    ): WebResourceResponse? {
        val cacheKey = "$z/$x/$yPng"
        memoryCache.get(cacheKey)?.let { cached ->
            return WebResourceResponse("image/png", null, ByteArrayInputStream(cached))
        }

        val urls = listOf(
            "https://tile.openstreetmap.org/$z/$x/$yPng",
            "https://basemaps.cartocdn.com/rastertiles/voyager/$z/$x/$yPng",
        )
        val client = getHttpClient(context)
        for (url in urls) {
            val bytes = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", TILE_USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                memoryCache.put(cacheKey, bytes)
                return WebResourceResponse("image/png", null, ByteArrayInputStream(bytes))
            }
        }
        return null
    }
}
