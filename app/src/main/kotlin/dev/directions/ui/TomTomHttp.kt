package dev.directions.ui

import dev.directions.routing.TomTom
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.module.http.HttpRequestUtil

/** Gives MapLibre's tile requests the Referer TomTom expects, and lets traffic tiles be reused from its disk cache. */
object TomTomHttp {
    private var done = false

    fun install() {
        if (done) return
        done = true
        val dispatcher = Dispatcher().apply { maxRequestsPerHost = 20 }
        HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder().dispatcher(dispatcher).addInterceptor { chain ->
            val req = chain.request()
            if (req.url.host != "api.tomtom.com") return@addInterceptor chain.proceed(req)
            val res = chain.proceed(req.newBuilder().header("Referer", TomTom.REFERER).build())
            // Flow changes slowly: serve repeat views from cache for 3 minutes (incidents 5) instead of re-downloading.
            val ttl = if (req.url.encodedPath.contains("/incidents/")) 300 else 180
            res.newBuilder().header("Cache-Control", "public, max-age=$ttl").removeHeader("Pragma").build()
        }.build())
    }
}
