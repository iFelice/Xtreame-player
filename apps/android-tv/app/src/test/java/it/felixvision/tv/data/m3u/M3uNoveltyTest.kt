package it.felixvision.tv.data.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regole dello storico di Novità: identità delle voci, prima lettura, riduzioni
 * sospette, storico pieno e orologio indietro.
 *
 * Il punto centrale dei casi: l'idoneità a Novità viene dal **confronto fra
 * insiemi** di identificativi, non da un confronto fra timestamp. Due letture
 * possono cadere nello stesso secondo, e una voce già nota non deve tornare
 * nuova nemmeno con l'orologio spostato.
 */
class M3uNoveltyTest {

    private val sourceId = "m3u_ab12cd"

    private fun ids(vararg values: String) = values.toList()

    /** Storico con [count] voci note `v0…vN`, tutte viste a [seenAt]. */
    private fun state(count: Int, seenAt: Long = 1_000L) = M3uNoveltyState(
        sourceId = sourceId,
        historyUpdatedAtMillis = seenAt,
        entries = (0 until count).map { index ->
            M3uNoveltyEntry(id = "v$index", firstSeenAtMillis = seenAt, lastSeenAtMillis = seenAt)
        },
        lastReadAtMillis = seenAt,
    )

    private fun apply(decision: ReadDecision): ReadDecision.Apply {
        assertTrue("atteso Apply, trovato $decision", decision is ReadDecision.Apply)
        return decision as ReadDecision.Apply
    }

    @Test
    fun `la prima lettura crea la baseline e non produce novita`() {
        val decision = M3uNoveltyRules.decideRead(null, sourceId, ids("a", "b", "c", "d"), 2_000L)

        assertTrue(decision is ReadDecision.Seed)
        val seed = decision as ReadDecision.Seed
        assertEquals(4, seed.entries.size)
        // Nessuna voce della baseline ha una data di primo avvistamento che la
        // possa far sembrare nuova: il campo è valorizzato ma non c'è un
        // "prima" rispetto a cui essere nuova.
        assertTrue(seed.entries.all { it.firstSeenAtMillis == 2_000L })
    }

    @Test
    fun `una prima lettura corta chiede conferma invece di creare la baseline`() {
        val decision = M3uNoveltyRules.decideRead(null, sourceId, ids("a", "b"), 2_000L)

        assertTrue("atteso ConfirmFirstRead, trovato $decision", decision is ReadDecision.ConfirmFirstRead)
        val pending = (decision as ReadDecision.ConfirmFirstRead).pending
        assertEquals(2, pending.total)
        assertEquals(2, pending.unseen)
    }

    @Test
    fun `una prima lettura vuota chiede conferma`() {
        val decision = M3uNoveltyRules.decideRead(null, sourceId, emptyList(), 2_000L)

        assertTrue(decision is ReadDecision.ConfirmFirstRead)
        assertEquals(0, (decision as ReadDecision.ConfirmFirstRead).pending.total)
    }

    @Test
    fun `una voce nuova compare come novita con la data dell avvistamento`() {
        val decision = apply(M3uNoveltyRules.decideRead(state(3), sourceId, ids("v0", "v1", "v2", "v3"), 5_000L))

        assertEquals(listOf("v3"), decision.noveltyIds)
        val added = decision.state.entries.single { it.id == "v3" }
        assertEquals(5_000L, added.firstSeenAtMillis)
    }

    @Test
    fun `due letture nello stesso secondo restano distinte per identita`() {
        // La seconda lettura ha lo stesso timestamp della prima: se l'idoneità
        // fosse "data maggiore di", non troverebbe nulla di nuovo.
        val first = apply(M3uNoveltyRules.decideRead(state(3, seenAt = 5_000L), sourceId, ids("v0", "v1", "v2"), 5_000L))
        assertTrue(first.noveltyIds.isEmpty())

        val second = apply(M3uNoveltyRules.decideRead(state(3, seenAt = 5_000L), sourceId, ids("v0", "v1", "v2", "v9"), 5_000L))
        assertEquals(listOf("v9"), second.noveltyIds)
    }

