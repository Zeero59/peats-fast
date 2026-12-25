package dev.peatsfast

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.os.Looper
import android.os.Vibrator
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowSystemClock
import java.io.PipedInputStream
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The whole app, from a tap on the screen to bytes on a simulated Bluetooth socket and back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class VirtualHeadsetTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val sent = CopyOnWriteArrayList<String>()
    private val values: MutableMap<Int, Int> = java.util.concurrent.ConcurrentHashMap(mapOf(0x0310 to 1, 0x030E to 0, 0x0327 to 0, 0x0314 to 1, 0x0319 to 45))
    private lateinit var socket: BluetoothSocket

    private fun headphones() = thread(isDaemon = true) {
        val from: PipedInputStream = shadowOf(socket).outputStreamSink
        val to = shadowOf(socket).inputStreamFeeder
        val parser = FrameParser()
        val buf = ByteArray(256)
        fun say(command: Int, vararg p: Int) {
            to.write(Protocol.encode(command, ByteArray(p.size) { p[it].toByte() })); to.flush()
        }
        while (true) {
            val n = try { from.read(buf) } catch (_: Exception) { return@thread }
            if (n < 0) return@thread
            for (f in parser.feed(buf.copyOf(n))) {
                sent += f.toString()
                val prop = Prop.entries.find { it.set == f.command && it.get in values }
                when {
                    f.vendor == Protocol.VENDOR_EQ -> {}
                    prop != null -> values[prop.get] = f.payload[0].toInt()
                    f.command == 0x0309 -> say(0x8309, *"ZKLXSPACEPRO_20250701_v1.0.17".map { it.code }.toIntArray())
                    f.command == 0x0306 -> say(0x8306, 0, 85)
                    f.command == 0x0307 -> say(0x8307, 0, 255)
                    f.command in values -> say(f.command or 0x8000, 0, values[f.command]!!)
                }
            }
        }
    }

    private fun pass(ms: Int) {
        repeat(ms / 25) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(25))
            Thread.sleep(3)
            shadowOf(Looper.getMainLooper()).idle()
        }
        screen.waitForIdle()
    }

    private fun tap(text: String) = screen.onNodeWithText(text).performScrollTo().performClick()

    @Test fun tapsReachTheHeadphones() {
        val app = RuntimeEnvironment.getApplication() as Application
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        @Suppress("DEPRECATION") val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setEnabled(true)
        val device = ShadowBluetoothDevice.newInstance("11:22:33:44:55:66")
        shadowOf(device).setName("SOUNDPEATS Space Pro")
        shadowOf(adapter).setBondedDevices(setOf(device))
        socket = device.createRfcommSocketToServiceRecord(java.util.UUID.fromString(Protocol.SPP_UUID))
        headphones()

        val vibrator = shadowOf(app.getSystemService(Vibrator::class.java))

        ActivityScenario.launch(MainActivity::class.java).use {
            pass(3000)
            screen.onNodeWithText("Connected").assertIsDisplayed()
            screen.onNodeWithContentDescription("Battery 85 percent").assertIsDisplayed()
            screen.onNodeWithText("Noise cancelling").assertIsOn()

            tap("Transparency")
            assertTrue("a tap is felt at once", vibrator.isVibrating)
            pass(1000)
            assertEquals(2, values[0x0310])
            assertEquals(1, sent.count { it.startsWith("000a 0311") })
            screen.onNodeWithText("Transparency").assertIsOn()
            screen.onNodeWithText("Noise cancelling").assertIsOff()

            tap("Game mode"); pass(1000)
            assertEquals(1, values[0x030E])

            tap("Bass boost"); pass(1500)
            assertEquals(10, sent.count { it.startsWith("001d 0e02") })
            screen.onNodeWithText("Bass boost").assertIsOn()

            tap("Custom"); pass(1500)
            sent.clear()
            screen.onNodeWithContentDescription("31 Hz").performScrollTo().performTouchInput { swipe(center, centerRight + Offset(100f, 0f), 300) }
            pass(1500)
            assertTrue("dragging sends curves, whole ones", sent.isNotEmpty() && sent.count { it.startsWith("001d 0e02") } % 10 == 0)
            assertEquals(12.0, Headset.snapshot.userDb[0], 0.0)

            screen.onNodeWithContentDescription("Voice prompt volume").performScrollTo().performTouchInput { swipe(center, centerRight + Offset(100f, 0f), 300) }
            pass(1000)
            assertEquals(100, values[0x0319])
            assertTrue("nothing risky was ever sent", sent.none { it.startsWith("000a 0322") || it.startsWith("000a 0305") || it.startsWith("000a 0316") })

            // "Off" is also a noise control mode, which comes first.
            screen.onNodeWithText("Light").performScrollTo().performClick(); pass(200)
            assertEquals(Strength.LIGHT, Haptics(app).strength)
            Haptics(app).strength = Strength.STRONG
        }
    }
}
