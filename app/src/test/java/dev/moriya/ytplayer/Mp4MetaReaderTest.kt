package dev.moriya.ytplayer

import dev.moriya.ytplayer.data.Mp4MetaReader
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Mp4MetaReaderTest {

    private fun box(type: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val size = body.size + 8
        out.write(byteArrayOf(
            (size ushr 24).toByte(), (size ushr 16).toByte(),
            (size ushr 8).toByte(), size.toByte()))
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        return out.toByteArray()
    }

    private fun dataAtom(text: String): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(byteArrayOf(0, 0, 0, 1)) // type indicator: UTF-8 text
        body.write(byteArrayOf(0, 0, 0, 0)) // locale
        body.write(text.toByteArray(Charsets.UTF_8))
        return box("data", body.toByteArray())
    }

    private fun namedText(type: String, reserved: Boolean, text: String): ByteArray {
        val body = ByteArrayOutputStream()
        if (reserved) body.write(byteArrayOf(0, 0, 0, 0))
        body.write(text.toByteArray(Charsets.UTF_8))
        return box(type, body.toByteArray())
    }

    private fun syntheticMoov(json: String): ByteArray {
        val freeform = box("----", concat(
            namedText("mean", reserved = true, "dev.moriya.ytdltest"),
            namedText("name", reserved = true, "meta.json"),
            dataAtom(json),
        ))
        val ilst = box("ilst", concat(
            box("©nam", dataAtom("テスト動画")),
            box("©ART", dataAtom("テストチャンネル")),
            freeform,
        ))
        val metaBody = ByteArrayOutputStream()
        metaBody.write(byteArrayOf(0, 0, 0, 0)) // version/flags
        metaBody.write(ilst)
        val udta = box("udta", box("meta", metaBody.toByteArray()))
        return box("moov", udta)
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    @Test
    fun extractsFreeformJsonAndStandardTags() {
        val json = """{"v":1,"id":"abc123","title":"テスト動画"}"""
        val tags = Mp4MetaReader.extractFromMoov(syntheticMoov(json))
        assertEquals(json, tags.metaJson)
        assertEquals("テスト動画", tags.title)
        assertEquals("テストチャンネル", tags.artist)
    }

    @Test
    fun emptyMoovYieldsNoTags() {
        val tags = Mp4MetaReader.extractFromMoov(box("moov", ByteArray(0)))
        assertNull(tags.metaJson)
        assertNull(tags.title)
        assertNull(tags.artist)
    }
}
