package com.michael.roam.map

import android.content.Context
import android.os.Build
import com.michael.roam.BuildConfig
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.maplibre.android.MapLibre
import org.maplibre.android.ModuleProviderImpl
import org.maplibre.android.http.HttpRequest
import org.maplibre.android.http.HttpResponder
import org.maplibre.android.offline.OfflineManager

internal val USER_AGENT = "ROAM/${BuildConfig.VERSION_NAME} (+https://github.com/23mccabemi/ROAM) Android/${Build.VERSION.SDK_INT}"

/** Starts MapLibre once. False when its native library can't run on this phone. */
internal object MapSetup {
    private var works: Boolean? = null

    /** Main thread only. */
    fun start(context: Context): Boolean = works ?: try {
        val app = context.applicationContext
        MapLibre.setModuleProvider(object : ModuleProviderImpl() {
            override fun createHttpRequest(): HttpRequest = TileRequest()
        })
        MapLibre.getInstance(app)
        val offline = OfflineManager.getInstance(app)
        // The built-in limit only counts Mapbox tiles. Raised anyway, because Areas.kt has the limits that apply.
        offline.setOfflineMapboxTileCountLimit(1_000_000)
        // Recently viewed map stays usable without signal, beside the saved areas.
        offline.setMaximumAmbientCacheSize(256L * 1024 * 1024, null)
        true
    } catch (_: Throwable) {
        // UnsatisfiedLinkError is an Error, not an Exception.
        false
    }.also { works = it }
}

/**
 * Map traffic goes through here for three reasons: the map services ask apps to say who they are,
 * saving an area may use at most four connections, and "must-revalidate" is taken off, because
 * MapLibre would otherwise refuse to show a saved tile once it's stale and there's no signal.
 */
internal class TileRequest : HttpRequest {
    @Volatile private var cancelled = false

    override fun executeRequest(httpRequest: HttpResponder, nativePtr: Long, resourceUrl: String, etag: String, modified: String, offlineUsage: Boolean) {
        (if (offlineUsage) saving else viewing).execute {
            if (!cancelled) load(httpRequest, resourceUrl, etag, modified)
        }
    }

    override fun cancelRequest() { cancelled = true }

    private fun load(out: HttpResponder, url: String, etag: String, modified: String) {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (etag.isNotEmpty()) c.setRequestProperty("If-None-Match", etag)
            else if (modified.isNotEmpty()) c.setRequestProperty("If-Modified-Since", modified)
            val code = c.responseCode
            // Reading to the end lets the connection be used again.
            val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            out.onResponse(
                code, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"), usableOffline(c.getHeaderField("Cache-Control")),
                c.getHeaderField("Expires"), c.getHeaderField("Retry-After"), c.getHeaderField("x-rate-limit-reset"), body,
            )
        } catch (e: InterruptedIOException) {
            out.handleFailure(HttpRequest.TEMPORARY_ERROR, e.message ?: "Timed out")
        } catch (e: IOException) {
            out.handleFailure(HttpRequest.CONNECTION_ERROR, e.message ?: "No connection")
        } catch (e: Exception) {
            out.handleFailure(HttpRequest.PERMANENT_ERROR, e.message ?: "Request failed")
        }
    }

    private companion object {
        val viewing = pool(8)
        val saving = pool(4)

        fun pool(size: Int): ExecutorService =
            ThreadPoolExecutor(size, size, 20, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    }
}
