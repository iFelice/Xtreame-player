package it.felixvision.tv.ui.player

import android.view.KeyEvent as AndroidKeyEvent
import java.util.Locale
import kotlin.math.abs

/** Trasformazioni applicate al riquadro video, senza modificare la sorgente. */
data class PlayerVideoTransform(
    val zoom: Float = MIN_ZOOM,
    val rotationDegrees: Int = 0,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
) {
    val isZoomed: Boolean get() = zoom > MIN_ZOOM + EPSILON
    val isTransformed: Boolean
        get() = isZoomed || rotationDegrees != 0 || abs(translationX) > EPSILON || abs(translationY) > EPSILON

    val zoomLabel: String
        get() = "${String.format(Locale.ROOT, "%.2f", zoom).trimEnd('0').trimEnd('.').replace('.', ',')}×"

    fun zoomBy(
        factor: Float,
        contentWidth: Float,
        contentHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): PlayerVideoTransform {
        if (!factor.isFinite() || factor <= 0f) return this
        return copy(zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM))
            .constrainPan(contentWidth, contentHeight, viewportWidth, viewportHeight)
    }

    fun rotateBy(
        degrees: Int,
        contentWidth: Float,
        contentHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): PlayerVideoTransform {
        val rotation = ((rotationDegrees + degrees) % FULL_TURN + FULL_TURN) % FULL_TURN
        return copy(rotationDegrees = rotation)
            .constrainPan(contentWidth, contentHeight, viewportWidth, viewportHeight)
    }

    fun panBy(
        deltaX: Float,
        deltaY: Float,
        contentWidth: Float,
        contentHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): PlayerVideoTransform = copy(
        translationX = translationX + deltaX,
        translationY = translationY + deltaY,
    ).constrainPan(contentWidth, contentHeight, viewportWidth, viewportHeight)

    /** Scala uniforme che mostra per intero il riquadro ruotato prima dello zoom utente. */
    fun rotationFitScale(
        contentWidth: Float,
        contentHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): Float {
        if (rotationDegrees % HALF_TURN == 0 ||
            contentWidth <= 0f || contentHeight <= 0f ||
            viewportWidth <= 0f || viewportHeight <= 0f
        ) {
            return 1f
        }
        return minOf(
            viewportWidth / contentHeight,
            viewportHeight / contentWidth,
        ).coerceAtLeast(0f)
    }

    fun reset(): PlayerVideoTransform = PlayerVideoTransform()

    private fun constrainPan(
        contentWidth: Float,
        contentHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): PlayerVideoTransform {
        if (!isZoomed ||
            contentWidth <= 0f || contentHeight <= 0f ||
            viewportWidth <= 0f || viewportHeight <= 0f
        ) {
            return copy(translationX = 0f, translationY = 0f)
        }
        val quarterTurn = rotationDegrees % HALF_TURN != 0
        val rotatedWidth = if (quarterTurn) contentHeight else contentWidth
        val rotatedHeight = if (quarterTurn) contentWidth else contentHeight
        val fitScale = rotationFitScale(contentWidth, contentHeight, viewportWidth, viewportHeight)
        val maxX = ((rotatedWidth * zoom * fitScale - viewportWidth) / 2f).coerceAtLeast(0f)
        val maxY = ((rotatedHeight * zoom * fitScale - viewportHeight) / 2f).coerceAtLeast(0f)
        return copy(
            translationX = translationX.coerceIn(-maxX, maxX),
            translationY = translationY.coerceIn(-maxY, maxY),
        )
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
        private const val EPSILON = 0.001f
        private const val HALF_TURN = 180
        private const val FULL_TURN = 360
    }
}

enum class PlayerVideoAction {
    ZOOM_IN,
    ZOOM_OUT,
    ROTATE_CLOCKWISE,
    ROTATE_COUNTERCLOCKWISE,
}

/** Gli strumenti video non si applicano alla diretta, salvo quando è in modalità replay. */
fun playerVideoToolsAvailable(source: PlaybackSource, isReplay: Boolean): Boolean =
    source !is PlaybackSource.Live || isReplay

/** Tasti coerenti con il visualizzatore foto: colori e, ove disponibili, R/Q e +/−. */
fun playerVideoActionForKeyCode(keyCode: Int): PlayerVideoAction? = when (keyCode) {
    AndroidKeyEvent.KEYCODE_PROG_RED,
    AndroidKeyEvent.KEYCODE_ZOOM_IN,
    AndroidKeyEvent.KEYCODE_PLUS,
    -> PlayerVideoAction.ZOOM_IN

    AndroidKeyEvent.KEYCODE_PROG_GREEN,
    AndroidKeyEvent.KEYCODE_ZOOM_OUT,
    AndroidKeyEvent.KEYCODE_MINUS,
    -> PlayerVideoAction.ZOOM_OUT

    AndroidKeyEvent.KEYCODE_PROG_BLUE,
    AndroidKeyEvent.KEYCODE_R,
    -> PlayerVideoAction.ROTATE_CLOCKWISE

    AndroidKeyEvent.KEYCODE_PROG_YELLOW,
    AndroidKeyEvent.KEYCODE_Q,
    -> PlayerVideoAction.ROTATE_COUNTERCLOCKWISE

    else -> null
}
