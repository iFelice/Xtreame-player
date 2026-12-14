package it.felixvision.tv.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogShortcutSequenceTest {
    @Test
    fun `zero seguito da indietro entro due secondi si usa una volta sola`() {
        val sequence = CatalogShortcutSequence()
        assertFalse(sequence.takeBack(100))
        sequence.zeroReleased(100)
        assertTrue(sequence.takeBack(2100))
        assertFalse(sequence.takeBack(2101))
    }

    @Test
    fun `sequenza scaduta interrotta o con orologio invertito non si attiva`() {
        val sequence = CatalogShortcutSequence()
        sequence.zeroReleased(100)
        assertFalse(sequence.takeBack(2101))
        sequence.zeroReleased(3000)
        sequence.reset()
        assertFalse(sequence.takeBack(3001))
        sequence.zeroReleased(4000)
        assertFalse(sequence.takeBack(3999))
    }
}
