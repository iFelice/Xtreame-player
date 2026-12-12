package it.felixvision.tv.ui.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

/**
 * Un'unica anteprima pendente. La sostituzione o la conferma la interrompono
 * subito dal gestore del tasto, senza aspettare il frame che aggiorna il popup.
 * Lo scope appartiene a Personalizza: chiudendolo si annulla anche il timer.
 */
internal class SpeedPreview(
    initial: Int,
    private val scope: CoroutineScope,
    private val onPreview: (Int) -> Unit,
) {
    private var applied = initial
    private var pending: Job? = null

    fun schedule(tenths: Int) {
        cancel()
        if (tenths == applied) return
        pending = scope.launch {
            delay(PlaybackSpeed.PREVIEW_DELAY_MILLIS)
            onPreview(tenths)
            applied = tenths
        }
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }
}
