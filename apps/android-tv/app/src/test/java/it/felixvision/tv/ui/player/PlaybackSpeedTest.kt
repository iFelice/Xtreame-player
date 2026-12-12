package it.felixvision.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {
    @Test
    fun `sei scelte in ordine e formato italiano senza decimali inutili`() {
        assertEquals(
            listOf("0,3×", "0,5×", "0,7×", "1×", "1,5×", "2×"),
            PlaybackSpeed.presets.map(PlaybackSpeed::label),
        )
        assertEquals("1×", PlaybackSpeed.label(PlaybackSpeed.NORMAL))
        assertEquals("2,9×", PlaybackSpeed.label(29))
    }

    @Test
    fun `passi esatti di un decimo da zero virgola uno a tre senza ritorno circolare`() {
        var step = PlaybackSpeed.NORMAL
        repeat(40) { step = PlaybackSpeed.clamp(step - 1) }
        assertEquals(1, step)
        for (i in 1..30) {
            assertEquals(i / 10f, PlaybackSpeed.rate(step), 0.00001f)
            step = PlaybackSpeed.clamp(step + 1)
        }
        assertEquals(30, step)
        assertEquals("3×", PlaybackSpeed.label(step))
        assertEquals(1_500L, PlaybackSpeed.PREVIEW_DELAY_MILLIS)
    }
}
