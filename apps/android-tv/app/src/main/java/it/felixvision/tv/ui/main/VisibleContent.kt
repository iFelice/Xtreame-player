package it.felixvision.tv.ui.main

import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.catalog.SeriesItem
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.channels.MyChannel
import it.felixvision.tv.data.continuewatching.ContinueEntry
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.m3u.M3uDateNovelty
import it.felixvision.tv.data.protection.ProtectedContentData
import it.felixvision.tv.data.protection.ProtectedFilter
import it.felixvision.tv.data.sources.AggregatedCatalog
import it.felixvision.tv.data.sources.SourceIds
import it.felixvision.tv.ui.catalog.M3uNoveltyItems
import it.felixvision.tv.ui.catalog.NOVITA_CATEGORY_RECENT_LIMIT
import it.felixvision.tv.ui.catalog.NOVITA_HOME_M3U_LIMIT

/**
 * Tutte le liste che la schermata principale mostra, già filtrate in base alla
 * visibilità dei contenuti protetti.
 *
 * È una funzione pura (nessun Compose, nessun Android) così la scelta delle
 * liste si può verificare nei test senza comporre l'intera schermata: con
 * [unlocked] vero, o senza nulla di nascosto, restituisce le stesse istanze
 * ricevute.
 *
 * [pending] è vero quando la sessione è bloccata e l'archivio dei contenuti
 * protetti dell'account corrente non è ancora stato letto: in quel caso non si
 * mostra niente, perché finché non si sa cosa è nascosto qualunque contenuto
 * potrebbe esserlo.
 */
data class VisibleContent(
    val catalog: Catalog?,
    val recentFilms: List<VodStream>,
    val recentSeries: List<SeriesItem>,
    val favorites: List<FavoriteItem>,
    val continueEntries: List<ContinueEntry>,
    val myChannels: List<MyChannel>,
    val pending: Boolean = false,
    /**
     * Novità delle liste M3U già senza i contenuti protetti, **non ancora
     * tagliate**: il tetto è diverso in Home (150) e in Film (120), e il taglio
     * va fatto dopo il filtro, altrimenti una voce nascosta occuperebbe un
     * posto visibile.
     */
    val m3uNovelties: List<M3uDateNovelty> = emptyList(),
)

fun visibleContent(
    catalog: Catalog?,
    recentFilms: List<VodStream>,
    recentSeries: List<SeriesItem>,
    favorites: List<FavoriteItem>,
    continueEntries: List<ContinueEntry>,
    myChannels: List<MyChannel>,
    data: ProtectedContentData?,
    unlocked: Boolean,
    /** Novità M3U già candidate (non ancora filtrate né tagliate). */
    m3uNovelties: List<M3uDateNovelty> = emptyList(),
): VisibleContent {
    if (unlocked) {
        return VisibleContent(
            catalog = catalog,
            recentFilms = recentFilms,
            recentSeries = recentSeries,
            favorites = favorites,
            continueEntries = continueEntries,
            myChannels = myChannels,
            m3uNovelties = m3uNovelties,
        )
    }
    if (data == null) {
        // Sessione bloccata e archivio non ancora letto (primo avvio, cambio
        // account, ricarica dopo una modifica): nessun contenuto finché non si
        // sa cosa è nascosto.
        return VisibleContent(
            catalog = null,
            recentFilms = emptyList(),
            recentSeries = emptyList(),
            favorites = emptyList(),
            continueEntries = emptyList(),
            myChannels = emptyList(),
            // Sessione bloccata e archivio non letto: nessuna novità M3U finché
            // non si sa cosa è nascosto.
            m3uNovelties = emptyList(),
            pending = true,
        )
    }
    val visibleCatalog = catalog?.let { ProtectedFilter.filterCatalog(it, data) }
    return VisibleContent(
        catalog = visibleCatalog,
        recentFilms = ProtectedFilter.filterVodStreams(recentFilms, data),
        recentSeries = ProtectedFilter.filterSeries(recentSeries, data),
        favorites = ProtectedFilter.filterFavorites(favorites, data),
        continueEntries = ProtectedFilter.filterContinueEntries(continueEntries, data),
        // Filtro **prima** del taglio: le voci nascoste non consumano posti.
        m3uNovelties = filterNovelties(m3uNovelties, data),
        // La categoria dei canali si ricava dal catalogo COMPLETO: se la
        // categoria è nascosta i suoi canali non sono più nel catalogo visibile
        // e la mappa perderebbe proprio quelli da togliere (categoria ignota =
        // canale lasciato). Le categorie nascoste se le toglie isItemHidden.
        myChannels = ProtectedFilter.filterMyChannels(
            list = myChannels,
            data = data,
            liveStreams = catalog?.liveStreams.orEmpty(),
        ),
    )
}

