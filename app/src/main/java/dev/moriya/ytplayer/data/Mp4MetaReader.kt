package dev.moriya.ytplayer.data

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Read-only extraction of the tags the YT-DL Test downloader embeds in
 * each published MP4 (see Mp4Meta.kt in ytdlp-downloader-test):
 *
 *   moov/udta/meta/ilst
 *     ©nam  -> title   (standard text item)
 *     ©ART  -> channel (standard text item)
 *     ----  -> freeform item, mean "dev.moriya.ytdltest",
 *              name "meta.json", data = full metadata JSON
 *
 * MediaMetadataRetriever cannot read freeform items, so the box tree is
 * walked directly. Only box headers are read from the channel until the
 * moov box is located; moov itself is then read into memory (it is
 * small) and walked in memory.
 */
object Mp4MetaReader {

    data class Tags(val metaJson: String?, val title: String?, val artist: String?)

    private const val MAX_MOOV_BYTES = 64L * 1024 * 1024

    fun readTags(channel: FileChannel): Tags? {
        val moov = readMoov(channel) ?: return null
        return extractFromMoov(moov)
    }

    private fun readMoov(channel: FileChannel): ByteArray? {
        val size = channel.size()
        var pos = 0L
        val header = ByteBuffer.allocate(16)
        while (pos + 8 <= size) {
            header.clear()
            header.limit(8)
            if (!readFully(channel, header, pos)) return null
            header.flip()
            var boxSize = header.int.toLong() and 0xFFFFFFFFL
            val type = typeString(header)
            var headerSize = 8L
            if (boxSize == 1L) {
                header.clear()
                if (!readFully(channel, header, pos + 8)) return null
                header.flip()
                boxSize = header.long
                headerSize = 16L
            } else if (boxSize == 0L) {
                boxSize = size - pos
            }
            if (boxSize < headerSize) return null
            if (type == "moov") {
                if (boxSize > MAX_MOOV_BYTES) return null
                val buf = ByteBuffer.allocate(boxSize.toInt())
                if (!readFully(channel, buf, pos)) return null
                return buf.array()
            }
            pos += boxSize
        }
        return null
    }

    private fun readFully(channel: FileChannel, buf: ByteBuffer, start: Long): Boolean {
        var pos = start
        while (buf.hasRemaining()) {
            val n = channel.read(buf, pos)
            if (n < 0) return false
            pos += n
        }
        return true
    }

    private fun typeString(header: ByteBuffer): String {
        val b = ByteArray(4)
        header.position(4)
        header.get(b)
        return String(b, Charsets.ISO_8859_1)
    }

    // ---- in-memory walking (unit-tested) ----

    internal data class Box(val type: String, val start: Int, val size: Int, val header: Int) {
        val bodyStart get() = start + header
        val end get() = start + size
    }

    internal fun walk(b: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var sz = u32(b, p)
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (sz == 1L) {
                if (p + 16 > to) break
                sz = u64(b, p + 8)
                header = 16
            } else if (sz == 0L) {
                sz = (to - p).toLong()
            }
            if (sz < header || p + sz > to) break
            out.add(Box(type, p, sz.toInt(), header))
            p += sz.toInt()
        }
        return out
    }

    internal fun extractFromMoov(moov: ByteArray): Tags {
        if (moov.size < 8) return Tags(null, null, null)
        // The array starts with the moov box's own header; its children
        // begin after it (16 bytes when the largesize form is used).
        val header = if (u32(moov, 0) == 1L) 16 else 8
        val udta = walk(moov, header, moov.size).firstOrNull { it.type == "udta" }
            ?: return Tags(null, null, null)
        // 'meta' carries 4 bytes of version/flags before its children.
        val meta = walk(moov, udta.bodyStart, udta.end).firstOrNull { it.type == "meta" }
            ?: return Tags(null, null, null)
        val ilst = walk(moov, meta.bodyStart + 4, meta.end).firstOrNull { it.type == "ilst" }
            ?: return Tags(null, null, null)
        var json: String? = null
        var title: String? = null
        var artist: String? = null
        for (item in walk(moov, ilst.bodyStart, ilst.end)) {
            when (item.type) {
                "----" -> {
                    var mean: String? = null
                    var name: String? = null
                    var data: String? = null
                    for (sub in walk(moov, item.bodyStart, item.end)) {
                        when (sub.type) {
                            // mean/name bodies start with 4 reserved bytes.
                            "mean" -> mean = text(moov, sub.bodyStart + 4, sub.end)
                            "name" -> name = text(moov, sub.bodyStart + 4, sub.end)
                            "data" -> data = dataText(moov, sub)
                        }
                    }
                    if (mean == "dev.moriya.ytdltest" && name == "meta.json") json = data
                }
                "©nam" -> title = firstDataText(moov, item)
                "©ART" -> artist = firstDataText(moov, item)
            }
        }
        return Tags(json, title, artist)
    }

    private fun firstDataText(b: ByteArray, item: Box): String? =
        walk(b, item.bodyStart, item.end).firstOrNull { it.type == "data" }
            ?.let { dataText(b, it) }

    /** A 'data' atom body is: type indicator (4 bytes) + locale (4 bytes) + value. */
    private fun dataText(b: ByteArray, data: Box): String? =
        text(b, data.bodyStart + 8, data.end)

    private fun text(b: ByteArray, from: Int, to: Int): String? {
        if (from < 0 || to < from || to > b.size) return null
        return String(b, from, to - from, Charsets.UTF_8)
    }

    private fun u32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, off: Int): Long = (u32(b, off) shl 32) or u32(b, off + 4)
}
