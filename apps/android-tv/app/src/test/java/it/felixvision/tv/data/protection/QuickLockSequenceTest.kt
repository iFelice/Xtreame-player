package it.felixvision.tv.data.protection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickLockSequenceTest {
    @Test
    fun `solo tre pressioni distinte entro un secondo e mezzo`() {
        val sequence = QuickLockSequence()
        assertFalse(sequence.press(0, 0))
        assertFalse(sequence.press(0, 100, repeat = true))
        assertFalse(sequence.press(0, 500))
        assertTrue(sequence.press(0, 1500))
        assertFalse(sequence.press(0, 1700))
        assertFalse(sequence.press(0, 2400))
        assertFalse(sequence.press(0, 3300))
    }

    @Test
    fun `non intercetta 1000 o sequenze interrotte e riparte dopo la pausa`() {
        val sequence = QuickLockSequence()
        listOf(1, 0, 0, 0, null, 0, 0, null, 0).forEachIndexed { i, digit ->
            assertFalse(sequence.press(digit, i * 100L))
        }
        assertFalse(sequence.press(0, 3000))
        assertFalse(sequence.press(0, 3100))
        assertTrue(sequence.press(0, 3200))
    }
}
