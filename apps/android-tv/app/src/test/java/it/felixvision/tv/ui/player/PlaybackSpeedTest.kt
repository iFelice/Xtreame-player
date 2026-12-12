package it.felixvision.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {

    @Test
    fun `la velocita cicla dai rallentati agli accelerati e torna a mezzo`() {
        assertEquals(1.25f, PlaybackSpeed.next(1f), 0.001f)
        assertEquals(1.5f, PlaybackSpeed.next(1.25f), 0.001f)
        assertEquals(2f, PlaybackSpeed.next(1.5f), 0.001f)
        assertEquals(0.5f, PlaybackSpeed.next(2f), 0.001f)
        assertEquals(0.75f, PlaybackSpeed.next(0.5f), 0.001f)
        assertEquals(1f, PlaybackSpeed.next(0.75f), 0.001f)
    }

    @Test
    fun `le etichette mostrano la velocita in forma leggibile`() {
        assertEquals("1×", PlaybackSpeed.label(1f))
        assertEquals("1,25×", PlaybackSpeed.label(1.25f))
        assertEquals("0,5×", PlaybackSpeed.label(0.5f))
        assertEquals("0,75×", PlaybackSpeed.label(0.75f))
    }
}
