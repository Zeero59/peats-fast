package dev.peatsfast

/** Runs work later on the one thread that owns a [Session]. A test supplies a fake clock. */
interface Scheduler {
    val now: Long
    fun after(ms: Long, block: () -> Unit)
}

data class State(
    val connected: Boolean = false,
    /** The headphones have answered at least once on this connection. */
    val answered: Boolean = false,
    /** Connected for a while without any answer. */
    val silent: Boolean = false,
    val battery: Int? = null,
    val firmware: String? = null,
    val values: Map<Prop, Int> = emptyMap(),
    /** The settings answered on this connection. */
    val live: Set<Prop> = emptySet(),
) {
    val wrongModel get() = firmware != null && !SpacePro.matches(firmware)
}

/**
 * Everything said to the headphones, apart from opening the socket. It outlives connections.
 *
 * Taps show at once and are sent once: a write is never repeated, because the headphones often
 * act on it without confirming, and a repeat would replay the change and its voice prompt. The
 * truth is read back instead. Reads are harmless and are repeated freely.
 *
 * Not thread safe: call everything on the scheduler's thread.
 */
class Session(
    private val clock: Scheduler,
    initial: State = State(),
    private val log: (String) -> Unit = {},
    private val onChange: (State) -> Unit,
) {
    var state = initial
        private set

    private class Pending(val value: Int, val before: Int?, val expires: Long) { var sent = false }

    private var write: ((ByteArray) -> Unit)? = null
    private var ready = false
    private var firmwareRead = false
    private var connection = 0
    private val parser = FrameParser()
    private val queue = ArrayDeque<ByteArray>()
    private var pumping = false
    private var nextWrite = 0L
    private val pending = LinkedHashMap<Prop, Pending>()
    private var curve: List<Band>? = null
    private var curveExpires = 0L
    private var bandsQueued = 0

    fun attach(write: (ByteArray) -> Unit) {
        connection++
        this.write = write
        ready = false
        firmwareRead = false
        parser.reset()
        update(state.copy(connected = true, answered = false, silent = false, live = emptySet()))
        // Some firmware ignores what arrives in the first ~600 ms. Ask at once anyway, since a
        // quick one then shows its state immediately, and ask again for whatever went missing.
        whileConnected(FIRST_READ_MS) { readMissing() }
        whileConnected(SETTLE_MS) { becomeReady(); readMissing() }
        whileConnected(1800) { readMissing() }
        whileConnected(3500) { readMissing() }
        whileConnected(SILENT_MS) { if (!state.answered) update(state.copy(silent = true)) }
    }

    fun detach() {
        connection++
        write = null
        ready = false
        queue.clear()
        bandsQueued = 0
        pending.values.removeAll { it.sent }
        update(state.copy(connected = false, answered = false, silent = false, live = emptySet()))
    }

    fun received(bytes: ByteArray) {
        if (write == null) return
        for (f in parser.feed(bytes)) {
            log("< $f")
            if (!state.answered) update(state.copy(answered = true, silent = false))
            handle(f)
            becomeReady()
        }
    }

    /** Changes a setting. While a connection is being made it waits up to [WAIT_MS] for it, then lapses. */
    fun set(prop: Prop, value: Int) {
        val old = pending.remove(prop)
        val p = Pending(value, if (old != null && !old.sent) old.before else state.values[prop], clock.now + WAIT_MS)
        pending[prop] = p
        update(state.copy(values = state.values + (prop to value)))
        if (ready) flush() else clock.after(WAIT_MS) { if (pending[prop] === p && !p.sent) lapse(prop, p) }
    }

    /** The headphones never came: show what was there before the tap. */
    private fun lapse(prop: Prop, p: Pending) {
        pending.remove(prop)
        val back = if (p.before != null) state.values + (prop to p.before) else state.values - prop
        update(state.copy(values = back))
    }

    /** Sends a whole curve. While one is going out only the newest waits, so dragging a slider cannot pile up. */
    fun applyEq(bands: List<Band>) {
        curve = bands
        curveExpires = clock.now + WAIT_MS
        if (ready) flushEq()
    }

    /** Reads again what can change without the app: the buttons on the headphones, and the battery. */
    fun poll(withBattery: Boolean) {
        if (!ready || queue.isNotEmpty()) return
        Prop.entries.filter { it in state.live && it != Prop.PROMPT_VOLUME && it != Prop.LDAC }.forEach { read(it.get) }
        if (withBattery) readBattery()
    }

    private fun handle(f: Frame) {
        if (f.vendor != Protocol.VENDOR) return
        when (f.command) {
            Protocol.reply(Protocol.GET_FIRMWARE) -> {
                val s = Protocol.text(f.payload)
                if (s.isNotEmpty()) { firmwareRead = true; update(state.copy(firmware = s)) }
            }
            // One battery, reported as "left" by most over-ear firmware. 255 means unknown.
            Protocol.reply(Protocol.GET_BATTERY_LEFT) -> battery(f, true)
            Protocol.reply(Protocol.GET_BATTERY_RIGHT) -> battery(f, false)
            else -> {
                val prop = Prop.entries.find { Protocol.reply(it.get) == f.command } ?: return
                val v = Protocol.value(f.payload) ?: return
                val p = pending[prop]
                if (p != null) {
                    if (p.sent && v == p.value) pending.remove(prop)
                    else { update(state.copy(live = state.live + prop)); return } // An old value, on its way before the tap.
                }
                update(state.copy(values = state.values + (prop to v), live = state.live + prop))
            }
        }
    }

    private var leftKnown = false

    private fun battery(f: Frame, left: Boolean) {
        val v = Protocol.value(f.payload)?.takeIf { it <= 100 }
        if (left) leftKnown = v != null
        if (v != null && (left || !leftKnown)) update(state.copy(battery = v))
    }

    private fun becomeReady() {
        if (ready || write == null) return
        ready = true
        flush()
        flushEq()
    }

    private fun flush() {
        for ((prop, p) in pending.entries.toList()) {
            if (p.sent) continue
            if (clock.now >= p.expires) { lapse(prop, p); continue }
            p.sent = true
            send(Protocol.encode(prop.set, byteArrayOf(p.value.toByte())))
            whileConnected(600) { if (pending[prop] === p) read(prop.get) }
            whileConnected(TRUTH_MS) {
                if (pending[prop] === p) pending.remove(prop)
                // One setting can switch another off, so read them all.
                Prop.entries.filter { it in state.live || it == prop }.forEach { read(it.get) }
            }
        }
    }

    private fun flushEq() {
        val c = curve ?: return
        if (bandsQueued > 0) return
        curve = null
        if (clock.now >= curveExpires || state.wrongModel) return
        bandsQueued = c.size
        c.forEachIndexed { i, b ->
            send(Protocol.encode(Protocol.EQ_BAND, Protocol.eqBand(c.size, i + 1, SpacePro.MASTER_DB, b), Protocol.VENDOR_EQ))
        }
    }

    private fun readMissing() {
        if (!firmwareRead) read(Protocol.GET_FIRMWARE)
        Prop.entries.filter { it !in state.live }.forEach { read(it.get) }
        readBattery()
    }

    private fun readBattery() {
        read(Protocol.GET_BATTERY_LEFT)
        read(Protocol.GET_BATTERY_RIGHT)
    }

    private fun read(command: Int) {
        val frame = Protocol.encode(command)
        if (queue.none { it.contentEquals(frame) }) send(frame)
    }

    private fun send(frame: ByteArray) {
        if (write == null) return
        queue += frame
        pump()
    }

    /** Leaves [GAP_MS] between writes, as the official app does. The first goes out immediately. */
    private fun pump() {
        if (pumping) return
        while (queue.isNotEmpty()) {
            val wait = nextWrite - clock.now
            if (wait > 0) {
                pumping = true
                clock.after(wait) { pumping = false; pump() }
                return
            }
            val out = write ?: return
            val frame = queue.removeFirst()
            nextWrite = clock.now + GAP_MS
            FrameParser().feed(frame).forEach { log("> $it") }
            out(frame)
            if (frame[5] == Protocol.VENDOR_EQ.toByte() && bandsQueued > 0 && --bandsQueued == 0) flushEq()
        }
    }

    private fun whileConnected(ms: Long, block: () -> Unit) {
        val c = connection
        clock.after(ms) { if (c == connection) block() }
    }

    private fun update(s: State) {
        if (s == state) return
        state = s
        onChange(s)
    }

    companion object {
        const val GAP_MS = 50L
        const val FIRST_READ_MS = 50L
        const val SETTLE_MS = 700L
        const val SILENT_MS = 6000L
        const val TRUTH_MS = 3000L
        const val WAIT_MS = 15000L
    }
}
