package it.felixvision.tv.data.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Date delle liste M3U: `tvg-published` e `tvg-added` sono un'estensione
 * concordata (non uno standard), in secondi epoch.
 *
 * I casi coprono quello che le liste vere fanno con questi attributi: li
 * mettono, non li mettono, li mettono in millisecondi, li sbagliano. In nessun
 * caso il parser deve inventare o correggere una data.
 */
class M3uDatesTest {

    /** Momento di riferimento dei test: 2026-12-07 12:00 UTC circa. */
    private val now = 1_796_000_400L

    private fun entry(published: Long? = null, added: Long? = null) =
        M3uEntry(title = "Film", url = "https://server.esempio/film.mp4", publishedAt = published, addedAt = added)

    @Test
    fun `secondi epoch restano secondi`() {
        assertEquals(1_764_547_200L, M3uDates.parseEpochSeconds("1764547200"))
    }

    @Test
    fun `i millisecondi sono riportati a secondi`() {
        assertEquals(1_764_547_200L, M3uDates.parseEpochSeconds("1764547200000"))
    }

    @Test
    fun `gli spazi ai bordi non contano`() {
        assertEquals(1_764_547_200L, M3uDates.parseEpochSeconds("  1764547200 "))
    }

    @Test
    fun `mancante vuoto e non numerico sono assenza di data`() {
        assertNull(M3uDates.parseEpochSeconds(null))
        assertNull(M3uDates.parseEpochSeconds(""))
        assertNull(M3uDates.parseEpochSeconds("   "))
        assertNull(M3uDates.parseEpochSeconds("non una data"))
    }

    @Test
    fun `zero e negativo sono assenza di data`() {
        assertNull(M3uDates.parseEpochSeconds("0"))
        assertNull(M3uDates.parseEpochSeconds("-1764547200"))
    }

    @Test
    fun `il segno piu non e un valore accettato`() {
        assertNull(M3uDates.parseEpochSeconds("+1764547200"))
    }

    @Test
    fun `un anno lontano non rende invalida la data`() {
        // 1999 e 2030: non sono refusi, sono date. Il parser non scarta niente
        // solo per l'anno; a decidere se usarle è chi ordina.
        val millenovecentonovantanove = 946_684_800L
        val duemilatrenta = 1_893_456_000L
        assertEquals(millenovecentonovantanove, M3uDates.parseEpochSeconds("946684800"))
        assertEquals(duemilatrenta, M3uDates.parseEpochSeconds("1893456000"))
    }

    @Test
    fun `una data oltre il margine di futuro e ignorata`() {
        val oneYearAhead = now + 365L * 24L * 60L * 60L
        assertNull(M3uDates.publishedSeconds(entry(published = oneYearAhead), now))
        assertNull(M3uDates.declaredAddedSeconds(entry(added = oneYearAhead), now))
    }

    @Test
    fun `una data futura entro il margine si usa`() {
        val nextWeek = now + 7L * 24L * 60L * 60L
        assertEquals(nextWeek, M3uDates.publishedSeconds(entry(published = nextWeek), now))
    }

    @Test
    fun `l ordinamento di categoria preferisce la pubblicazione`() {
        val value = M3uDates.categoryDateSeconds(
            entry = entry(published = 1_764_547_200L, added = 1_764_000_000L),
            firstSightingSeconds = 1_700_000_000L,
            nowSeconds = now,
        )
        assertEquals(1_764_547_200L, value)
    }

    @Test
    fun `l ordinamento di categoria usa l inserimento dichiarato in mancanza della pubblicazione`() {
        val value = M3uDates.categoryDateSeconds(
            entry = entry(added = 1_764_000_000L),
            firstSightingSeconds = 1_700_000_000L,
            nowSeconds = now,
        )
        assertEquals(1_764_000_000L, value)
    }

    @Test
    fun `l ordinamento di categoria non usa la data di pubblicazione quando e nel futuro`() {
        val tooFar = now + 365L * 24L * 60L * 60L
        val value = M3uDates.categoryDateSeconds(
            entry = entry(published = tooFar, added = 1_764_000_000L),
            firstSightingSeconds = null,
            nowSeconds = now,
        )
        assertEquals(1_764_000_000L, value)
    }

    @Test
    fun `una voce della baseline senza date resta senza data`() {
        // Il chiamante passa `null` come primo avvistamento per le voci già
        // presenti alla prima lettura: nessuna data inventata.
        assertNull(
            M3uDates.categoryDateSeconds(
                entry = entry(),
                firstSightingSeconds = null,
                nowSeconds = now,
            ),
        )
    }

    @Test
    fun `una voce comparsa dopo la prima lettura usa il primo avvistamento`() {
        assertEquals(
            1_796_000_000L,
            M3uDates.categoryDateSeconds(
                entry = entry(),
                firstSightingSeconds = 1_796_000_000L,
                nowSeconds = now,
            ),
        )
    }

    @Test
    fun `la novita si ordina per primo inserimento, non per pubblicazione`() {
        // Pubblicato ieri sul sito, ma in lista da mesi: non è una novità.
        val value = M3uDates.firstInsertionSeconds(
            entry = entry(published = now - 24L * 60L * 60L, added = 1_700_000_000L),
            firstSightingSeconds = null,
            nowSeconds = now,
        )
        assertEquals(1_700_000_000L, value)
    }

    @Test
    fun `senza inserimento dichiarato la novita usa il primo avvistamento`() {
        assertEquals(
            1_796_000_000L,
            M3uDates.firstInsertionSeconds(
                entry = entry(published = 1_600_000_000L),
                firstSightingSeconds = 1_796_000_000L,
                nowSeconds = now,
            ),
        )
    }
}
