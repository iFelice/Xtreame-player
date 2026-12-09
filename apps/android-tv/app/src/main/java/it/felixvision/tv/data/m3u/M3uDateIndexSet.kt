package it.felixvision.tv.data.m3u

import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.sources.AggregatedCatalog
import it.felixvision.tv.data.sources.SourceIds

/**
 * Date delle liste M3U quando ci sono **più** liste: ogni lista ha il suo
 * storico, il catalogo unito ha un solo identificativo di categoria.
 *
 * Non serve un contenitore di comodo: l'identificativo di una voce porta già il
 * `sourceId` della sua lista (`m3u_…:<hash>`), quindi ogni voce si spiega con il
 * suo storico e due liste non si contaminano. La categoria fusa delle liste
 * (`m3u_all:…`) raggruppa voci di liste diverse: senza questo ponte, l'indice
 * della categoria non troverebbe lo storico giusto.
 */
data class M3uDateIndexSet(
    /** Indice di ogni lista, per `sourceId`. */
    val bySource: Map<String, M3uDateIndex>,
) {

    /** Indice di una lista, `null` se quella lista non ha ancora uno storico. */
    fun indexOf(sourceId: String): M3uDateIndex? = bySource[sourceId]

    /**
     * Storico della lista a cui appartiene la voce, `null` se la lista non ha
     * ancora uno storico (o se la voce non porta una sorgente).
     *
     * Una voce appartiene a **una** lista: l'identificativo è già
     * `<sourceId>:<hash>`, quindi una categoria fusa (`m3u_all:…`) non deve far
     * guardare gli storici di tutte le liste.
     */
    fun indexOfStream(streamId: String): M3uDateIndex? {
        val own = SourceIds.sourceOf(streamId) ?: return null
        return bySource[own]
    }

    /** Data di ordinamento della categoria, dalle regole della lista della voce. */
    fun categoryDateSeconds(streamId: String): Long? =
        indexOfStream(streamId)?.categoryDateSeconds(streamId)

    /** Primo inserimento/avvistamento per Novità, dalle regole della lista. */
    fun firstInsertionSeconds(streamId: String): Long? =
        indexOfStream(streamId)?.firstInsertionSeconds(streamId)

    /** Vero quando la lista della voce la considera comparsa dopo la baseline. */
    fun isNovelty(streamId: String): Boolean =
        indexOfStream(streamId)?.isNovelty(streamId) == true

    companion object {

        /** Nessuna lista con uno storico: la vista resta senza date. */
        val EMPTY: M3uDateIndexSet = M3uDateIndexSet(emptyMap())

        fun of(indices: Map<String, M3uDateIndex>): M3uDateIndexSet =
            if (indices.isEmpty()) EMPTY else M3uDateIndexSet(indices)
    }
}

/**
 * Film di una categoria nell'ordine scelto fra **date** e **file**.
 *
 * Due ordini, non tre: le voci M3U non hanno anno né una data di aggiunta del
 * provider. L'ordine del file resta sempre scegliibile — è quello in cui le voci
 * sono scritte nella lista — mentre senza date tutte le voci vanno in fondo
 * nella stessa sequenza, quindi la categoria resta comunque nell'ordine del
 * file: nessuna data inventata per le voci vecchie.
 */
enum class M3uCategoryOrder {

    /** Data della categoria dal più recente; senza data, in fondo. */
    ADDED,

    /** Ordine del file: l'ordine in cui le liste elencano le voci. */
    FILE;

    /** Ordine che viene dopo questo, a ciclo: il pulsante gira su due valori. */
    fun next(): M3uCategoryOrder = entries[(ordinal + 1) % entries.size]

    /**
     * Testo del pulsante. Gli ordini sono due e l'etichetta dice sempre **quale
     * ordine è attivo adesso**, come per le categorie Xtream.
     */
    fun buttonLabel(): String = when (this) {
        ADDED -> M3U_ORDER_DATES_LABEL
        FILE -> M3U_ORDER_FILE_LABEL
    }

    companion object {

        /** Ordine predefinito: le date, che è la novità di questa versione. */
        val DEFAULT: M3uCategoryOrder = ADDED

        private const val FILE_KEY = "file"

        fun fromStorage(value: String?): M3uCategoryOrder =
            if (value?.trim()?.lowercase() == FILE_KEY) FILE else DEFAULT

        fun storageKey(order: M3uCategoryOrder): String = when (order) {
            ADDED -> "added"
            FILE -> FILE_KEY
        }
    }
}

