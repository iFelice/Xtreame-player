package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.Movie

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

    /** GIF mantenuta come [Movie] così il viewer può disegnare i frame successivi. */
    @Suppress("DEPRECATION")
    data class Animated(
        val movie: Movie,
        override val previewBitmap: Bitmap,
        override val width: Int,
        override val height: Int,
        val durationMillis: Int,
    ) : ArchivePhotoAsset
}
