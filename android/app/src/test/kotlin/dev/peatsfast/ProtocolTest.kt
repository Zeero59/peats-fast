package dev.peatsfast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
fun bytes(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** Expected bytes come from recordings of other SoundPEATS models and from the public protocol notes. */
class ProtocolTest {
    @Test fun frames() {
        assertEquals("ff040000000a0309", hex(Protocol.encode(0x0309)))
        assertEquals("ff040001000a031102", hex(Protocol.encode(Prop.ANC.set, byteArrayOf(2))))
        assertEquals("ff040001000a030f01", hex(Protocol.encode(Prop.GAME.set, byteArrayOf(1))))
        assertEquals("ff04000a001d0e0201010000012c01681000",
            hex(Protocol.encode(Protocol.EQ_BAND, Protocol.eqBand(1, 1, 0.0, Band(100, 1.0, 6.0)), Protocol.VENDOR_EQ)))
    }

    @Test fun eqBands() {
        assertEquals("0a010000005d00b41ccc", hex(Protocol.eqBand(10, 1, 0.0, Band(31, 1.8, 3.0))))
        assertEquals("0a0a0000bb80fe981ccc", hex(Protocol.eqBand(10, 10, 0.0, Band(16000, 1.8, -6.0))))
        assertEquals("0909ff6abb80fe98168f", hex(Protocol.eqBand(9, 9, -2.5, Band(16000, 1.41, -6.0))))
    }

    @Test fun parserHandlesAnySplit() {
        val stream = bytes("00 01 ff030002000a83060055 ff040005000a83aa0001ff0203 ff030002000a83100002")
        for (cut in 0..stream.size) {
            val p = FrameParser()
            val got = p.feed(stream.copyOfRange(0, cut)) + p.feed(stream.copyOfRange(cut, stream.size))
            assertEquals("cut $cut", listOf("000a 8306 0055", "000a 83aa 0001ff0203", "000a 8310 0002"), got.map { it.toString() })
        }
    }

    @Test fun firmware() {
        assertEquals("S5_20250605_V0.4.9", Protocol.text(bytes("0053355f32303235303630355f56302e342e39")))
        assertTrue(SpacePro.matches("ZKLXSPACEPRO_20250428_v1.0.17"))
        assertFalse(SpacePro.matches("ZKLXT3PRO_20250428_v0.0.31"))
        assertFalse(SpacePro.matches("JLSPACELITE_1_2"))
    }

    @Test fun curves() {
        SpacePro.presets.forEach { (name, c) -> assertEquals(name, 10, c.size) }
        assertEquals(-5.0, SpacePro.custom(DoubleArray(10) { 6.0 })[7].gainDb, 1e-9)
        assertEquals(17.0, SpacePro.custom(DoubleArray(10) { 99.0 })[0].gainDb, 1e-9)
    }
}
