package dev.peatsfast

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.StatusBarManager
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity(), Actions {
    private lateinit var haptics: Haptics
    private var snapshot by mutableStateOf<Snapshot?>(null)
    private var strength by mutableStateOf(Strength.STRONG)

    private val main = Handler(Looper.getMainLooper())
    private var polls = 0
    private val poll = object : Runnable {
        override fun run() {
            Headset.poll(withBattery = ++polls % 12 == 0)
            main.postDelayed(this, 5000)
        }
    }
    private var curve: DoubleArray? = null
    private val sendCurve = Runnable { curve?.let { curve = null; Headset.custom(it) } }
    private val show: (Snapshot) -> Unit = { snapshot = it }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) Headset.hold("screen")
        // Refused for good: Android asks no more, and only its settings can undo it.
        else if (askedByHand && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
    private var askedByHand = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Headset.init(this)
        haptics = Haptics(this)
        strength = haptics.strength
        snapshot = Headset.snapshot
        setContent {
            AppTheme { snapshot?.let { MainScreen(it, strength, Build.VERSION.SDK_INT >= 33, this) } }
        }
        if (savedInstanceState == null && !Headset.permitted(this)) askPermission()
    }

    override fun onStart() {
        super.onStart()
        Headset.listen(show)
        Headset.hold("screen")
        main.postDelayed(poll, 5000)
    }

    override fun onStop() {
        super.onStop()
        main.removeCallbacks(poll)
        main.removeCallbacks(sendCurve)
        sendCurve.run()
        Headset.unlisten(show)
        Headset.release("screen")
    }

    private fun askPermission() {
        if (Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun open(i: Intent) { try { startActivity(i) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) } }

    // ---- What the screen asks for.

    override fun set(prop: Prop, value: Int) = Headset.set(prop, value)
    override fun preset(name: String) = Headset.preset(name)

    /** Heard while dragging, without flooding the link. */
    override fun sliders(db: DoubleArray, done: Boolean) {
        val waiting = curve != null
        curve = db
        if (done) { main.removeCallbacks(sendCurve); sendCurve.run() }
        else if (!waiting) main.postDelayed(sendCurve, 250)
    }

    override fun feel(feel: Feel) = haptics.play(feel)
    override fun strength(s: Strength) { haptics.strength = s; strength = s }
    override fun allow() { askedByHand = true; askPermission() }
    override fun turnOnBluetooth() = open(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    override fun bluetoothSettings() = open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    @SuppressLint("MissingPermission")
    override fun choose() {
        val devices = Headset.paired()
        if (devices.isEmpty()) return bluetoothSettings()
        AlertDialog.Builder(this).setTitle(R.string.choose)
            .setItems(devices.map { it.name ?: it.address }.toTypedArray()) { _, i -> Headset.choose(devices[i]) }.show()
    }

    override fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, AncTile::class.java), getString(R.string.tile), Icon.createWithResource(this, R.drawable.ic_anc), mainExecutor) {}
    }

    override fun copyLog() = Headset.diagnostics {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Peats Fast", haptics.describe() + "\n" + it))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}
