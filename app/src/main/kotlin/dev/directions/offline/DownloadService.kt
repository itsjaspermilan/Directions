package dev.directions.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.directions.routing.BRouterEngine
import dev.directions.net.Http
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_AREA)
        if (intent?.action == ACTION_CANCEL) {
            DownloadState.cancelRequested = true
            return START_NOT_STICKY
        }
        if (id == null) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Offline downloads", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notification("Preparing…", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        DownloadState.cancelRequested = false
        thread(name = "area-download") {
            try {
                run(id)
            } finally {
                DownloadState.progress.value = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String, pct: Int): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading offline area")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(100, pct, false)
            .build()

    private fun report(areaId: String, stage: String, fraction: Float) {
        DownloadState.progress.value = Progress(areaId, stage, fraction.coerceIn(0f, 1f))
        getSystemService(NotificationManager::class.java).notify(1, notification(stage, (fraction * 100).toInt()))
    }

    private fun run(id: String) {
        val store = AreaStore(this)
        val area = store.get(id) ?: return
        val poi = PoiDb(this)
        try {
            store.put(area.copy(status = AreaStatus.Downloading, message = null))
            downloadRoads(area)
            if (DownloadState.cancelRequested) throw IOException("Cancelled")
            val poiCount = downloadPlaces(area, poi)
            if (DownloadState.cancelRequested) throw IOException("Cancelled")
            val region = downloadMap(area)
            store.put(area.copy(status = AreaStatus.Ready, poiCount = poiCount, mapRegionId = region, message = null))
        } catch (e: Exception) {
            if (DownloadState.cancelRequested) {
                poi.deleteRegion(id)
                store.remove(id)
            } else {
                store.put(area.copy(status = AreaStatus.Failed, message = e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun downloadRoads(area: Area) {
        val dir = File(filesDir, "brouter/segments4").apply { mkdirs() }
        val tiles = BRouterEngine.tilesForBox(area.south, area.west, area.north, area.east)
        tiles.forEachIndexed { i, name ->
            val target = File(dir, name)
            if (target.length() > 0) return@forEachIndexed
            val part = File(dir, "$name.part")
            val resumeFrom = part.length()
            val c = Http.open(
                "$SEGMENT_URL$name",
                if (resumeFrom > 0) mapOf("Range" to "bytes=$resumeFrom-") else emptyMap(),
                30_000,
            )
            try {
                if (c.responseCode == 404) return@forEachIndexed // ocean / no data
                if (c.responseCode == 416) { part.renameTo(target); return@forEachIndexed }
                if (c.responseCode !in 200..206) throw IOException("Road data: HTTP ${c.responseCode}")
                val append = c.responseCode == 206
                val total = (if (append) resumeFrom else 0L) + c.contentLengthLong
                var done = if (append) resumeFrom else 0L
                c.inputStream.use { input ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var last = 0L
                        while (true) {
                            if (DownloadState.cancelRequested) return
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 300) {
                                last = now
                                val fileFrac = if (total > 0) done.toFloat() / total else 0f
                                report(area.id, "Road data ${i + 1}/${tiles.size}", (i + fileFrac) / tiles.size * ROADS_WEIGHT)
                            }
                        }
                    }
                }
                part.renameTo(target)
            } finally {
                c.disconnect()
            }
        }
    }

    private fun downloadPlaces(area: Area, poi: PoiDb): Int {
        report(area.id, "Finding places", ROADS_WEIGHT)
        poi.deleteRegion(area.id)
        val pm = Pmtiles(PLACES_URL)
        pm.open()
        val located = pm.locate(area.south, area.west, area.north, area.east) { d, t ->
            report(area.id, "Finding places", ROADS_WEIGHT + PLACES_WEIGHT * 0.2f * d / t)
        }
        var total = 0
        var bytes = 0L
        val sizeAll = located.sumOf { it.length.toLong() }.coerceAtLeast(1)
        pm.fetch(located, { t, mvt -> total += poi.insertTile(area.id, t.x, t.y, 14, mvt) }, {
            bytes += it
            report(area.id, "Places", ROADS_WEIGHT + PLACES_WEIGHT * (0.2f + 0.8f * bytes / sizeAll))
        }, { DownloadState.cancelRequested })
        return total
    }

    private fun downloadMap(area: Area): Long {
        report(area.id, "Map tiles", ROADS_WEIGHT + PLACES_WEIGHT)
        val latch = CountDownLatch(1)
        var regionId = -1L
        var error: String? = null
        val main = Handler(Looper.getMainLooper())
        main.post {
            org.maplibre.android.MapLibre.getInstance(applicationContext)
            val maxZoom = if (area.radiusKm <= 50) 14.0 else 13.0
            val def = OfflineTilePyramidRegionDefinition(
                STYLE_URL, LatLngBounds.from(area.north, area.east, area.south, area.west), 0.0, maxZoom, resources.displayMetrics.density,
            )
            val meta = area.id.toByteArray()
            OfflineManager.getInstance(applicationContext).createOfflineRegion(def, meta, object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    regionId = offlineRegion.id
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            val frac = if (status.requiredResourceCount > 0)
                                status.completedResourceCount.toFloat() / status.requiredResourceCount else 0f
                            report(area.id, "Map tiles", ROADS_WEIGHT + PLACES_WEIGHT + MAP_WEIGHT * frac)
                            if (status.isComplete) latch.countDown()
                            else if (DownloadState.cancelRequested) {
                                offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE); latch.countDown()
                            }
                        }
                        override fun onError(e: OfflineRegionError) { error = e.message }
                        override fun mapboxTileCountLimitExceeded(limit: Long) { error = "Map tile limit exceeded" }
                    })
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }
                override fun onError(err: String) { error = err; latch.countDown() }
            })
        }
        latch.await()
        error?.let { if (regionId < 0) throw IOException("Map: $it") }
        if (DownloadState.cancelRequested) throw IOException("Cancelled")
        return regionId
    }

    companion object {
        const val EXTRA_AREA = "area"
        const val ACTION_CANCEL = "cancel"
        const val CHANNEL = "downloads"
        const val SEGMENT_URL = "https://brouter.de/brouter/segments4/"
        const val PLACES_URL = "https://tiles.overturemaps.org/2026-11-18.0/places.pmtiles"
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        const val ROADS_WEIGHT = 0.6f
        const val PLACES_WEIGHT = 0.25f
        const val MAP_WEIGHT = 0.15f

        fun start(context: Context, areaId: String) =
            context.startForegroundService(Intent(context, DownloadService::class.java).putExtra(EXTRA_AREA, areaId))

        fun cancel(context: Context) =
            context.startService(Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL))
    }
}
