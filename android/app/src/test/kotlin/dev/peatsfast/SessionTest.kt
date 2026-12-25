package dev.peatsfast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeClock : Scheduler {
    override var now = 0L
    private class Job(val at: Long, val seq: Int, val block: () -> Unit)
    private val jobs = ArrayList<Job>()
    private var seq = 0
    override fun after(ms: Long, block: () -> Unit) { jobs += Job(now + ms, seq++, block) }
    fun run(ms: Long) {
        val end = now + ms
        while (true) {
            val j = jobs.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
            jobs.remove(j); now = maxOf(now, j.at); j.block()
        }
        now = end
    }
}

/** Behaves as the recorded models do: deaf at first, no direct answer to a write, silent on what it lacks. */
class FakeHeadset(private val clock: FakeClock, private val deafMs: Long = 600, private val replyMs: Long = 40) {
    val values = mutableMapOf(0x0310 to 0, 0x030E to 0, 0x0327 to 0, 0x0314 to 0, 0x0319 to 30)
    var firmware = "ZKLXSPACEPRO_20250701_v1.0.17"
    var mute = false
    var announceMs: Long? = null
    val writes = ArrayList<Pair<Long, String>>()
    val sets get() = writes.filter { it.second.length > 10 && it.second.startsWith("000a") }.map { it.second }
    val eq get() = writes.filter { it.second.startsWith("001d") }.map { it.second }
    private var since = 0L
    lateinit var session: Session

    fun connect() { since = clock.now; session.attach { got(it) } }

    private fun got(b: ByteArray) {
        val f = FrameParser().feed(b).single()
        writes += clock.now to f.toString()
        if (mute || clock.now - since < deafMs) return
        if (f.vendor == Protocol.VENDOR_EQ) return say(Protocol.EQ_ACK, byteArrayOf(1), Protocol.VENDOR_EQ)
        val prop = Prop.entries.find { it.set == f.command && it.get in values }
        when {
            prop != null -> {
                values[prop.get] = f.payload[0].toInt()
                announceMs?.let { ms -> clock.after(ms) { say(prop.get or 0x8000, byteArrayOf(0, values[prop.get]!!.toByte())) } }
            }
            f.command == 0x0309 -> say(0x8309, firmware.toByteArray())
            f.command == 0x0306 -> say(0x8306, byteArrayOf(0, 80))
            f.command == 0x0307 -> say(0x8307, byteArrayOf(0, -1))
            f.command in values -> say(f.command or 0x8000, byteArrayOf(0, values[f.command]!!.toByte()))
        }
    }

    fun say(command: Int, payload: ByteArray, vendor: Int = Protocol.VENDOR) {
        val frame = Protocol.encode(command, payload, vendor)
        clock.after(replyMs) { session.received(frame) }
    }
}

class SessionTest {
    private val clock = FakeClock()
    private val seen = ArrayList<State>()

    private fun make(h: FakeHeadset, initial: State = State()) =
        Session(clock, initial) { seen += it }.also { h.session = it }

    @Test fun readsEverythingDespiteTheDeafStart() {
        val h = FakeHeadset(clock); val s = make(h)
        h.values[0x0310] = 2
        h.connect(); clock.run(4000)
        assertEquals(80, s.state.battery)
        assertEquals(2, s.state.values[Prop.ANC])
        assertEquals(30, s.state.values[Prop.PROMPT_VOLUME])
        assertFalse(s.state.wrongModel)
        assertFalse("LDAC never answered", Prop.LDAC in s.state.live)
        assertEquals("only reads were sent", emptyList<String>(), h.sets)
    }

    @Test fun quickFirmwareShowsItsStateAtOnce() {
        val h = FakeHeadset(clock, deafMs = 0); val s = make(h)
        h.connect(); clock.run(500)
        assertTrue(s.state.live.containsAll(listOf(Prop.ANC, Prop.GAME, Prop.MOVIE, Prop.MULTIPOINT)))
    }