    @Test
    fun `una voce sparita e tornata non torna nuova`() {
        // La voce v2 esce (due presenti su tre non sono una riduzione sospetta)
        // e rientra molto più tardi: lo storico la conosce ancora, e non esiste
        // nessuna finestra di tempo dopo la quale una voce nota ridiventa nuova.
        val afterRemoval = apply(
            M3uNoveltyRules.decideRead(state(3), sourceId, ids("v0", "v1"), 6_000L),
        )
        assertTrue(afterRemoval.state.missing.contains("v2"))

        val returned = apply(
            M3uNoveltyRules.decideRead(
                afterRemoval.state,
                sourceId,
                ids("v0", "v1", "v2"),
                9_000_000_000L,
            ),
        )
        assertTrue(returned.noveltyIds.isEmpty())
        assertTrue(returned.state.missing.none { it == "v2" })
        assertEquals(1_000L, returned.state.entries.single { it.id == "v2" }.firstSeenAtMillis)
    }

    @Test
    fun `una riduzione sotto la meta chiede conferma e non scrive`() {
        val decision = M3uNoveltyRules.decideRead(state(10), sourceId, ids("v0", "v1", "v2", "v3"), 5_000L)

        assertTrue("atteso ConfirmReduction, trovato $decision", decision is ReadDecision.ConfirmReduction)
        val confirm = decision as ReadDecision.ConfirmReduction
        assertEquals(4, confirm.currentCount)
        assertEquals(10, confirm.previousCount)
    }

    @Test
    fun `esattamente meta delle voci non e sospetta`() {
        val decision = M3uNoveltyRules.decideRead(state(10), sourceId, ids("v0", "v1", "v2", "v3", "v4"), 5_000L)

        assertTrue("atteso Apply, trovato $decision", decision is ReadDecision.Apply)
    }

    @Test
    fun `la conferma di una riduzione registra le voci mai viste come nuove`() {
        val proposed = M3uNoveltyRules.decideRead(state(10), sourceId, ids("v0", "v1", "v99"), 5_000L)
        val pending = (proposed as ReadDecision.ConfirmReduction).pending
        val base = state(10).copy(pending = pending)

        val decision = M3uNoveltyRules.applyConfirmation(base, ids("v0", "v1", "v99"), pending.fingerprint, 7_000L)

        assertTrue("atteso Applied, trovato $decision", decision is ConfirmDecision.Applied)
        val applied = decision as ConfirmDecision.Applied
        // La conferma dice "la riduzione è voluta", non "tutto è vecchio".
        assertEquals(listOf("v99"), applied.noveltyIds)
        assertEquals(7_000L, applied.state.entries.single { it.id == "v99" }.firstSeenAtMillis)
        // Le voci note conservano la loro data.
        assertEquals(1_000L, applied.state.entries.single { it.id == "v0" }.firstSeenAtMillis)
    }

    @Test
    fun `una conferma con contenuto cambiato non si applica`() {
        val proposed = M3uNoveltyRules.decideRead(state(10), sourceId, ids("v0", "v1", "v99"), 5_000L)
        val pending = (proposed as ReadDecision.ConfirmReduction).pending
        val base = state(10).copy(pending = pending)

        // Nel frattempo la lista è cambiata: la conferma esaminata non vale più.
        val decision = M3uNoveltyRules.applyConfirmation(base, ids("v0", "v1", "v98"), pending.fingerprint, 7_000L)

        assertTrue("atteso Stale, trovato $decision", decision is ConfirmDecision.Stale)
    }

    @Test
    fun `una conferma con impronta diversa da quella proposta non si applica`() {
        val proposed = M3uNoveltyRules.decideRead(state(10), sourceId, ids("v0", "v1", "v99"), 5_000L)
        val pending = (proposed as ReadDecision.ConfirmReduction).pending
        val base = state(10).copy(pending = pending)
        val other = M3uNoveltyRules.fingerprint(ids("altro"))

        val decision = M3uNoveltyRules.applyConfirmation(base, ids("v0", "v1", "v99"), other, 7_000L)

        assertTrue(decision is ConfirmDecision.Stale)
    }

    @Test
    fun `una lettura con conferma in sospeso resta in attesa`() {
        val pending = PendingRead(5_000L, 3, 2, 1, M3uNoveltyRules.fingerprint(ids("v0", "v1", "v99")))
        val decision = M3uNoveltyRules.decideRead(
            state(10).copy(pending = pending),
            sourceId,
            ids("v0", "v1", "v99"),
            6_000L,
        )

        assertTrue("atteso ConfirmReduction, trovato $decision", decision is ReadDecision.ConfirmReduction)
    }

    @Test
    fun `l impronta non dipende dall ordine delle voci`() {
        assertEquals(
            M3uNoveltyRules.fingerprint(ids("b", "a", "c")),
            M3uNoveltyRules.fingerprint(ids("c", "a", "b")),
        )
    }

