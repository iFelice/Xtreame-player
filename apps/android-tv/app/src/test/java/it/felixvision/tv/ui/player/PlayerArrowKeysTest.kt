package it.felixvision.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Frecce Su/Giù nel player: su film ed episodi Su apre il pannello del volume e
 * Giù la barra comandi; nel Live restano il cambio canale. Il replay di un
 * programma Live si comporta come un film.
 */
class PlayerArrowKeysTest {

    @Test
    fun `zoom video con barra chiusa seek volume e comandi, con barra aperta pan fino a OK`() {
        assertEquals(
            PlayerKeyTarget.PLAYBACK,
            PlayerArrowKeys.target(zoomed = true, controlsVisible = false, rootFocused = true),
        )
        assertEquals(
            PlayerKeyTarget.PAN,
            PlayerArrowKeys.target(zoomed = true, controlsVisible = true, rootFocused = true),
        )
        assertEquals(
            PlayerKeyTarget.CONTROLS,
            PlayerArrowKeys.target(zoomed = true, controlsVisible = true, rootFocused = false),
        )
        assertEquals(
            PlayerKeyTarget.PLAYBACK,
            PlayerArrowKeys.target(zoomed = false, controlsVisible = true, rootFocused = true),
        )
    }

    @Test
    fun `film ed episodi - Su apre il volume e Giu la barra comandi`() {
        assertEquals(
            PlayerArrowAction.VOD_OPEN_VOLUME_PANEL,
            PlayerArrowKeys.action(PlayerArrow.UP, liveSource = false, replay = false),
        )
        assertEquals(
            PlayerArrowAction.VOD_OPEN_CONTROLS,
            PlayerArrowKeys.action(PlayerArrow.DOWN, liveSource = false, replay = false),
        )
    }

    @Test
    fun `il Live resta il cambio canale`() {
        assertEquals(
            PlayerArrowAction.LIVE_PREVIOUS_CHANNEL,
            PlayerArrowKeys.action(PlayerArrow.UP, liveSource = true, replay = false),
        )
        assertEquals(
            PlayerArrowAction.LIVE_NEXT_CHANNEL,
            PlayerArrowKeys.action(PlayerArrow.DOWN, liveSource = true, replay = false),
        )
    }

    @Test
    fun `il replay di un programma Live si comporta come un film`() {
        // Nessuno zapping durante il replay: le frecce verticali sono quelle
        // del film, non il cambio canale.
        assertEquals(
            PlayerArrowAction.VOD_OPEN_VOLUME_PANEL,
            PlayerArrowKeys.action(PlayerArrow.UP, liveSource = true, replay = true),
        )
        assertEquals(
            PlayerArrowAction.VOD_OPEN_CONTROLS,
            PlayerArrowKeys.action(PlayerArrow.DOWN, liveSource = true, replay = true),
        )
    }
}