    @Test fun aTapShowsAtOnceAndIsSentOnce() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        val t = clock.now
        s.set(Prop.ANC, 1)
        assertEquals(1, s.state.values[Prop.ANC])
        assertEquals("written in the same instant", t, h.writes.last().first)
        clock.run(10000)
        assertEquals(listOf("000a 0311 01"), h.sets)
        assertEquals(1, s.state.values[Prop.ANC])
    }

    @Test fun neverResentEvenWithoutAnyAnswer() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        h.mute = true
        s.set(Prop.ANC, 1); clock.run(30000)
        assertEquals(1, h.sets.size)
    }

    @Test fun aRefusedChangeIsShownAsItReallyIs() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        h.values.remove(0x030E) // Now ignores game mode writes ...
        s.set(Prop.GAME, 1)
        h.values[0x030E] = 0 // ... and still reads as off.
        clock.run(1000)
        assertEquals("not yet decided", 1, s.state.values[Prop.GAME])
        clock.run(4000)
        assertEquals(0, s.state.values[Prop.GAME])
    }

    @Test fun quickTapsDoNotFlicker() {
        val h = FakeHeadset(clock); h.announceMs = 300; val s = make(h)
        h.connect(); clock.run(4000); seen.clear()
        s.set(Prop.ANC, 1); clock.run(100)
        s.set(Prop.ANC, 2); clock.run(100)
        s.set(Prop.ANC, 0); clock.run(8000)
        assertEquals(listOf("000a 0311 01", "000a 0311 02", "000a 0311 00"), h.sets)
        assertEquals(listOf(1, 2, 0), seen.map { it.values[Prop.ANC] }.fold(listOf<Int?>()) { l, v -> if (l.lastOrNull() == v) l else l + v })
    }

    @Test fun aTapWhileConnectingIsSentOnceReady() {
        val h = FakeHeadset(clock); val s = make(h)
        s.set(Prop.ANC, 1); clock.run(3000)
        h.connect(); clock.run(5000)
        assertEquals(listOf("000a 0311 01"), h.sets)
        assertEquals(1, h.values[0x0310])
        assertEquals(1, s.state.values[Prop.ANC])
    }

    @Test fun aTapIsNotAppliedLongAfterwards() {
        val h = FakeHeadset(clock); val s = make(h, State(values = mapOf(Prop.ANC to 0)))
        s.set(Prop.ANC, 1); clock.run(20000)
        assertEquals("shown as it was", 0, s.state.values[Prop.ANC])
        h.connect(); clock.run(5000)
        assertEquals(emptyList<String>(), h.sets)
    }

    @Test fun surviving_a_dropped_link() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        s.set(Prop.MULTIPOINT, 1); clock.run(200)
        s.detach(); assertFalse(s.state.connected); clock.run(2000)
        h.connect(); clock.run(5000)
        assertEquals(1, h.sets.size)
        assertEquals(1, s.state.values[Prop.MULTIPOINT])
    }

    @Test fun buttonsOnTheHeadphonesShowUp() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        h.values[0x0310] = 2; s.poll(false); clock.run(500)
        assertEquals(2, s.state.values[Prop.ANC])
    }

    @Test fun anEqCurveGoesOutWholeAndInOrder() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        s.applyEq(SpacePro.presets["Bass boost"]!!); clock.run(2000)
        assertEquals((1..10).map { "%02x".format(it) }, h.eq.map { it.substring(12, 14) })
        // 10 bands, band 1, master -4 dB, 31 Hz, +5 dB, Q 1.0
        assertEquals("001d 0e02 0a01ff10005d012c1000", h.eq[0])
        // 10 bands, band 8, 6800 Hz, -11 dB, Q 4.5
        assertEquals("001d 0e02 0a08ff104fb0fd6c4800", h.eq[7])
    }

    @Test fun draggingSendsOnlyTheFirstAndTheLastCurve() {
        val h = FakeHeadset(clock); val s = make(h)
        h.connect(); clock.run(4000)
        for (i in 1..20) { s.applyEq(SpacePro.custom(DoubleArray(10) { i / 2.0 })); clock.run(10) }
        clock.run(3000)
        assertEquals(20, h.eq.size)
        assertEquals("master, 31 Hz, 5 + 10 dB", "ff10005d0384", h.eq[10].substring(14, 26))
    }

    @Test fun anotherModelNeverGetsTheCurves() {
        val h = FakeHeadset(clock); h.firmware = "ZKLXT3PRO_20250428_v0.0.31"; val s = make(h)
        h.connect(); clock.run(4000)
        assertTrue(s.state.wrongModel)
        s.applyEq(SpacePro.stock); clock.run(2000)
        assertEquals(0, h.eq.size)
    }

    @Test fun saysSoWhenNothingAnswers() {
        val h = FakeHeadset(clock); h.mute = true; val s = make(h)
        h.connect(); clock.run(7000)
        assertTrue(s.state.silent)
        assertNull(s.state.battery)
    }

    @Test fun writesAreSpacedOut() {
        val h = FakeHeadset(clock); make(h)
        h.connect(); clock.run(5000)
        h.writes.zipWithNext { a, b -> assertTrue(b.first - a.first >= Session.GAP_MS) }
    }
}