    @Test
    fun `l orologio indietro non aggiorna lo storico`() {
        val decision = M3uNoveltyRules.decideRead(state(3, seenAt = 10_000_000L), sourceId, ids("v0", "v1", "v2"), 1_000L)

        assertTrue("atteso ClockBehind, trovato $decision", decision is ReadDecision.ClockBehind)
    }

    @Test
    fun `pochi secondi di scarto non sono un orologio indietro`() {
        val decision = M3uNoveltyRules.decideRead(
            state(3, seenAt = 10_000_000L),
            sourceId,
            ids("v0", "v1", "v2"),
            10_000_000L - M3uNoveltyRules.CLOCK_TOLERANCE_MILLIS / 2,
        )

        assertTrue("atteso Apply, trovato $decision", decision is ReadDecision.Apply)
    }

    @Test
    fun `lo storico pieno non viene scritto ne potato`() {
        val full = state(M3uNoveltyRules.MAX_TRACKED_ENTRIES)
        val decision = M3uNoveltyRules.decideRead(full, sourceId, ids("v0", "nuova"), 5_000L)

        assertTrue("atteso Rejected, trovato $decision", decision is ReadDecision.Rejected)
    }

    @Test
    fun `il riallineamento non cancella lo storico e registra le voci mai viste`() {
        val base = state(2, seenAt = 10_000L)
        val decision = apply(M3uNoveltyRules.alignClock(base, ids("v0", "v1", "nuova"), 20_000L))

        assertEquals(listOf("nuova"), decision.noveltyIds)
        assertEquals(3, decision.state.entries.size)
        // Le date precedenti non cambiano: il riallineamento non riscrive la storia.
        assertEquals(10_000L, decision.state.entries.single { it.id =="v0" }.firstSeenAtMillis)
        assertEquals(20_000L, decision.state.historyUpdatedAtMillis)
    }

    @Test
    fun `il riallineamento segnala le date salvate nel futuro`() {
        // `lastSeenAt` è la data che la TV ha scritto con l'orologio avanti: con
        // l'ora corretta sta un giorno nel futuro, ben oltre la tolleranza.
        val oraCorretta = 1_796_000_000_000L
        val scrittaMale = oraCorretta + 24L * 60L * 60L * 1000L
        val base = state(2).copy(
            historyUpdatedAtMillis = scrittaMale,
            entries = listOf(
                M3uNoveltyEntry("v0", scrittaMale, scrittaMale),
                M3uNoveltyEntry("v1", scrittaMale, scrittaMale),
            ),
        )

        val future = M3uNoveltyRules.futureDates(base, nowMillis = oraCorretta)

        assertEquals(2, future.size)
        assertTrue(future.all { it.second == scrittaMale })
    }

    @Test
    fun `senza date nel futuro non c e niente da segnalare`() {
        assertTrue(M3uNoveltyRules.futureDates(state(2, seenAt = 10_000L), nowMillis = 20_000L).isEmpty())
    }

    @Test
    fun `la novita di una lettura applicata e leggibile anche dal risultato generico`() {
        val decision = M3uNoveltyRules.decideRead(state(3), sourceId, ids("v0", "v1", "v2", "v3"), 5_000L)

        assertEquals(listOf("v3"), M3uNoveltyRules.noveltyIds(decision))
        assertNull(M3uNoveltyRules.noveltyIds(ReadDecision.Rejected("pieno")).firstOrNull())
    }

    @Test
    fun `la conferma di una prima lettura vuota non registra voci`() {
        val proposed = M3uNoveltyRules.decideRead(null, sourceId, emptyList(), 5_000L)
        val pending = (proposed as ReadDecision.ConfirmFirstRead).pending
        val base = M3uNoveltyState(
            sourceId = sourceId,
            historyUpdatedAtMillis = 5_000L,
            awaitingFirstRead = true,
            pending = pending,
        )

        val decision = M3uNoveltyRules.applyConfirmation(base, emptyList(), pending.fingerprint, 7_000L)

        assertTrue("atteso Applied, trovato $decision", decision is ConfirmDecision.Applied)
        assertTrue((decision as ConfirmDecision.Applied).noveltyIds.isEmpty())
        assertEquals(0, decision.state.entries.size)
        assertTrue(!decision.state.awaitingFirstRead)
    }

