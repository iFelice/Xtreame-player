package it.felixvision.tv.ui.settings

import it.felixvision.tv.data.m3u.M3uNoveltyNotice
import it.felixvision.tv.data.m3u.M3uNoveltyReview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testi e azioni del pannello "Storico delle date": prima di confermare si deve
 * leggere cosa succederà, e ogni stato deve offrire solo le azioni che portano
 * da qualche parte.
 */
class M3uNoveltyPanelTest {

    private fun review(
        notice: M3uNoveltyNotice,
        known: Int = 0,
        total: Int = 0,
        unseen: Int = 0,
        missing: Int = 0,
        entering: Int = 0,
        futureDates: Int = 0,
        full: Boolean = false,
        fingerprint: String = "abc123",
    ) = M3uNoveltyReview(
        notice = notice,
        known = known,
        total = total,
        unseen = unseen,
        missing = missing,
        entering = entering,
        fingerprint = fingerprint,
        futureDates = futureDates,
        full = full,
    )

    @Test
    fun `nessuna riga quando lo storico e in ordine`() {
        assertNull(
            M3uNoveltyPanel.row(
                sourceId = "m3u_ab12cd",
                label = "M1",
                name = "lista",
                review = null,
            ),
        )
    }

    @Test
    fun `la prima lettura corta spiega che nessuna voce diventa novita`() {
        val row = M3uNoveltyPanel.row(
            sourceId = "m3u_ab12cd",
            label = "M1",
            name = "lista",
            review = review(
                notice = M3uNoveltyNotice.FIRST_READ_CONFIRMATION,
                total = 2,
                entering = 0,
            ),
        )!!

        assertEquals("M1 · lista", row.title)
        assertTrue(row.status.contains("2 voci"))
        assertTrue(row.preview!!.contains("nessuna diventa una novità"))
        assertEquals(M3uNoveltyPanel.CONFIRM_FIRST_READ, row.confirmLabel)
        assertEquals(M3uNoveltyPanel.RECHECK, row.secondaryLabel)
        assertTrue("la conferma porta l'impronta esaminata", row.fingerprint == "abc123")
    }

    @Test
    fun `la riduzione dice quante voci entrano e quante restano come sparite`() {
        val row = M3uNoveltyPanel.row(
            sourceId = "m3u_ab12cd",
            label = "M1",
            name = "lista",
            review = review(
                notice = M3uNoveltyNotice.REDUCTION_CONFIRMATION,
                known = 10,
                total = 4,
                unseen = 1,
                missing = 8,
                entering = 1,
            ),
        )!!

        assertTrue(row.status.contains("da 10 a 4 voci"))
        assertTrue("non deve promettere una cancellazione", row.preview!!.contains("non viene svuotato"))
        assertTrue(row.preview.contains("1 voci mai viste entrano in Novità"))
        assertTrue(row.preview.contains("8 voci già note restano nello storico"))
        assertEquals(M3uNoveltyPanel.CONFIRM_REDUCTION, row.confirmLabel)
        assertTrue(row.blocked)
    }

    @Test
    fun `l'orologio indietro avvisa delle date future e non le modifica`() {
        val row = M3uNoveltyPanel.row(
            sourceId = "m3u_ab12cd",
            label = "M1",
            name = "lista",
            review = review(
                notice = M3uNoveltyNotice.CLOCK_BEHIND,
                known = 5,
                unseen = 2,
                entering = 2,
                futureDates = 3,
            ),
        )!!

        assertNull("nessuna conferma: si riallinea", row.confirmLabel)
        assertNull("niente impronta da confermare", row.fingerprint)
        assertEquals(M3uNoveltyPanel.ALIGN_CLOCK, row.secondaryLabel)
        assertTrue(row.preview!!.contains("3 date già salvate che risultano nel futuro non vengono modificate"))
        assertTrue(row.preview.contains("2 voci mai viste entrano in Novità"))
    }

    @Test
    fun `lo storico pieno non offre azioni che potrebbero scrivere`() {
        val row = M3uNoveltyPanel.row(
            sourceId = "m3u_ab12cd",
            label = "M1",
            name = "lista",
            review = review(notice = M3uNoveltyNotice.FULL, known = 20_000, full = true),
        )!!

        assertNull(row.confirmLabel)
        assertTrue(row.preview!!.contains("non viene potato"))
        assertEquals(M3uNoveltyPanel.RECHECK, row.secondaryLabel)
        assertTrue(row.blocked)
    }

    @Test
    fun `un file corrotto si vede solo quando lo storico lo dice e si rilegge`() {
        val row = M3uNoveltyPanel.row(
            sourceId = "m3u_ab12cd",
            label = "M1",
            name = "lista",
            review = review(notice = M3uNoveltyNotice.UNREADABLE),
        )!!

        assertNull("niente conferma senza una proposta", row.confirmLabel)
        assertEquals(M3uNoveltyPanel.RECHECK, row.secondaryLabel)
        assertTrue(row.status.contains("messo da parte, non cancellato"))
    }

    @Test
    fun `la nota della sezione dice cosa il pannello non fa`() {
        assertTrue(M3uNoveltyPanel.SECTION_NOTE.contains("non cancellano lo storico"))
        assertTrue(M3uNoveltyPanel.SECTION_NOTE.contains("verifica va rifatta"))
        assertEquals("Storico delle date", M3uNoveltyPanel.SECTION_TITLE)
    }
}
