package it.felixvision.tv.data.m3u

import it.felixvision.tv.data.sources.SourceIds

/**
 * Date di una lista, per identificativo **già legato alla sorgente**: è il
 * ponte fra lo storico ([M3uNoveltyState]) e il catalogo ([it.felixvision.tv.data.catalog.VodStream]).
 *
 * Le due date restano separate perché servono a due cose diverse:
 *
 * - [categoryDateSeconds] per **ordinare dentro la categoria**: pubblicazione
 *   sul sito, altrimenti inserimento dichiarato, altrimenti primo avvistamento
 *   locale (quest'ultimo solo per le voci comparse dopo la baseline);
 * - [firstInsertionSeconds] più [isNovelty] per **Novità**: da quando la voce è
 *   nella lista secondo noi, e se è idonea. La data di pubblicazione non entra
 *   mai in questa seconda colonna: un film del 1994 inserito oggi è una novità.
 *
 * Le voci della baseline senza date restano **senza data**: nessun ripiego su
 * `fetchedAtMillis` o sull'ora della prima lettura, che sarebbero date inventate
 * e uguali per tutte.
 *
 * L'identità è quella di [M3uLibrary.stableId] (hash del `tvg-id`, altrimenti
 * dell'indirizzo): non si associa niente per titolo o per il solo percorso
 * dell'indirizzo, quindi un CDN che cambia host produce una voce nuova. È un
 * limite noto e voluto: meglio una falsa novità che due contenuti diversi uniti.
 */
class M3uDateIndex(
    /** Sorgente della lista a cui appartiene l'indice (`m3u_…`). */
    val sourceId: String,
    private val entries: List<M3uEntry>,
    private val state: M3uNoveltyState?,
    private val nowSeconds: Long,
) {

    /**
     * Primo avvistamento per identificativo locale. Lo storico salva gli
     * identificativi **già legati alla sorgente** (`m3u_…:<hash>`): qui si
     * riportano alla forma locale, altrimenti nessuna voce troverebbe la sua
     * data e tutte sembrerebbero della baseline.
     */
    /**
     * Primo avvistamento per identificativo locale, **solo** per le voci comparse
     * dopo la baseline: quelle della baseline hanno una data grezza nello storico
     * (quando è stato scritto) ma non sono "comparsa davanti all'utente", quindi
     * restano senza data e non sono idonee a Novità.
     */
    private val firstSightingByLocalId: Map<String, Long> =
        state?.entries.orEmpty()
            .filter { SourceIds.sourceOf(it.id) == sourceId && !it.baseline }
            .associate { SourceIds.localOf(it.id) to it.firstSeenAtMillis / 1000L }

    private val idsInOrder: List<String> by lazy { localIds(entries) }

    private val noveltyIds: Set<String> by lazy {
        // Idonea = comparsa dopo la baseline. Le voci della baseline non lo sono,
        // e senza storico non si può dire cosa è nuovo: non si inventa niente.
        idsInOrder.filterTo(HashSet()) { localId -> firstSightingByLocalId[localId] != null }
    }

    /** Vero quando lo storico conosce la voce **e** la voce è comparsa dopo la baseline. */
    fun isNovelty(scopedId: String): Boolean = localOf(scopedId) in noveltyIds

    /**
     * Data per l'ordinamento dentro la categoria, in secondi. `null` quando non
     * c'è nessuna data utilizzabile (incluso: voce della baseline senza date).
     */
    fun categoryDateSeconds(scopedId: String): Long? {
        val localId = localOf(scopedId)
        val entry = entryByLocalId[localId] ?: return null
        return M3uDates.categoryDateSeconds(
            entry = entry,
            firstSightingSeconds = firstSightingByLocalId[localId],
            nowSeconds = nowSeconds,
        )
    }

    /** Data di primo inserimento per Novità, in secondi; `null` se non è nota. */
    fun firstInsertionSeconds(scopedId: String): Long? {
        val localId = localOf(scopedId)
        val entry = entryByLocalId[localId] ?: return null
        return M3uDates.firstInsertionSeconds(
            entry = entry,
            firstSightingSeconds = firstSightingByLocalId[localId],
            nowSeconds = nowSeconds,
        )
    }

    /** Date per categoria e per Novità di ogni voce idonea. */
    fun noveltyFirstInsertionSeconds(): Map<String, Long> =
        noveltyIds.associate { localId -> scoped(localId) to (firstInsertionSeconds(scoped(localId)) ?: 0L) }

    private val entryByLocalId: Map<String, M3uEntry> by lazy {
        val result = HashMap<String, M3uEntry>(entries.size)
        entries.forEachIndexed { index, entry -> result[idsInOrder[index]] = entry }
        result
    }

    private fun scoped(localId: String): String = SourceIds.scoped(sourceId, localId)

    private fun localOf(scopedId: String): String =
        if (SourceIds.sourceOf(scopedId) == sourceId) SourceIds.localOf(scopedId) else scopedId

    companion object {

        /**
         * Indice senza storico: la lista non è mai stata letta (o lo storico non è
         * leggibile). Nessuna voce è una novità e nessuna riceve una data di primo
         * avvistamento; restano solo le date dichiarate dalla lista.
         */
        fun withoutHistory(
            sourceId: String,
            entries: List<M3uEntry>,
            nowSeconds: Long,
        ): M3uDateIndex = M3uDateIndex(sourceId, entries, state = null, nowSeconds = nowSeconds)

        /**
         * Identificativi locali nell'ordine del file, con la stessa regola dei
         * duplicati di [M3uLibrary]: `-2`, `-3`… per le voci con lo stesso hash.
         * Vive qui perché serve sia al catalogo sia all'indice delle date, e deve
         * essere calcolato **una volta sola** con la stessa formula.
         */
        fun localIds(entries: List<M3uEntry>): List<String> {
            val used = HashMap<String, Int>()
            return entries.map { entry ->
                val plainId = M3uLibrary.stableId(entry)
                val occurrence = (used[plainId] ?: 0) + 1
                used[plainId] = occurrence
                if (occurrence > 1) "$plainId-$occurrence" else plainId
            }
        }
    }
}