/**
 * Pulsante quando le voci seguono le date (pubblicazione, inserimento
 * dichiarato o primo avvistamento dopo la baseline). È il valore predefinito,
 * come "Aggiunti di recente" per Xtream.
 */
const val M3U_ORDER_DATES_LABEL: String = "Ordina: Data"

/** Pulsante quando le voci seguono l'ordine in cui sono scritte nella lista. */
const val M3U_ORDER_FILE_LABEL: String = "Ordina: Ordine del file"

/**
 * Ordina i film di una categoria M3U.
 *
 * - [M3uCategoryOrder.ADDED]: data della categoria, dal più recente. Le voci
 *   **senza data** (la baseline senza `tvg-published`/`tvg-added`) vanno in
 *   fondo, nell'ordine del file fra loro: non ricevono una data inventata e non
 *   cambiano posto a ogni avvio.
 * - [M3uCategoryOrder.FILE]: l'ordine di [films] così com'è.
 *
 * A parità di data decide il titolo (Collator italiano) e poi l'identificativo:
 * due voci con la stessa data non si scambiano di posto fra un avvio e l'altro.
 */
fun sortedM3uFilms(
    films: List<VodStream>,
    order: M3uCategoryOrder,
    dates: M3uDateIndexSet,
    compareTitles: (String, String) -> Int,
): List<VodStream> = when (order) {
    M3uCategoryOrder.FILE -> films
    M3uCategoryOrder.ADDED -> {
        val positions = films.withIndex().associate { (index, film) -> film.streamId to index }
        films.sortedWith(
            Comparator<VodStream> { a, b ->
                val dateA = dates.categoryDateSeconds(a.streamId)
                val dateB = dates.categoryDateSeconds(b.streamId)
                when {
                    // Senza data: in fondo, senza inventarne una.
                    dateA == null && dateB == null ->
                        (positions[a.streamId] ?: 0).compareTo(positions[b.streamId] ?: 0)
                    dateA == null -> 1
                    dateB == null -> -1
                    dateA != dateB -> dateB.compareTo(dateA)
                    else -> compareTitles(a.name, b.name)
                        .takeIf { it != 0 }
                        ?: a.streamId.compareTo(b.streamId)
                }
            },
        )
    }
}

/**
 * Un film di Novità preso da una lista M3U, con la lista da cui arriva.
 *
 * Vive in `data` perché la vista (Home e Film) e il catalogo devono parlare
 * dello stesso oggetto senza che `data` dipenda da `ui`: l'etichetta della lista
 * arriva dalle sorgenti note.
 */
data class M3uDateNovelty(
    val stream: VodStream,
    /** Sorgente della lista (`m3u_…`). */
    val sourceId: String,
    /** Secondi di primo inserimento/avvistamento: ordina Novità. */
    val firstInsertionSeconds: Long,
    /**
     * Posizione nei candidati d'origine: distingue due viste della stessa voce
     * (una per lista) e rende l'ordine stabile a parità di tutto il resto.
     */
    val ordinal: Int = 0,
)

/**
 * Novità delle liste M3U: i film comparsi **dopo** la baseline, con la lista da
 * cui arrivano.
 *
 * L'idoneità è insiemistica ([M3uDateIndexSet.isNovelty]): una voce della
 * baseline non è nuova nemmeno se la lista le dichiara una data recente — la
 * data non c'entra.
 */
object M3uFilmNovelties {

    /**
     * Candidati della vista M3U unita.
     *
     * [dates] deve contenere l'indice di **ogni** lista: senza, quella lista non
     * può dire cosa è nuovo, e le sue voci non entrano (meglio niente che
     * novità inventate).
     */
    fun candidates(
        streams: List<VodStream>,
        dates: M3uDateIndexSet,
    ): List<M3uDateNovelty> {
        val result = ArrayList<M3uDateNovelty>(streams.size)
        for (stream in streams) {
            val index = dates.indexOfStream(stream.streamId) ?: continue
            if (!index.isNovelty(stream.streamId)) continue
            val first = index.firstInsertionSeconds(stream.streamId) ?: continue
            result += M3uDateNovelty(
                stream = stream,
                sourceId = index.sourceId,
                firstInsertionSeconds = first,
            )
        }
        return result
    }

    /** Testo della categoria Novità quando le liste sono più di una. */
    const val MERGED_CATEGORY_ID: String = AggregatedCatalog.M3U_MERGED_ID
}
