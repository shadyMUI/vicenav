package com.vicemaps.vicenav.map

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/**
 * One feature of a Mapbox Vector Tile layer.
 *
 * @property tags attribute values: [String], [Long], [Double] or [Boolean]
 * @property parts geometry parts in tile units (0..extent, may overflow into the tile buffer),
 *   each as interleaved x,y coordinates; a point layer has one-vertex parts
 */
class MvtFeature(
    val id: Long?,
    val type: Int,
    val tags: Map<String, Any>,
    val parts: List<IntArray>,
) {
    fun string(key: String): String? = tags[key] as? String

    fun int(key: String): Int? = when (val value = tags[key]) {
        is Long -> value.toInt()
        is Double -> value.toInt()
        is Boolean -> if (value) 1 else 0
        is String -> value.toIntOrNull()
        else -> null
    }
}

class MvtLayer(val name: String, val extent: Int, val features: List<MvtFeature>)

/**
 * Small dependency-free Mapbox Vector Tile reader (protobuf + optional gzip) that decodes only
 * the requested layers, with full point / line / polygon command geometry.
 */
object MvtReader {
    fun read(raw: ByteArray, layers: Set<String>): Map<String, MvtLayer> {
        val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
        } else {
            raw
        }
        val out = HashMap<String, MvtLayer>()
        val reader = ProtoReader(bytes, 0, bytes.size)
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            if (field == 3 && wire == 2) {
                readLayer(reader.sub(), layers)?.let { out[it.name] = it }
            } else {
                reader.skip(wire)
            }
        }
        return out
    }

    private class RawFeature(val id: Long?, val type: Int, val tags: IntArray, val geometry: IntArray)

    private fun readLayer(layer: ProtoReader, wanted: Set<String>): MvtLayer? {
        var name: String? = null
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<Any?>()
        val raw = ArrayList<RawFeature>()
        while (layer.hasMore()) {
            val (field, wire) = layer.key()
            when {
                field == 1 && wire == 2 -> {
                    name = layer.string()
                    if (name !in wanted) return null
                }
                field == 3 && wire == 2 -> keys.add(layer.string())
                field == 4 && wire == 2 -> values.add(readValue(layer.sub()))
                field == 5 && wire == 0 -> extent = layer.varint().toInt()
                field == 2 && wire == 2 -> raw.add(readFeature(layer.sub()))
                else -> layer.skip(wire)
            }
        }
        val layerName = name?.takeIf { it in wanted } ?: return null
        val features = raw.map { feature ->
            val tags = HashMap<String, Any>(feature.tags.size)
            var i = 0
            while (i + 1 < feature.tags.size) {
                val key = keys.getOrNull(feature.tags[i])
                val value = values.getOrNull(feature.tags[i + 1])
                if (key != null && value != null) tags[key] = value
                i += 2
            }
            MvtFeature(feature.id, feature.type, tags, decodeGeometry(feature.geometry))
        }
        return MvtLayer(layerName, extent, features)
    }

    /** MoveTo / LineTo / ClosePath commands into absolute-coordinate parts. */
    internal fun decodeGeometry(commands: IntArray): List<IntArray> {
        val parts = ArrayList<IntArray>()
        var current = IntArrayBuilder()
        var x = 0
        var y = 0
        var i = 0
        while (i < commands.size) {
            val command = commands[i] and 0x7
            val count = commands[i] ushr 3
            i++
            when (command) {
                1, 2 -> repeat(count) {
                    if (i + 1 >= commands.size) return@repeat
                    x += zigzag(commands[i])
                    y += zigzag(commands[i + 1])
                    i += 2
                    if (command == 1) {
                        if (current.size > 0) parts.add(current.toArray())
                        current = IntArrayBuilder()
                    }
                    current.add(x)
                    current.add(y)
                }
                7 -> if (current.size >= 2) {
                    current.add(current[0])
                    current.add(current[1])
                }
                else -> return parts
            }
        }
        if (current.size > 0) parts.add(current.toArray())
        return parts
    }

    private fun zigzag(n: Int): Int = (n ushr 1) xor -(n and 1)

    private fun readFeature(reader: ProtoReader): RawFeature {
        var id: Long? = null
        var type = 0
        var tags = IntArray(0)
        var geometry = IntArray(0)
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            when {
                field == 1 && wire == 0 -> id = reader.varint()
                field == 2 && wire == 2 -> tags = reader.packed()
                field == 3 && wire == 0 -> type = reader.varint().toInt()
                field == 4 && wire == 2 -> geometry = reader.packed()
                else -> reader.skip(wire)
            }
        }
        return RawFeature(id, type, tags, geometry)
    }

    private fun readValue(reader: ProtoReader): Any? {
        var value: Any? = null
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            value = when {
                field == 1 && wire == 2 -> reader.string()
                field == 2 && wire == 5 -> java.lang.Float.intBitsToFloat(reader.fixed32()).toDouble()
                field == 3 && wire == 1 -> java.lang.Double.longBitsToDouble(reader.fixed64())
                field == 4 && wire == 0 -> reader.varint()
                field == 5 && wire == 0 -> reader.varint()
                field == 6 && wire == 0 -> reader.varint().let { (it ushr 1) xor -(it and 1) }
                field == 7 && wire == 0 -> reader.varint() != 0L
                else -> {
                    reader.skip(wire)
                    value
                }
            }
        }
        return value
    }
}

private class IntArrayBuilder {
    private var data = IntArray(16)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    operator fun get(index: Int): Int = data[index]
    fun toArray(): IntArray = data.copyOf(size)
}

/**
 * Protobuf wire reader shared by [MvtReader] and the POI search decoder. Lengths that are negative
 * or run past the end (truncated or corrupt tile) throw [IllegalArgumentException] instead of
 * moving the position backwards, which would loop forever, or silently dropping features.
 */
internal class ProtoReader(private val bytes: ByteArray, private var pos: Int, private val end: Int) {
    fun hasMore(): Boolean = pos < end

    fun key(): Pair<Int, Int> {
        val k = varint().toInt()
        return (k ushr 3) to (k and 0x7)
    }

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (pos < end) {
            val b = bytes[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        return result
    }

    fun fixed32(): Int {
        val start = advance(4)
        var v = 0
        for (k in 0 until 4) v = v or ((bytes[start + k].toInt() and 0xff) shl (8 * k))
        return v
    }

    fun fixed64(): Long {
        val start = advance(8)
        var v = 0L
        for (k in 0 until 8) v = v or ((bytes[start + k].toLong() and 0xff) shl (8 * k))
        return v
    }

    fun sub(): ProtoReader {
        val start = advance(varint())
        return ProtoReader(bytes, start, pos)
    }

    fun string(): String {
        val start = advance(varint())
        return String(bytes, start, pos - start, Charsets.UTF_8)
    }

    fun packed(): IntArray {
        val inner = sub()
        val out = IntArrayBuilder()
        while (inner.hasMore()) out.add(inner.varint().toInt())
        return out.toArray()
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> advance(8)
            2 -> advance(varint())
            5 -> advance(4)
            else -> pos = end
        }
    }

    /** Moves past [length] bytes and returns where they start. */
    private fun advance(length: Long): Int {
        require(length in 0L..(end - pos).toLong()) { "Corrupt vector tile" }
        val start = pos
        pos += length.toInt()
        return start
    }
}
