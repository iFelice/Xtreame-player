package it.felixvision.tv.data.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Revisione mostrata prima della conferma: i numeri devono dire la verità su
 * cosa cambierà, e la conferma deve restare legata al contenuto esaminato.
 *
 * Tutto puro: nessun file, nessuna rete, nessun server.
 */
class M3uNoveltyReviewTest {

    private companion object {
        const val SOURCE = "m3u_ab12cd"
    }

    private fun entry(
        id: String,
        firstSeen: Long = 1_000L,
        lastSeen: Long = 1_000L,
        baseline: Boolean = false,
    ) = M3uNoveltyEntry(
        id = id,
        firstSeenAtMillis = firstSeen,
        lastSeenAtMillis = lastSeen,
        baseline = baseline,
    )

    private fun state(
        entries: List<M3uNoveltyEntry>,
        updatedAt: Long = 1_000L,
        pending: PendingRead? = null,
        awaitingFirstRead: Boolean = false,
    ) = M3uNoveltyState(
        sourceId = SOURCE,
        historyUpdatedAtMillis = updatedAt,
        entries = entries,
        awaitingFirstRead = awaitingFirstRead,
        pending = pending,
    )

    private fun ids(vararg values: String): List<String> = values.map { "$SOURCE:$it" }

    @Test
    fun `una lista mai letta senza problemi non chiede niente`() {
        val review = M3uNoveltyReviews.review(null, ids("a", "b"), nowMillis = 5_000L)

        assertNull(review)
    }

    @Test
    fun `un file corrotto si dice e non produce novita`() {
        val review = M3uNoveltyReviews.review(
            state = null,
            entryIds = ids("a", "b"),
            nowMillis = 5_000L,
            corrupted = true,
        )

        assertEquals(M3uNoveltyNotice.UNREADABLE, review!!.notice)
        assertEquals(0, review.entering)
        assertEquals(2, review.total)
        assertFalse(review.awaitingConfirmation)
    }

    @Test
    fun `la prima lettura corta dice quante voci diventano la base e che nessuna e novita`() {
        val pending = PendingRead(
            readAtMillis = 5_000L,
            total = 2,
            known = 0,
            unseen = 2,
            fingerprint = M3uNoveltyRules.fingerprint(ids("a", "b")),
        )
        val review = M3uNoveltyReviews.review(
            state(entries = emptyList(), pending = pending, awaitingFirstRead = true),
            entryIds = ids("a", "b"),
            nowMillis = 5_000L,
        )!!

        assertEquals(M3uNoveltyNotice.FIRST_READ_CONFIRMATION, review.notice)
        assertEquals(2, review.total)
        assertEquals("la baseline non crea novità", 0, review.entering)
        assertEquals(pending.fingerprint, review.fingerprint)
        assertTrue(review.awaitingConfirmation)
    }

    @Test
    fun `la riduzione sospetta distingue le voci nuove da quelle sparite`() {
        val known = listOf(entry("$SOURCE:a"), entry("$SOURCE:b"), entry("$SOURCE:c"))
        val pending = PendingRead(
            readAtMillis = 9_000L,
            total = 1,
            known = 1,
            unseen = 0,
            fingerprint = M3uNoveltyRules.fingerprint(ids("a")),
        )
        val review = M3uNoveltyReviews.review(
            state(known, pending = pending),
            entryIds = ids("a"),
            nowMillis = 9_000L,
        )!!

        assertEquals(M3uNoveltyNotice.REDUCTION_CONFIRMATION, review.notice)
        assertEquals(3, review.known)
        assertEquals("b e c spariscono ma restano nello storico", 2, review.missing)
        assertEquals(0, review.entering)
    }

    @Test
    fun `confermare una riduzione non addolcisce le voci nuove`() {
        // La proposta riguarda 2 voci: una nota, una mai vista.
        val known = listOf(entry("$SOURCE:a"), entry("$SOURCE:b"))
        val pending = PendingRead(
            readAtMillis = 9_000L,
            total = 1,
            known = 0,
            unseen = 1,
            fingerprint = M3uNoveltyRules.fingerprint(ids("c")),
        )

        val review = M3uNoveltyReviews.review(
            state(known, pending = pending),
            entryIds = ids("c"),
            nowMillis = 9_000L,
        )!!

        assertEquals("la voce mai vista entra in Novità", 1, review.entering)
        assertEquals(2, review.missing)
    }

    @Test
    fun `l'orologio indietro conta le date future e si risolve senza conferma`() {
        // Le date nel futuro sono quelle del primo avvistamento: l'ultimo
        // avvistamento lo riscrive comunque ogni lettura.
        val known = listOf(
            entry("$SOURCE:a", firstSeen = 900_000L),
            entry("$SOURCE:b", firstSeen = 950_000L),
            entry("$SOURCE:c", firstSeen = 100_000L),
        )

        val review = M3uNoveltyReviews.review(
            state(known, updatedAt = 950_000L),
            entryIds = ids("a", "b", "c"),
            nowMillis = 120_000L,
        )!!

        assertEquals(M3uNoveltyNotice.CLOCK_BEHIND, review.notice)
        assertEquals(2, review.futureDates)
        assertTrue(review.recoverableWithoutConfirmation)
        assertFalse("non si conferma niente: si riallinea", review.awaitingConfirmation)
    }

    @Test
    fun `lo storico pieno si dice una volta sola e non chiede conferme`() {
        val full = (0 until M3uNoveltyRules.MAX_TRACKED_ENTRIES).map { entry("$SOURCE:v$it") }

        val review = M3uNoveltyReviews.review(
            state(full),
            entryIds = ids("v0", "nuova"),
            nowMillis = 5_000L,
        )!!

        assertEquals(M3uNoveltyNotice.FULL, review.notice)
        assertTrue(review.full)
        assertFalse(review.awaitingConfirmation)
    }

    @Test
    fun `una conferma sull'impronta sbagliata non applica niente`() {
        val pending = PendingRead(
            readAtMillis = 5_000L,
            total = 2,
            known = 0,
            unseen = 2,
            fingerprint = M3uNoveltyRules.fingerprint(ids("a", "b")),
        )
        val stored = state(entries = emptyList(), pending = pending, awaitingFirstRead = true)

        val stale = M3uNoveltyRules.applyConfirmation(
            state = stored,
            entryIds = ids("a", "b"),
            confirmedFingerprint = "impronta-di-un'altra-lista",
            nowMillis = 6_000L,
        )

        assertTrue("atteso Stale, trovato $stale", stale is ConfirmDecision.Stale)
    }

    @Test
    fun `la conferma scade se la lista e cambiata dopo la verifica`() {
        val pending = PendingRead(
            readAtMillis = 5_000L,
            total = 3,
            known = 0,
            unseen = 3,
            fingerprint = M3uNoveltyRules.fingerprint(ids("a", "b", "c")),
        )
        val stored = state(entries = emptyList(), pending = pending, awaitingFirstRead = true)

        // L'utente ha visto a,b,c; alla conferma la lista è a,b,c,d.
        val stale = M3uNoveltyRules.applyConfirmation(
            state = stored,
            entryIds = ids("a", "b", "c", "d"),
            confirmedFingerprint = pending.fingerprint,
            nowMillis = 6_000L,
        )

        assertTrue("atteso Stale, trovato $stale", stale is ConfirmDecision.Stale)
        assertEquals("basterebbe una verifica nuova", 3, (stale as ConfirmDecision.Stale).pending.total)
    }
}
