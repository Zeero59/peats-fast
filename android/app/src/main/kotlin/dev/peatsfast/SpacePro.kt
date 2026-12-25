package dev.peatsfast

class Band(val hz: Int, val q: Double, val gainDb: Double)

/** The Space Pro's equaliser: SoundPEATS' own curves for firmware code ZKLXSPACEPRO, always ten bands. */
object SpacePro {
    const val MASTER_DB = -4.0
    const val USER_RANGE_DB = 12

    /** Whether a firmware string is this model's. The curves are tuned for its drivers and must not go to another. */
    fun matches(firmware: String) = firmware.uppercase().replace("_", "").contains("SPACEPRO")

    private val Q = doubleArrayOf(1.0, 1.3, 1.5, 1.5, 1.5, 0.75, 1.5, 4.5, 1.5, 1.5)

    private fun curve(hz9: Int, vararg gains: Double): List<Band> {
        val hz = intArrayOf(31, 120, 250, 500, 1000, 2000, 4000, 6800, hz9, 12000)
        return gains.mapIndexed { i, g -> Band(hz[i], Q[i], g) }
    }

    /** The factory tuning. Custom sliders are added on top of it. */
    val stock = curve(9000, 5.0, -2.5, 0.1, 0.1, 0.1, 2.0, 0.1, -11.0, 0.1, 0.1)

    val presets = linkedMapOf(
        "Default" to stock,
        "Bass boost" to curve(8000, 5.0, 1.0, 3.0, 1.0, 0.1, 2.0, 0.1, -11.0, 0.1, 0.1),
        "Bass cut" to curve(8000, 2.0, -4.0, -3.0, -1.0, 0.1, 2.0, 0.1, -11.0, 0.1, 0.1),
        "Treble boost" to curve(8000, 5.0, -2.5, 0.1, 0.1, 0.1, 4.0, 2.0, -8.0, 2.0, 2.0),
        "Electronic" to curve(8000, 5.0, 0.5, 2.0, 1.0, 0.1, 2.0, 3.0, -8.0, 3.0, 1.0),
        "Pop" to curve(8000, 2.0, 0.5, 2.0, 2.0, 1.0, 1.0, -1.0, -11.0, 0.1, 0.1),
        "Classical" to curve(8000, 4.0, 2.0, 2.0, 1.0, 0.1, -1.0, -1.0, -13.0, -1.0, 0.1),
        "Rock" to curve(8000, 4.0, 2.0, 3.0, -1.0, 0.1, 2.0, 3.0, -8.0, 3.0, 2.0),
        "Folk" to curve(8000, 2.0, -3.0, 1.0, -1.0, 1.0, 4.0, 1.0, -11.0, 1.0, 1.0),
    )

    const val CUSTOM = "Custom"

    fun custom(userDb: DoubleArray) = stock.mapIndexed { i, b ->
        Band(b.hz, b.q, b.gainDb + userDb[i].coerceIn(-USER_RANGE_DB.toDouble(), USER_RANGE_DB.toDouble()))
    }
}
