package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.Canvas

/** Operazioni minime necessarie al viewer per riprodurre un'immagine animata. */
interface ArchivePhotoAnimation {
    val width: Int
    val height: Int
    val durationMillis: Int

    fun setTime(timeMillis: Int)
    fun draw(canvas: Canvas, x: Float, y: Float)
}

/** Decodifica un'immagine animata; l'implementazione Android usa [android.graphics.Movie]. */
fun interface ArchivePhotoAnimationDecoder {
    fun decode(bytes: ByteArray): ArchivePhotoAnimation?
}

/** Contenuto immagine dell'Archivio, statico oppure animato. */
sealed interface ArchivePhotoAsset {
    /** Anteprima statica usata nel caricamento e per una GIF prima del primo frame. */
    val previewBitmap: Bitmap
    val width: Int
    val height: Int

    data class Still(val bitmap: Bitmap) : ArchivePhotoAsset {
        override val previewBitmap: Bitmap get() = bitmap
        override val width: Int get() = bitmap.width
        override val height: Int get() = bitmap.height
    }

    /** GIF mantenuta come animazione decodificata così il viewer disegna i frame successivi. */
    data class Animated(
        val animation: ArchivePhotoAnimation,
        override val previewBitmap: Bitmap,
        override val width: Int,
        override val height: Int,
        val durationMillis: Int,
    ) : ArchivePhotoAsset
}
