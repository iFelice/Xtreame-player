package it.felixvision.tv.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeedPreviewTest {
    @Test
    fun `anteprima solo a 1500 ms dall ultima modifica e nessun callback in ritardo dopo OK`() = runTest {
        val values = mutableListOf<Int>()
        val preview = SpeedPreview(10, this) { values.add(it) }
        preview.schedule(11)
        advanceTimeBy(400L)
        preview.schedule(12)
        advanceTimeBy(500L)
        preview.schedule(13)
        advanceTimeBy(1_499L)
        runCurrent()
        assertEquals(emptyList<Int>(), values)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(13), values)

        preview.schedule(12)
        advanceTimeBy(100L)
        preview.cancel()
        advanceTimeBy(2_000L)
        assertEquals(listOf(13), values)
    }

    @Test
    fun `tornare al valore gia applicato annulla la variazione ancora pendente`() = runTest {
        val values = mutableListOf<Int>()
        val preview = SpeedPreview(15, this) { values.add(it) }
        preview.schedule(16)
        advanceTimeBy(1_000L)
        preview.schedule(15)
        advanceTimeBy(2_000L)
        assertEquals(emptyList<Int>(), values)
    }
}
