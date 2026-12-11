package it.felixvision.tv.data.m3u

/**
 * Traduce lo storico in [M3uNoveltyReview]: la stessa scelta del
 * [M3uNoveltyStore.notice], ma con i numeri che servono a spiegare, **prima**
 * della conferma, cosa cambierà e cosa no.
 *
 * È pura: non legge il disco e non decide niente di nuovo, quindi le regole
 * restano in un solo posto ([M3uNoveltyRules]) e il pannello non le duplica.
 */
object M3uNoveltyReviews {

    /**
     * Revisione della lista, `null` quando lo storico è in ordine e non c'è
     * niente da chiedere.
     *
     * [corrupted] segnala che il file è stato trovato illeggibile e messo da
     * parte: è diverso da una lista mai letta, e va detto.
     */
    fun review(
        state: M3uNoveltyState?,
        entryIds: List<String>,
        nowMillis: Long,
        corrupted: Boolean = false,
        fingerprintFallback: String = "",
    ): M3uNoveltyReview? {
        val current = entryIds.distinct()
        if (state == null) {
            if (!corrupted) return null
            return M3uNoveltyReview(
                notice = M3uNoveltyNotice.UNREADABLE,
                known = 0,
                total = current.size,
                unseen = current.size,
                missing = 0,
                // Dopo la conferma la lista riparte come baseline: nessuna voce
                // diventa una novità, altrimenti un file corrotto farebbe
                // un'ondata di "novità" che non esiste.
                entering = 0,
                fingerprint = M3uNoveltyRules.fingerprint(current).ifEmpty { fingerprintFallback },
                futureDates = 0,
                full = false,
            )
        }
        val know = state.entries.mapTo(HashSet()) { it.id }
        val unseen = current.count { it !in know }
        val missing = state.entries.count { it.id !in current.toHashSet() }
        val pending = state.pending
        val notice = when {
            state.awaitingFirstRead || pending != null && state.entries.isEmpty() ->
                M3uNoveltyNotice.FIRST_READ_CONFIRMATION
            pending != null -> M3uNoveltyNotice.REDUCTION_CONFIRMATION
            state.entries.size >= M3uNoveltyRules.MAX_TRACKED_ENTRIES -> M3uNoveltyNotice.FULL
            nowMillis < state.historyUpdatedAtMillis - M3uNoveltyRules.CLOCK_TOLERANCE_MILLIS ->
                M3uNoveltyNotice.CLOCK_BEHIND
            // Sbloccato ma con date nel futuro: solo un avviso, niente da confermare.
            M3uNoveltyRules.futureDates(state, nowMillis).isNotEmpty() ->
                M3uNoveltyNotice.FUTURE_DATES
            else -> return null
        }
        return M3uNoveltyReview(
            notice = notice,
            known = state.entries.size,
            total = pending?.total ?: current.size,
            unseen = pending?.unseen ?: unseen,
            missing = missing,
            // La conferma di una prima lettura crea la baseline: zero novità.
            entering = when (notice) {
                M3uNoveltyNotice.FIRST_READ_CONFIRMATION -> 0
                // Riallineando entrano le voci mai viste; con le date future
                // restano segnalate solo le date già scritte.
                else -> pending?.unseen ?: unseen
            },
            fingerprint = pending?.fingerprint
                ?: M3uNoveltyRules.fingerprint(current).ifEmpty { fingerprintFallback },
            futureDates = M3uNoveltyRules.futureDates(state, nowMillis).size,
            full = notice == M3uNoveltyNotice.FULL ||
                state.entries.size + unseen > M3uNoveltyRules.MAX_TRACKED_ENTRIES,
        )
    }
}
