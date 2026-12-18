package dev.directions.offline

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Just enough of the Mapbox Vector Tile format to read point features and their properties. */
object Mvt {
    class Feature(val x: Int, val y: Int, val props: Map<String, Any?>)
    class Layer(val name: String, val extent: Int, val features: List<Feature>)

    private class Reader(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun hasMore() = p < end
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
        fun bytes(): Pair<Int, Int> { val len = varint().toInt(); val s = p; p += len; return s to len }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> p += 8
                2 -> p += varint().toInt()
                5 -> p += 4
                else -> error("bad wire type $wire")
            }
        }
    }

    fun decode(data: ByteArray, onlyLayer: String? = null): List<Layer> {
        val out = ArrayList<Layer>()
        val r = Reader(data)
        while (r.hasMore()) {
            val tag = r.varint().toInt()
            if (tag shr 3 == 3 && tag and 7 == 2) {
                val (s, len) = r.bytes()
                readLayer(Reader(data, s, s + len), onlyLayer)?.let { out += it }
            } else r.skip(tag and 7)
        }
        return out
    }

    private fun readLayer(r: Reader, only: String?): Layer? {
        var name = ""
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<Any?>()
        val rawFeatures = ArrayList<Pair<Int, Int>>()
        while (r.hasMore()) {
            val tag = r.varint().toInt()
            when (tag shr 3) {
                1 -> { val (s, l) = r.bytes(); name = String(r.b, s, l) }
                2 -> rawFeatures += r.bytes()
                3 -> { val (s, l) = r.bytes(); keys += String(r.b, s, l) }
                4 -> { val (s, l) = r.bytes(); values += readValue(Reader(r.b, s, s + l)) }
                5 -> extent = r.varint().toInt()
                else -> r.skip(tag and 7)
            }
        }
        if (only != null && name != only) return null
        val feats = rawFeatures.mapNotNull { (s, l) -> readFeature(Reader(r.b, s, s + l), keys, values) }
        return Layer(name, extent, feats)
    }

    private fun readValue(r: Reader): Any? {
        var v: Any? = null
        while (r.hasMore()) {
            val tag = r.varint().toInt()
            when (tag shr 3) {
                1 -> { val (s, l) = r.bytes(); v = String(r.b, s, l) }
                2 -> { v = ByteBuffer.wrap(r.b, r.p, 4).order(ByteOrder.LITTLE_ENDIAN).float.toDouble(); r.p += 4 }
                3 -> { v = ByteBuffer.wrap(r.b, r.p, 8).order(ByteOrder.LITTLE_ENDIAN).double; r.p += 8 }
                4, 5 -> v = r.varint()
                6 -> { val z = r.varint(); v = (z ushr 1) xor -(z and 1) }
                7 -> v = r.varint() != 0L
                else -> r.skip(tag and 7)
            }
        }
        return v
    }

    private fun readFeature(r: Reader, keys: List<String>, values: List<Any?>): Feature? {
        var tags = IntArray(0)
        var geomStart = 0
        var geomEnd = 0
        while (r.hasMore()) {
            val tag = r.varint().toInt()
            when (tag shr 3) {
                2 -> {
                    val (s, l) = r.bytes()
                    val tr = Reader(r.b, s, s + l)
                    val list = ArrayList<Int>()
                    while (tr.hasMore()) list += tr.varint().toInt()
                    tags = list.toIntArray()
                }
                4 -> { val (s, l) = r.bytes(); geomStart = s; geomEnd = s + l }
                else -> r.skip(tag and 7)
            }
        }
        val g = Reader(r.b, geomStart, geomEnd)
        if (!g.hasMore()) return null
        val cmd = g.varint().toInt()
        if (cmd and 7 != 1) return null
        val x = zigzag(g.varint())
        val y = zigzag(g.varint())
        val props = HashMap<String, Any?>()
        var i = 0
        while (i + 1 < tags.size) {
            props[keys[tags[i]]] = values[tags[i + 1]]
            i += 2
        }
        return Feature(x, y, props)
    }

    private fun zigzag(v: Long): Int = ((v ushr 1) xor -(v and 1)).toInt()
}
