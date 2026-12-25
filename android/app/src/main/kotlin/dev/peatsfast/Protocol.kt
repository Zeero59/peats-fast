package dev.peatsfast

import kotlin.math.roundToInt

/** One control message. Layout: FF, version, flags, payload length, vendor (2), command (2), payload. No checksum. */
class Frame(val vendor: Int, val command: Int, val payload: ByteArray) {
    override fun toString() = "%04x %04x %s".format(vendor, command, payload.joinToString("") { "%02x".format(it) })
}

object Protocol {
    const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
    const val VENDOR = 0x000A
    const val VENDOR_EQ = 0x001D
    const val GET_FIRMWARE = 0x0309
    const val GET_BATTERY_LEFT = 0x0306
    const val GET_BATTERY_RIGHT = 0x0307
    const val EQ_BAND = 0x0E02
    const val EQ_ACK = 0x0F82

    // Left out on purpose: voice prompt language (03 22). A T3 Pro, a sibling with the same chip
    // vendor, went into a permanent boot loop after it. Factory reset (03 05) is left out too.

    fun reply(get: Int) = get or 0x8000

    fun encode(command: Int, payload: ByteArray = ByteArray(0), vendor: Int = VENDOR): ByteArray {
        require(payload.size <= 255)
        val head = byteArrayOf(
            0xFF.toByte(), 0x04, 0x00, payload.size.toByte(),
            (vendor shr 8).toByte(), vendor.toByte(), (command shr 8).toByte(), command.toByte(),
        )
        return head + payload
    }

    /** Payload of one EQ band. The scale factors are the firmware's. Q is truncated, as the official app does. */
    fun eqBand(count: Int, index: Int, masterDb: Double, band: Band): ByteArray {
        val out = ByteArray(10)
        out[0] = count.toByte()
        out[1] = index.toByte()
        fun put(at: Int, v: Int) { out[at] = (v shr 8).toByte(); out[at + 1] = v.toByte() }
        put(2, (masterDb * 60).roundToInt())
        put(4, band.hz * 3)
        put(6, (band.gainDb * 60).roundToInt())
        put(8, (band.q * 4096).toInt())
        return out
    }

    /** The useful value is the last byte: replies carry a leading status byte. */
    fun value(payload: ByteArray): Int? = payload.lastOrNull()?.let { it.toInt() and 0xFF }

    /** "ZKLXSPACEPRO_20250428_v1.0.17", with or without a leading status byte or padding. */
    fun text(payload: ByteArray) = payload.map { it.toInt().toChar() }.filter { it in '!'..'~' }.joinToString("")
}

/** Rebuilds frames from a byte stream: a read may hold half a frame or several. */
class FrameParser {
    private var buf = ByteArray(0)

    fun reset() { buf = ByteArray(0) }

    fun feed(bytes: ByteArray): List<Frame> {
        buf += bytes
        val out = ArrayList<Frame>()
        var i = 0
        while (true) {
            while (i < buf.size && buf[i] != 0xFF.toByte()) i++
            if (buf.size - i < 8) break
            val len = u8(i + 3)
            if (buf.size - i < 8 + len) break
            out += Frame(u8(i + 4) shl 8 or u8(i + 5), u8(i + 6) shl 8 or u8(i + 7), buf.copyOfRange(i + 8, i + 8 + len))
            i += 8 + len
        }
        buf = buf.copyOfRange(i, buf.size)
        return out
    }

    private fun u8(i: Int) = buf[i].toInt() and 0xFF
}

/** A setting: its read command, its write command, and whether SoundPEATS lists it for the Space Pro. */
enum class Prop(val get: Int, val set: Int, val listed: Boolean = true) {
    ANC(0x0310, 0x0311),
    GAME(0x030E, 0x030F),
    MOVIE(0x0327, 0x0328),
    MULTIPOINT(0x0314, 0x0315),
    PROMPT_VOLUME(0x0319, 0x0320),

    /** Not in SoundPEATS' list for this model; shown only if the headphones answer it. */
    LDAC(0x0338, 0x0339, listed = false),
}

object Anc { const val OFF = 0; const val ON = 1; const val TRANSPARENCY = 2 }
