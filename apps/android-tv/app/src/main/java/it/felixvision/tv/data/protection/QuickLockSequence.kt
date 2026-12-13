package it.felixvision.tv.data.protection

/** Tre pressioni distinte, non il suffisso di un numero di canale (es. 1000). */
class QuickLockSequence {
    private var first = 0L
    private var last = 0L
    private var count = 0

    fun reset() { count = 0 }

    fun press(digit: Int?, time: Long, repeat: Boolean = false): Boolean {
        if (repeat) return false
        if (digit == null || time - last >= 2_000L || time < last) reset()
        if (digit == null) return false
        last = time
        if (count == 0) first = time
        if (digit != 0 || time - first > 1_500L) count = -1
        if (count < 0) return false
        count++
        if (count != 3) return false
        reset()
        return true
    }
}
