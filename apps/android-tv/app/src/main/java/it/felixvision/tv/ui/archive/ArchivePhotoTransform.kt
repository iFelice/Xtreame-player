package it.felixvision.tv.ui.archive

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Trasformazione locale della foto nel visualizzatore dell'Archivio. */
data class ArchivePhotoTransform(
    val zoom: Float = MIN_ZOOM,
    val rotationDegrees: Float = 0f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
) {
    val isZoomed: Boolean get() = zoom > MIN_ZOOM + EPSILON
    val isTransformed: Boolean
        get() = isZoomed || abs(rotationDegrees) > EPSILON ||
            abs(translationX) > EPSILON || abs(translationY) > EPSILON

    /** Applica un fattore di zoom, mantenendo il valore nell'intervallo ammesso. */
    fun zoomBy(factor: Float): ArchivePhotoTransform {
        if (!factor.isFinite() || factor <= 0f) return this
        val nextZoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        return if (nextZoom <= MIN_ZOOM + EPSILON) {
            copy(zoom = MIN_ZOOM, translationX = 0f, translationY = 0f)
        } else {
            copy(zoom = nextZoom)
        }
    }

    /** Ruota in gradi, normalizzando il risultato fra 0 e 359. */
    fun rotateBy(degrees: Float): ArchivePhotoTransform {
        if (!degrees.isFinite()) return this
        val modulo = (rotationDegrees + degrees) % FULL_TURN
        val normalized = if (modulo < 0f) modulo + FULL_TURN else modulo
        return copy(rotationDegrees = if (normalized < EPSILON || FULL_TURN - normalized < EPSILON) 0f else normalized)
    }

    /** Sposta la foto senza lasciare vuoti oltre i limiti calcolati sul viewport. */
    fun panBy(delta: Offset, limits: Offset): ArchivePhotoTransform {
        if (!isZoomed) return copy(translationX = 0f, translationY = 0f)
        val maxX = limits.x.coerceAtLeast(0f)
        val maxY = limits.y.coerceAtLeast(0f)
        return copy(
            translationX = (translationX + delta.x).coerceIn(-maxX, maxX),
            translationY = (translationY + delta.y).coerceIn(-maxY, maxY),
        )
    }

    /** Massimo spostamento possibile dopo il fit, lo zoom e la rotazione correnti. */
    fun panLimits(
        viewportWidth: Float,
        viewportHeight: Float,
        imageWidth: Int,
        imageHeight: Int,
    ): Offset {
        if (!isZoomed || viewportWidth <= 0f || viewportHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) {
            return Offset.Zero
        }
        val fit = min(viewportWidth / imageWidth, viewportHeight / imageHeight)
        val fittedWidth = imageWidth * fit
        val fittedHeight = imageHeight * fit
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosine = abs(cos(radians)).toFloat()
        val sine = abs(sin(radians)).toFloat()
        val rotatedWidth = (cosine * fittedWidth + sine * fittedHeight) * zoom
        val rotatedHeight = (sine * fittedWidth + cosine * fittedHeight) * zoom
        return Offset(
            x = ((rotatedWidth - viewportWidth) / 2f).coerceAtLeast(0f),
            y = ((rotatedHeight - viewportHeight) / 2f).coerceAtLeast(0f),
        )
    }

    /** Ripristina zoom, rotazione e spostamento della foto corrente. */
    fun reset(): ArchivePhotoTransform = ArchivePhotoTransform()

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 4f
        private const val FULL_TURN = 360f
        private const val EPSILON = 0.001f
    }
}

/** Testo breve da mostrare nel visualizzatore, ad esempio "Zoom 150% · 90°". */
fun archivePhotoTransformLabel(transform: ArchivePhotoTransform): String {
    val zoomPercent = (transform.zoom * 100f).roundToInt()
    val rotation = ((transform.rotationDegrees.roundToInt() % 360) + 360) % 360
    return "Zoom $zoomPercent% · $rotation°"
}
