package it.felixvision.tv.ui.player

/** Velocità disponibili nel VOD e nel replay; la diretta resta sempre a 1×. */
object PlaybackSpeed {
    val choices: List<Float> = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

    fun next(current: Float): Float {
        val index = choices.indexOfFirst { kotlin.math.abs(it - current) < 0.001f }
        return choices[((index.coerceAtLeast(0) + 1) % choices.size)]
    }

    fun label(speed: Float): String {
        val value = if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()
        return "${value.replace('.', ',')}×"
    }
}