    @Test
    fun `dopo una lettura accettata non resta una conferma in sospeso`() {
        val pending = PendingRead(5_000L, 3, 1, 2, M3uNoveltyRules.fingerprint(ids("v0", "v1", "v99")))
        // La voce v99 viene aggiunta dal conferma; la lettura dopo deve tornare
        // normale, non restare per sempre "in attesa".
        val base = state(10).copy(pending = pending)
        val applied = M3uNoveltyRules.applyConfirmation(base, ids("v0", "v1", "v99"), pending.fingerprint, 7_000L)
        val state = (applied as ConfirmDecision.Applied).state

        assertNull(state.pending)
        // Una lettura non sospetta (nessuna riduzione, nessuna voce nuova) deve
        // tornare normale: la conferma è stata consumata, non resta aperta.
        val next = M3uNoveltyRules.decideRead(
            state,
            sourceId,
            (0 until 11).map { "v$it" },
            9_000L,
        )
        assertTrue("atteso Apply, trovato $next", next is ReadDecision.Apply)
    }

    @Test
    fun `la conferma di una riduzione con storico pieno non e Stale`() {
        // La conferma è buona ma non c'è posto: ripeterla all'infinito sarebbe
        // sbagliato, quindi il caso ha una risposta sua.
        val full = state(M3uNoveltyRules.MAX_TRACKED_ENTRIES)
        // "mai-vista" non è nell'insieme pieno: è l'unica che chiede posto.
        val pending = PendingRead(5_000L, 2, 1, 1, M3uNoveltyRules.fingerprint(ids("v0", "mai-vista")))
        val base = full.copy(pending = pending)

        val decision = M3uNoveltyRules.applyConfirmation(
            base,
            ids("v0", "mai-vista"),
            pending.fingerprint,
            7_000L,
        )

        assertTrue("atteso Full, trovato $decision", decision is ConfirmDecision.Full)
    }

    @Test
    fun `le voci tolte restano note come sparite`() {
        val decision = apply(M3uNoveltyRules.decideRead(state(3), sourceId, ids("v0", "v1"), 6_000L))

        assertEquals(listOf("v2"), decision.state.missing)
        assertTrue(decision.state.entries.any { it.id == "v2" })
    }

    @Test
    fun `il rientro toglie la voce dai spariti`() {
        val removed = apply(M3uNoveltyRules.decideRead(state(3), sourceId, ids("v0", "v1"), 6_000L))

        val returned = apply(
            M3uNoveltyRules.decideRead(removed.state, sourceId, ids("v0", "v1", "v2"), 7_000L),
        )

        assertTrue(returned.state.missing.isEmpty())
    }

    @Test
    fun `il riallineamento con storico pieno non scrive`() {
        val decision = M3uNoveltyRules.alignClock(
            state(M3uNoveltyRules.MAX_TRACKED_ENTRIES),
            ids("v0", "nuova"),
            20_000L,
        )

        assertTrue("atteso Rejected, trovato $decision", decision is ReadDecision.Rejected)
    }

    @Test
    fun `la conferma di una prima lettura corta non produce novita`() {
        // Bug trovato dalla suite Android: senza questo caso una lista appena
        // aggiunta con 2 voci avrebbe fatto un'ondata di "nuovo" alla conferma.
        val pending = PendingRead(5_000L, 2, 0, 2, M3uNoveltyRules.fingerprint(ids("a", "b")))
        val base = M3uNoveltyState(
            sourceId = sourceId,
            historyUpdatedAtMillis = 5_000L,
            awaitingFirstRead = true,
            pending = pending,
        )

        val decision = M3uNoveltyRules.applyConfirmation(base, ids("a", "b"), pending.fingerprint, 7_000L)

        assertTrue("atteso Applied, trovato $decision", decision is ConfirmDecision.Applied)
        val applied = decision as ConfirmDecision.Applied
        assertTrue(applied.noveltyIds.isEmpty())
        assertEquals(2, applied.state.entries.size)
        assertEquals(7_000L, applied.state.entries.first().firstSeenAtMillis)
    }

    @Test
    fun `la conferma di una riduzione su storico con voci resta una novita`() {
        // Al contrario della prima lettura: qui la conferma non aggiunge una
        // baseline, quindi le voci mai viste restano novità.
        val pending = PendingRead(5_000L, 3, 2, 1, M3uNoveltyRules.fingerprint(ids("v0", "v1", "nuova")))
        val base = state(10).copy(pending = pending)

        val decision = M3uNoveltyRules.applyConfirmation(base, ids("v0", "v1", "nuova"), pending.fingerprint, 7_000L)

        assertEquals(listOf("nuova"), (decision as ConfirmDecision.Applied).noveltyIds)
    }
}
