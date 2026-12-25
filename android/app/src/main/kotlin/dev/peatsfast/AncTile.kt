package dev.peatsfast

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings: noise cancelling, transparency, off, without opening the app. */
class AncTile : TileService() {
    private val draw: (Snapshot) -> Unit = ::draw

    override fun onStartListening() {
        Headset.init(this)
        Headset.listen(draw)
        // Opening the shade must not go looking for headphones that are switched off.
        if (Headset.nearby()) Headset.hold("tile")
    }

    override fun onStopListening() {
        Headset.unlisten(draw)
        Headset.release("tile")
    }

    override fun onClick() {
        if (!Headset.permitted(this)) return openApp()
        Headset.hold("tile")
        val (next, feel) = when (Headset.snapshot.state.values[Prop.ANC]) {
            Anc.ON -> Anc.TRANSPARENCY to Feel.TRANSPARENCY
            Anc.TRANSPARENCY -> Anc.OFF to Feel.ANC_OFF
            else -> Anc.ON to Feel.ANC
        }
        Haptics(this).play(feel)
        Headset.set(Prop.ANC, next)
    }

    private fun draw(s: Snapshot) {
        val tile = qsTile ?: return
        val mode = s.state.values[Prop.ANC]
        tile.state = if (mode == Anc.ON || mode == Anc.TRANSPARENCY) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val (icon, name) = when (mode) {
            Anc.ON -> R.drawable.ic_anc to R.string.anc_on
            Anc.TRANSPARENCY -> R.drawable.ic_transparency to R.string.anc_transparency
            else -> R.drawable.ic_off to R.string.anc_off
        }
        tile.icon = Icon.createWithResource(this, icon)
        tile.label = getString(R.string.tile)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = getString(if (s.link == Link.OFFLINE) R.string.not_connected else name)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        else startActivityAndCollapse(i)
    }
}
