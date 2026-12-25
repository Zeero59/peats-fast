package dev.peatsfast

import android.graphics.Bitmap
import android.os.VibrationEffect
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The screen by itself, in states that are hard to reach by hand. Pictures go to build/screens.
 * On Android 13, because the simulator has only placeholder wallpaper colours for later versions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private class Asked : Actions {
        val log = ArrayList<String>()
        override fun set(prop: Prop, value: Int) { log += "$prop=$value" }
        override fun preset(name: String) { log += name }
        override fun sliders(db: DoubleArray, done: Boolean) { log += "sliders" }
        override fun feel(feel: Feel) { log += "~$feel" }
        override fun strength(s: Strength) { log += "$s" }
        override fun allow() { log += "allow" }
        override fun turnOnBluetooth() { log += "bluetooth" }
        override fun bluetoothSettings() { log += "settings" }
        override fun choose() { log += "choose" }
        override fun addTile() { log += "tile" }
        override fun copyLog() { log += "log" }
    }

    private val asked = Asked()
    private val normal = State(connected = true, answered = true, battery = 85, firmware = "ZKLXSPACEPRO_20250701_v1.0.17",
        values = mapOf(Prop.ANC to 1, Prop.GAME to 1, Prop.MOVIE to 0, Prop.MULTIPOINT to 1, Prop.PROMPT_VOLUME to 45))

    private fun show(s: Snapshot, name: String) {
        screen.setContent { AppTheme { MainScreen(s, Strength.STRONG, true, asked) } }
        screen.waitForIdle()
        val b = screen.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(sdk = [33], qualifiers = "w411dp-h891dp-420dpi")
    fun phone() = show(Snapshot(Link.CONNECTED, normal, "Default", DoubleArray(10)), "1-phone")

    @Test @Config(sdk = [33], qualifiers = "w411dp-h1750dp-320dpi")
    fun everythingLight() {
        val curve = doubleArrayOf(6.0, 4.0, 2.5, 0.0, -1.0, 0.0, 1.5, 3.0, -2.0, 0.0)
        show(Snapshot(Link.CONNECTED, normal.copy(values = normal.values + (Prop.ANC to 2)), SpacePro.CUSTOM, curve), "2-light")
    }

    @Test @Config(sdk = [33], qualifiers = "w411dp-h1250dp-night-320dpi")
    fun everythingDark() {
        show(Snapshot(Link.CONNECTED, normal, "Rock", DoubleArray(10)), "3-dark")
        screen.onNodeWithText("Transparency").performClick()
        assertEquals(listOf("~TRANSPARENCY", "ANC=2"), asked.log)
    }

    @Test @Config(sdk = [33], qualifiers = "w411dp-h1250dp-320dpi")
    fun withoutPermission() {
        show(Snapshot(Link.NO_PERMISSION, State(), null, DoubleArray(10)), "4-no-permission")
        screen.onNodeWithText("Noise cancelling").performClick()
        assertTrue("controls that cannot work do nothing", asked.log.isEmpty())
        screen.onNodeWithText("Allow").performClick()
        assertEquals(listOf("~TAP", "allow"), asked.log)
    }

    @Test @Config(sdk = [33], qualifiers = "w360dp-h780dp-480dpi")
    fun smallPhone() = show(Snapshot(Link.CONNECTED, normal.copy(values = normal.values + (Prop.ANC to 0), battery = 12), "Default", DoubleArray(10)), "6-small")

    /** Large text on a small phone must not cut anything off. */
    @Test @Config(sdk = [33], qualifiers = "w360dp-h1400dp-320dpi", fontScale = 1.5f)
    fun largeText() = show(Snapshot(Link.OFFLINE, normal.copy(answered = false), "Pop", DoubleArray(10)), "5-large-text")

    @Test @Config(sdk = [33])
    fun strongMeansFullPower() {
        for (f in Feel.entries) {
            // The peak of each waveform, as Android prints it.
            fun peak(e: VibrationEffect) = Regex("amplitude=([0-9.]+)").findAll(e.toString()).maxOf { it.groupValues[1].toFloat() }
            val strong = peak(Haptics.effect(f, Strength.STRONG.scale))
            assertTrue("$f $strong", if (f == Feel.STEP) strong > 0.7f else strong == 1f)
            assertTrue("$f", peak(Haptics.effect(f, Strength.LIGHT.scale)) < strong / 2)
        }
    }
}