/**
 * Catalogo della sorgente scelta in Film con i contenuti protetti tolti.
 *
 * Serve alla sezione Film, che mostra una sola sorgente per volta: le regole
 * sono le stesse di [visibleContent], sullo stesso archivio di contenuti
 * nascosti. Con la sessione sbloccata il catalogo passa com'è; con l'archivio
 * non ancora letto il chiamante non mostra nulla (vedi [VisibleContent.pending]).
 */
fun protectedFilmCatalog(
    catalog: Catalog?,
    data: ProtectedContentData?,
    unlocked: Boolean,
): Catalog? {
    if (catalog == null) return null
    if (unlocked || data == null) return catalog
    // Nella vista unita delle liste M3U le categorie si chiamano con
    // l'identificativo fuso (`m3u_all:…`), ma i contenuti protetti si scelgono
    // per lista: la regola arriva dalle categorie delle singole liste, che
    // stanno fra quelle della voce, e una categoria fusa rimasta senza film
    // sparisce invece di restare vuota.
    val emptyCategorySourceId = if (catalog.vodCategories.any { category ->
            SourceIds.sourceOf(category.categoryId) == AggregatedCatalog.M3U_MERGED_ID
        }
    ) {
        AggregatedCatalog.M3U_MERGED_ID
    } else {
        null
    }
    return ProtectedFilter.filterCatalog(catalog, data, emptyCategorySourceId)
}

/** Novità M3U senza i contenuti nascosti: si serve di `ProtectedFilter`. */
internal fun filterNovelties(
    candidates: List<M3uDateNovelty>,
    data: ProtectedContentData,
): List<M3uDateNovelty> {
    if (candidates.isEmpty()) return emptyList()
    val visible = ProtectedFilter.filterVodStreams(candidates.map { it.stream }, data)
        .mapTo(HashSet()) { it.streamId }
    if (visible.size == candidates.size) return candidates
    return candidates.filter { it.stream.streamId in visible }
}

/**
 * Film di Novità delle liste M3U per la sezione Film, con il tetto della
 * categoria (120): le voci arrivano **già filtrate** da [VisibleContent], il
 * taglio è l'ultimo passo. Ordine invariato: primo inserimento/avvistamento,
 * mai la data di pubblicazione.
 */
fun m3uFilmNovelties(candidates: List<M3uDateNovelty>): List<VodStream> =
    M3uNoveltyItems.select(
        candidates = candidates,
        limit = NOVITA_CATEGORY_RECENT_LIMIT,
        visible = { true },
    ).items.map { it.stream }

/**
 * Film di Novità M3U per la riga della Home: tetto di 150, applicato **dopo** il
 * filtro dei contenuti protetti fatto da [VisibleContent].
 */
fun m3uHomeNovelties(candidates: List<M3uDateNovelty>): List<VodStream> =
    M3uNoveltyItems.select(
        candidates = candidates,
        limit = NOVITA_HOME_M3U_LIMIT,
        visible = { true },
    ).items.map { it.stream }
