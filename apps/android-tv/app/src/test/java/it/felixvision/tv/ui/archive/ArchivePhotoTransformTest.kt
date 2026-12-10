package it.felixvision.tv.ui.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ArchivePhotoTransformTest {

    @Test
    fun `zoom resta nei limiti e torna alla dimensione originale`() {
        val zoomed = ArchivePhotoTransform().zoomBy(2f)
        assertEquals(2f, zoomed.zoom, 0.001f)

        val maximum = zoomed.zoomBy(100f)
        assertEquals(ArchivePhotoTransform.MAX_ZOOM, maximum.zoom, 0.001f)

        val reset = maximum.zoomBy(0.01f)
        assertEquals(ArchivePhotoTransform.MIN_ZOOM, reset.zoom, 0.001f)
        assertEquals(0f, reset.translationX, 0.001f)
        assertEquals(0f, reset.translationY, 0.001f)
    }

    @Test
    fun `rotazione si normalizza e lo spostamento resta entro i bordi`() {
        val rotated = ArchivePhotoTransform()
            .rotateBy(-90f)
            .zoomBy(2f)
            .panBy(Offset(500f, -500f), Offset(80f, 60f))

        assertEquals(270f, rotated.rotationDegrees, 0.001f)
        assertEquals(80f, rotated.translationX, 0.001f)
        assertEquals(-60f, rotated.translationY, 0.001f)
        assertTrue(rotated.isTransformed)

        val normalized = rotated.rotateBy(90f)
        assertEquals(0f, normalized.rotationDegrees, 0.001f)
    }

    @Test
    fun `limiti di panoramica rispettano il fit e la rotazione`() {
        val zoomed = ArchivePhotoTransform().zoomBy(2f)
        val limits = zoomed.panLimits(
            viewportWidth = 1920f,
            viewportHeight = 1080f,
            imageWidth = 4000,
            imageHeight = 2000,
        )
        assertEquals(960f, limits.x, 0.01f)
        assertEquals(420f, limits.y, 0.01f)

        val rotated = zoomed.rotateBy(90f).panLimits(
            viewportWidth = 1920f,
            viewportHeight = 1080f,
            imageWidth = 4000,
            imageHeight = 2000,
        )
        assertEquals(0f, rotated.x, 0.01f)
        assertEquals(1380f, rotated.y, 0.01f)
    }

    @Test
    fun `ripristino azzera zoom rotazione e spostamento`() {
        val reset = ArchivePhotoTransform()
            .zoomBy(2f)
            .rotateBy(90f)
            .panBy(Offset(20f, 30f), Offset(100f, 100f))
            .reset()

        assertEquals(ArchivePhotoTransform(), reset)
        assertFalse(reset.isTransformed)
    }
}
