package dev.peatsfast

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

enum class Link { IDLE, NO_PERMISSION, BLUETOOTH_OFF, NOT_PAIRED, CONNECTING, CONNECTED, OFFLINE }

/** All the screen and the tile draw from. */
class Snapshot(val link: Link, val state: State, val eq: String?, val userDb: DoubleArray)

/**
 * The connection, shared by the screen and the tile. It is open while something holds it and a
 * little longer, so that the next tap is instant; then the channel, which only one app can have, is freed.
 * What was last seen is kept, so the screen never starts empty.
 */
@SuppressLint("MissingPermission", "StaticFieldLeak")
object Headset {
    private const val LINGER_MS = 20_000L
    private val h = Handler(HandlerThread("headset").apply { start() }.looper)
    private val main = Handler(Looper.getMainLooper())

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var session: Session

    @Volatile lateinit var snapshot: Snapshot
        private set
    private val listeners = LinkedHashSet<(Snapshot) -> Unit>() // Main thread only.

    // Below: headset thread only.
    private val holders = HashSet<String>()
    private var link = Link.IDLE
    private var eq: String? = null
    private var userDb = DoubleArray(10)
    private var attempt = 0
    private var failures = 0
    private var listening = false
    @Volatile private var socket: BluetoothSocket? = null
    private val log = ArrayDeque<String>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("headset", Context.MODE_PRIVATE)
        val values = Prop.entries.filter { prefs.contains(it.name) }.associateWith { prefs.getInt(it.name, 0) }
        val battery = prefs.getInt("battery", -1).takeIf { it >= 0 }
        eq = prefs.getString("eq", null)
        prefs.getString("userDb", null)?.split(",")?.mapNotNull { it.toDoubleOrNull() }
            ?.takeIf { it.size == 10 }?.let { userDb = it.toDoubleArray() }
        val clock = object : Scheduler {
            override val now get() = SystemClock.elapsedRealtime()
            override fun after(ms: Long, block: () -> Unit) { h.postDelayed(block, ms) }
        }
        session = Session(clock, State(battery = battery, values = values), ::note) { publish() }
        snapshot = Snapshot(link, session.state, eq, userDb)
    }

    // ---- For the screen and the tile, from the main thread.

    fun listen(l: (Snapshot) -> Unit) { listeners += l; l(snapshot) }
    fun unlisten(l: (Snapshot) -> Unit) { listeners -= l }

    fun hold(who: String) { h.post { holders += who; failures = 0; if (link != Link.CONNECTED && link != Link.CONNECTING) connect() } }

    fun release(who: String) {
        h.post {
            holders -= who
            h.postDelayed({ if (holders.isEmpty()) { save(); drop(Link.IDLE) } }, LINGER_MS)
            save()
        }
    }

    fun set(prop: Prop, value: Int) { h.post { session.set(prop, value) } }

    fun preset(name: String) {
        h.post {
            eq = name
            session.applyEq(if (name == SpacePro.CUSTOM) SpacePro.custom(userDb) else SpacePro.presets.getValue(name))
            publish(); save()
        }
    }

    fun custom(db: DoubleArray) {
        val copy = db.copyOf()
        h.post { userDb = copy; eq = SpacePro.CUSTOM; session.applyEq(SpacePro.custom(copy)); publish() }
    }

    fun poll(withBattery: Boolean) { h.post { session.poll(withBattery) } }

    fun choose(device: BluetoothDevice) {
        prefs.edit().putString("address", device.address).apply()
        h.post { drop(Link.IDLE); failures = 0; connect() }
    }

    fun paired(): List<BluetoothDevice> = if (!permitted(app)) emptyList() else adapter()?.bondedDevices.orEmpty().toList()

    /** Whether the headphones are on and connected to this phone right now. The platform has the answer but no public call for it. */
    fun nearby(): Boolean = try {
        permitted(app) && device()?.let { it.javaClass.getMethod("isConnected").invoke(it) as Boolean } == true
    } catch (_: Exception) { false }

    fun diagnostics(done: (String) -> Unit) {
        h.post {
            val s = session.state
            val text = buildString {
                appendLine("Peats Fast 2.0, Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("link $link, firmware ${s.firmware}, battery ${s.battery}, answered ${s.live}, values ${s.values}, eq $eq")
                log.forEach { appendLine(it) }
            }
            main.post { done(text) }
        }
    }

    fun permitted(c: Context) = Build.VERSION.SDK_INT < 31 ||
        c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // ---- Connection.

    private fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    private fun device(): BluetoothDevice? {
        val bonded = adapter()?.bondedDevices.orEmpty()
        val chosen = prefs.getString("address", null)
        return bonded.find { it.address == chosen } ?: bonded.find { it.name.orEmpty().contains("space pro", ignoreCase = true) }
    }

    private fun connect() {
        if (holders.isEmpty()) return
        if (!permitted(app)) return become(Link.NO_PERMISSION)
        listenToSystem()
        if (adapter()?.isEnabled != true) return become(Link.BLUETOOTH_OFF)
        val device = device() ?: return become(Link.NOT_PAIRED)
        become(Link.CONNECTING)
        val mine = ++attempt
        thread(name = "headset-link") {
            val s = open(device, mine)
            h.post {
                if (mine != attempt) return@post close(s)
                if (s == null) return@post retry()
                failures = 0
                session.attach { bytes ->
                    try { s.outputStream.write(bytes); s.outputStream.flush() } catch (e: IOException) { note("write failed: ${e.message}"); close(s) }
                }
                become(Link.CONNECTED)
                thread(name = "headset-read") { readUntilClosed(s, mine) }
            }
        }
    }

    /** The plain way first. The other two only if that failed at once: a slow failure means the headphones are away. */
    private fun open(device: BluetoothDevice, mine: Int): BluetoothSocket? {
        val uuid = UUID.fromString(Protocol.SPP_UUID)
        val ways = listOf<Pair<String, () -> BluetoothSocket>>(
            "secure" to { device.createRfcommSocketToServiceRecord(uuid) },
            "insecure" to { device.createInsecureRfcommSocketToServiceRecord(uuid) },
            "channel 1" to {
                device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket
            },
        )
        for ((name, make) in ways) {
            if (mine != attempt) return null
            val start = SystemClock.elapsedRealtime()
            var s: BluetoothSocket? = null
            try {
                s = make()
                socket = s
                s.connect()
                h.post { note("connected ($name) in ${SystemClock.elapsedRealtime() - start} ms") }
                return s
            } catch (e: Exception) {
                val took = SystemClock.elapsedRealtime() - start
                h.post { note("connect ($name) failed after $took ms: ${e.javaClass.simpleName} ${e.message}") }
                close(s)
                if (took > 3000) return null
            }
        }
        return null
    }

    private fun readUntilClosed(s: BluetoothSocket, mine: Int) {
        val buf = ByteArray(1024)
        try {
            while (true) {
                val n = s.inputStream.read(buf)
                if (n < 0) break
                val got = buf.copyOf(n)
                h.post { if (mine == attempt) session.received(got) }
            }
        } catch (_: IOException) {
        }
        close(s)
        h.post { if (mine == attempt) { note("link closed"); session.detach(); retry() } }
    }

    private fun retry() {
        attempt++
        if (holders.isEmpty()) return become(Link.IDLE)
        // Changing multipoint restarts the link, so one quiet second is normal and not worth an alarm.
        become(if (failures == 0) Link.CONNECTING else Link.OFFLINE)
        val mine = attempt
        h.postDelayed({ if (mine == attempt) connect() }, longArrayOf(800, 2000, 4000, 8000)[failures.coerceAtMost(3)])
        failures++
    }

    private fun drop(to: Link) {
        attempt++
        close(socket)
        socket = null
        if (session.state.connected) session.detach()
        if (to == Link.IDLE && listening && holders.isEmpty()) { app.unregisterReceiver(system); listening = false }
        become(to)
    }

    private fun close(s: BluetoothSocket?) { try { s?.close() } catch (_: IOException) {} }

    /** Connects the moment the headphones are switched on, rather than at the next retry. */
    private val system = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                    BluetoothAdapter.STATE_ON -> { failures = 0; connect() }
                    BluetoothAdapter.STATE_OFF -> drop(Link.BLUETOOTH_OFF)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    @Suppress("DEPRECATION")
                    val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (link == Link.OFFLINE && d != null && d.address == device()?.address) { failures = 0; attempt++; connect() }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> if (link == Link.NOT_PAIRED) connect()
            }
        }
    }

    private fun listenToSystem() {
        if (listening) return
        listening = true
        val f = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(system, f, null, h, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(system, f, null, h)
    }

    private fun become(l: Link) { if (l != link) { link = l; publish() } }

    private fun publish() {
        val s = Snapshot(link, session.state, eq, userDb)
        snapshot = s
        main.post { if (snapshot === s) listeners.toList().forEach { it(s) } }
    }

    private fun save() {
        val e = prefs.edit()
        session.state.values.forEach { (p, v) -> e.putInt(p.name, v) }
        e.putInt("battery", session.state.battery ?: -1).putString("eq", eq).putString("userDb", userDb.joinToString(",")).apply()
    }

    private fun note(line: String) {
        if (log.size >= 300) log.removeFirst()
        log += "%.2f %s".format(java.util.Locale.ROOT, SystemClock.elapsedRealtime() / 1000.0, line)
    }
}
