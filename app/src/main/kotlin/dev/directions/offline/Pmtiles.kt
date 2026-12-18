package dev.directions.offline

import dev.directions.net.Http
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/** Minimal PMTiles v3 reader that works over HTTP range requests (tiles and directories are gzip). */
class Pmtiles(private val url: String) {
    class Entry(val tileId: Long, val runLength: Int, val length: Int, val offset: Long)
    class Located(val x: Int, val y: Int, val offset: Long, val length: Int)

    private var rootOffset = 0L
    private var rootLength = 0L
    private var leafOffset = 0L
    private var dataOffset = 0L
    private var root: List<Entry> = emptyList()
    private val leaves = HashMap<Long, List<Entry>>()

    fun open() {
        val h = ByteBuffer.wrap(range(0, 127)).order(ByteOrder.LITTLE_ENDIAN)
        rootOffset = h.getLong(8)
        rootLength = h.getLong(16)
        leafOffset = h.getLong(40)
        dataOffset = h.getLong(56)
        root = parseDirectory(gunzip(range(rootOffset, rootLength.toInt())))
    }

    private fun range(offset: Long, length: Int): ByteArray {
        val c = Http.open(url, mapOf("Range" to "bytes=$offset-${offset + length - 1}"), 60_000)
        try {
            check(c.responseCode == 206 || c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.readBytes()
        } finally {
            c.disconnect()
        }
    }

    /** Finds data location for every tile of a zoom-14 bounding box that exists in the archive. */
    fun locate(south: Double, west: Double, north: Double, east: Double, z: Int = 14, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Located> {
        val x0 = lonToX(west, z)
        val x1 = lonToX(east, z)
        val y0 = latToY(north, z)
        val y1 = latToY(south, z)
        val ids = ArrayList<Triple<Long, Int, Int>>()
        for (x in x0..x1) for (y in y0..y1) ids += Triple(tileId(z, x, y), x, y)
        ids.sortBy { it.first }
        val out = ArrayList<Located>()
        var done = 0
        for ((id, x, y) in ids) {
            find(id)?.let { out += Located(x, y, dataOffset + it.offset, it.length) }
            if (++done % 200 == 0) onProgress(done, ids.size)
        }
        return out
    }

    private fun find(id: Long): Entry? {
        var e = search(root, id) ?: return null
        if (e.runLength == 0) {
            val dir = leaves.getOrPut(e.offset) {
                parseDirectory(gunzip(range(leafOffset + e.offset, e.length)))
            }
            e = search(dir, id) ?: return null
        }
        return e
    }

    private fun search(dir: List<Entry>, id: Long): Entry? {
        var lo = 0
        var hi = dir.size - 1
        var best: Entry? = null
        while (lo <= hi) {
            val m = (lo + hi) ushr 1
            if (dir[m].tileId <= id) { best = dir[m]; lo = m + 1 } else hi = m - 1
        }
        return best?.takeIf { it.runLength == 0 || id - it.tileId < it.runLength }
    }

    /** Fetches tiles with as few range requests as possible; [onTile] receives decompressed MVT bytes. */
    fun fetch(tiles: List<Located>, onTile: (Located, ByteArray) -> Unit, onBytes: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }) {
        val sorted = tiles.sortedBy { it.offset }
        var i = 0
        while (i < sorted.size) {
            if (cancelled()) return
            val start = sorted[i].offset
            var end = start + sorted[i].length
            var j = i + 1
            while (j < sorted.size && sorted[j].offset - end <= GAP && sorted[j].offset + sorted[j].length - start <= CHUNK) {
                end = max(end, sorted[j].offset + sorted[j].length)
                j++
            }
            val data = range(start, (end - start).toInt())
            for (k in i until j) {
                val t = sorted[k]
                val rel = (t.offset - start).toInt()
                if (rel + t.length <= data.size) onTile(t, gunzip(data.copyOfRange(rel, rel + t.length)))
            }
            onBytes(end - start)
            i = j
        }
    }

    private fun parseDirectory(b: ByteArray): List<Entry> {
        var p = 0
        fun varint(): Long {
            var r = 0L
            var s = 0
            while (true) {
                val c = b[p++].toInt() and 0xff
                r = r or ((c and 0x7f).toLong() shl s)
                s += 7
                if (c < 128) return r
            }
        }
        val n = varint().toInt()
        val ids = LongArray(n)
        var prev = 0L
        for (k in 0 until n) { prev += varint(); ids[k] = prev }
        val runs = IntArray(n) { varint().toInt() }
        val lens = IntArray(n) { varint().toInt() }
        val offs = LongArray(n)
        for (k in 0 until n) {
            val o = varint()
            offs[k] = if (o == 0L && k > 0) offs[k - 1] + lens[k - 1] else o - 1
        }
        return List(n) { Entry(ids[it], runs[it], lens[it], offs[it]) }
    }

    companion object {
        const val GAP = 64 * 1024
        const val CHUNK = 8 * 1024 * 1024

        fun gunzip(b: ByteArray): ByteArray =
            if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte())
                GZIPInputStream(ByteArrayInputStream(b)).readBytes() else b

        fun lonToX(lon: Double, z: Int): Int = floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

        fun latToY(lat: Double, z: Int): Int {
            val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
            val v = (1 - ln(tan(r) + 1 / kotlin.math.cos(r)) / PI) / 2
            return floor(v * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
        }

        fun tileId(z: Int, x0: Int, y0: Int): Long {
            var acc = 0L
            for (i in 0 until z) acc += 4.0.pow(i).toLong()
            val n = 1 shl z
            var x = x0
            var y = y0
            var d = 0L
            var s = n / 2
            while (s > 0) {
                val rx = if (x and s > 0) 1 else 0
                val ry = if (y and s > 0) 1 else 0
                d += s.toLong() * s * ((3 * rx) xor ry)
                if (ry == 0) {
                    if (rx == 1) { x = n - 1 - x; y = n - 1 - y }
                    val t = x; x = y; y = t
                }
                s /= 2
            }
            return acc + d
        }

        fun xToLon(x: Double, z: Int) = x / (1 shl z) * 360.0 - 180.0
        fun yToLat(y: Double, z: Int): Double {
            val n = PI - 2 * PI * y / (1 shl z)
            return Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(n)))
        }
    }
}
