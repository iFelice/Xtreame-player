package it.felixvision.tv.ui.player

/** Solo Archivio: valori interi in decimi; la conversione in Float avviene al confine con VLC. */
object PlaybackSpeed {
    const val MIN = 1
    const val NORMAL = 10
    const val MAX = 30
    const val PREVIEW_DELAY_MILLIS = 1_500L
    val presets = listOf(3, 5, 7, NORMAL, 15, 20)

    fun clamp(tenths: Int): Int = tenths.coerceIn(MIN, MAX)

    fun rate(tenths: Int): Float = clamp(tenths) / 10f

    fun label(tenths: Int): String {
        val value = clamp(tenths)
        val fraction = if (value % 10 == 0) "" else ",${value % 10}"
        return "${value / 10}$fraction×"
    }
}

enum class SpeedPanel { PRESETS, CUSTOM }
