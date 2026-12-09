package it.felixvision.tv.ui.catalog

import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.m3u.M3uDateIndex
import it.felixvision.tv.data.sources.AggregatedCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Un film di Novità preso da una lista M3U, con la lista da cui arriva.
 * L'etichetta viene dalle sorgenti note, così un film di due liste si vede due
 * volte e ognuna resta riconoscibile (come già succede per le altre viste).
 */
data class M3uNoveltyCandidate(
    val stream: VodStream,
    /** Sorgente della lista (`m3u_…`). */
    val sourceId: String,
    /** Secondi di primo inserimento/avvistamento: ordina Novità. */
    val firstInsertionSeconds: Long,
)

/** Novità M3U raccolte, pronte per essere mostrate. */
data class M3uNoveltySelection(
    val items: List<M3uNoveltyCandidate>,
    /** Voci idonee prima dei limiti: serve a sapere quanto è stato troncato. */
    val eligible: Int,
)

/**
 * Raccoglie le novità delle liste M3U.
 *
 * Ordine delle operazioni, deliberato:
 *
 * 1. **candidati**: film il cui identificativo è nello storico ed è comparso
 *    dopo la baseline ([M3uDateIndex.isNovelty]). Nessuna data di pubblicazione
 *    entra: l'idoneità è insiemistica;
 * 2. **filtro dei contenuti protetti**, fatto dal chiamante sulla lista dei
 *    candidati (in Film con la stessa funzione dei recenti Xtream). Va **prima**
 *    del limite, altrimenti una voce nascosta occuperebbe un posto visibile;
 * 3. **ordine**: primo inserimento decrescente, poi titolo, poi identificativo.
 *    Il titolo e l'identificativo rendono l'ordine stabile a parità di data;
 * 4. **limite** totale: 120 in Film, 60 in Home, senza quota per lista.
 *
 * I film restano nelle loro categorie: qui si costruisce una vista in più.
 */
object M3uNoveltyItems {

    /** Quanti film di Novità al massimo: [limit] arriva dai limiti esistenti. */
    fun select(
        candidates: List<M3uNoveltyCandidate>,
        limit: Int,
        visible: (VodStream) -> Boolean,
    ): M3uNoveltySelection {
        val ordered = candidates.sortedWith(
            Comparator<M3uNoveltyCandidate> { a, b ->
                // Prima il più recente; a parità il titolo (Collator italiano) e
                // poi l'identificativo, così l'ordine non cambia tra due avvii.
                when {
                    a.firstInsertionSeconds != b.firstInsertionSeconds ->
                        b.firstInsertionSeconds.compareTo(a.firstInsertionSeconds)
                    else -> CatalogTitles.compare(a.stream.name, b.stream.name)
                        .takeIf { it != 0 }
                        ?: a.stream.streamId.compareTo(b.stream.streamId)
                }
            },
        )
        // Il filtro dei protetti viene **prima** del taglio: le voci nascoste
        // non devono occupare posti visibili.
        val eligible = ordered.filter { visible(it.stream) }
        return M3uNoveltySelection(items = eligible.take(limit), eligible = eligible.size)
    }

    /**
     * Candidati di una lista: solo i film idonei, con la data di primo
     * inserimento. Vuoto quando lo storico non c'è (lista mai letta dalla
     * versione con Novità): senza baseline non si dice cosa è nuovo.
     */
    fun candidatesOf(
        sourceId: String,
        streams: List<VodStream>,
        dates: M3uDateIndex,
    ): List<M3uNoveltyCandidate> = streams.mapNotNull { stream ->
        if (!dates.isNovelty(stream.streamId)) return@mapNotNull null
        val firstInsertion = dates.firstInsertionSeconds(stream.streamId) ?: return@mapNotNull null
        M3uNoveltyCandidate(stream = stream, sourceId = sourceId, firstInsertionSeconds = firstInsertion)
    }

    /** Titolo dell'intestazione quando le novità vengono da più liste. */
    const val MULTI_SOURCE_TITLE: String = "Novità liste M3U"

    /**
     * Identificativo della sorgente fittizia: serve a ricollegare l'elenco alla
     * sua etichetta quando le liste sono più di una. È lo stesso valore usato
     * dal catalogo unito, quindi non introduce un identificativo nuovo.
     */
    const val MERGED_SOURCE_ID: String = AggregatedCatalog.M3U_MERGED_ID
}

/**
 * Ponte fra lo storico su disco e il catalogo, per la UI: memorizza l'ultimo
 * indice delle date costruito per ogni lista e lo espone come flusso.
 *
 * È volutamente passivo: non legge né scrive lo storico, non decide nulla. Lo
 * alimenta chi ha già in mano la lista ([it.felixvision.tv.data.sources.M3uSourceService])
 * dopo una lettura applicata; finché nessuno lo alimenta, l'elenco delle novità
 * resta vuoto e l'app si comporta come prima.
 */
class M3uDateIndexHolder {

    private val _indices = MutableStateFlow<Map<String, M3uDateIndex>>(emptyMap())

    /** Ultimo indice per sorgente (`m3u_…`). */
    val indices: StateFlow<Map<String, M3uDateIndex>> = _indices.asStateFlow()

    /** Sostituisce l'indice di una lista (dopo una lettura o un refresh). */
    fun put(sourceId: String, index: M3uDateIndex) {
        _indices.value = _indices.value + (sourceId to index)
    }

    /** Toglie l'indice di una lista sparita o spenta. */
    fun remove(sourceId: String) {
        val current = _indices.value
        if (sourceId !in current) return
        _indices.value = current - sourceId
    }

    /** Svuota tutto (cambio di sorgenti, logout, test). */
    fun clear() {
        if (_indices.value.isNotEmpty()) _indices.value = emptyMap()
    }
}
