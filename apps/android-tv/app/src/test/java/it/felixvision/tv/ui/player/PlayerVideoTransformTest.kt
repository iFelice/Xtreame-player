package it.felixvision.tv.ui.player

import android.view.KeyEvent as AndroidKeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlayerVideoTransformTest {

    @Test
    fun `lo zoom e limitato tra uno e quattro e azzera il pan quando torna a uno`() {
        var transform = PlayerVideoTransform()
        repeat(20) {
            transform = transform.zoomBy(1.25f, 1920f, 1080f, 1280f, 720f)
        }
        assertEquals(4f, transform.zoom, 0.001f)
        assertTrue(transform.isZoomed)

        transform = transform.panBy(500f, -300f, 1920f, 1080f, 1280f, 720f)
        repeat(20) {
            transform = transform.zoomBy(0.8f, 1920f, 1080f, 1280f, 720f)
        }
        assertEquals(1f, transform.zoom, 0.001f)
        assertEquals(0f, transform.translationX, 0.001f)
        assertEquals(0f, transform.translationY, 0.001f)
        assertFalse(transform.isZoomed)
    }

    @Test
    fun `l etichetta dello zoom usa la virgola decimale italiana`() {
        assertEquals("1,25×", PlayerVideoTransform(zoom = 1.25f).zoomLabel)
    }

    @Test
    fun `la rotazione normalizza i gradi e il pan resta entro i bordi`() {
        var transform = PlayerVideoTransform().zoomBy(2f, 1920f, 1080f, 1280f, 720f)
            .panBy(5_000f, -5_000f, 1920f, 1080f, 1280f, 720f)

        assertEquals(1_280f, transform.translationX, 0.001f)
        assertEquals(-720f, transform.translationY, 0.001f)

        transform = transform.rotateBy(90, 1920f, 1080f, 1280f, 720f)
        assertEquals(90, transform.rotationDegrees)
        assertEquals(0f, transform.translationX, 0.001f)
        assertEquals(-360f, transform.translationY, 0.001f)

        transform = transform.rotateBy(-180, 1920f, 1080f, 1280f, 720f)
        assertEquals(270, transform.rotationDegrees)
    }

    @Test
    fun `la rotazione a zoom normale adatta il video al viewport senza lasciare pan`() {
        val transform = PlayerVideoTransform().rotateBy(90, 1920f, 1080f, 1280f, 720f)
        assertEquals(0.375f, transform.rotationFitScale(1920f, 1080f, 1280f, 720f), 0.001f)

        val panned = transform.panBy(1_000f, -1_000f, 1920f, 1080f, 1280f, 720f)
        assertEquals(0f, panned.translationX, 0.001f)
        assertEquals(0f, panned.translationY, 0.001f)
    }

    @Test
    fun `reset ripristina zoom rotazione e spostamento`() {
        val transformed = PlayerVideoTransform()
            .zoomBy(2f, 1920f, 1080f, 1280f, 720f)
            .rotateBy(90, 1920f, 1080f, 1280f, 720f)
            .panBy(200f, 100f, 1920f, 1080f, 1280f, 720f)

        assertTrue(transformed.isTransformed)
        assertEquals(PlayerVideoTransform(), transformed.reset())
    }

    @Test
    fun `gli strumenti sono disattivati nella diretta e attivi nel replay`() {
        val live = PlaybackSource.Live(
            channels = emptyList(),
            startIndex = 0,
            categoryId = null,
            categoryName = null,
        )
        assertFalse(playerVideoToolsAvailable(live, isReplay = false))
        assertTrue(playerVideoToolsAvailable(live, isReplay = true))
        assertTrue(playerVideoToolsAvailable(PlaybackSource.Archive("arc", "Archivio", "/", emptyList()), isReplay = false))
    }

    @Test
    fun `i tasti colorati e di tastiera attivano zoom e rotazione`() {
        assertEquals(PlayerVideoAction.ZOOM_IN, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_PROG_RED))
        assertEquals(PlayerVideoAction.ZOOM_OUT, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_PROG_GREEN))
        assertEquals(PlayerVideoAction.ROTATE_CLOCKWISE, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_PROG_BLUE))
        assertEquals(PlayerVideoAction.ROTATE_COUNTERCLOCKWISE, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_PROG_YELLOW))
        assertEquals(PlayerVideoAction.ZOOM_IN, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_PLUS))
        assertEquals(PlayerVideoAction.ROTATE_CLOCKWISE, playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_R))
        assertNull(playerVideoActionForKeyCode(AndroidKeyEvent.KEYCODE_MENU))
    }
}
