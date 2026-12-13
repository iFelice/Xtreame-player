package it.felixvision.tv.data.protection

import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.catalog.LiveStream
import it.felixvision.tv.data.catalog.SeriesItem
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.catalog.allCategoryIds
import it.felixvision.tv.data.channels.MyChannel
import it.felixvision.tv.data.continuewatching.ContinueEntry
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.sources.SourceIds

/**
 * Regole pure di visibilità: dato l'archivio dei contenuti protetti, tolgono
 * categorie e contenuti nascosti dalle liste mostrate nell'app. Nessun
 * Android, nessuno stato, nessun import da ui/ o tv-material: le usano la
 * schermata principale della TV e i test.
 *
 * Le regole provengono da [ProtectedContentRules]: una categoria nascosta
 * porta via anche tutti i suoi contenuti, un contenuto singolo sparisce da
 * solo.
 *
 * Un contenuto con più categorie (`category_id` + `category_ids`) è nascosto
 * se è nascosta UNA QUALSIASI delle sue categorie: nascondere "Ultimi usciti"
 * toglie il film anche da "Azione", non solo dalla categoria principale.
 * L'id del contenuto resta l'unico criterio di
 * [ProtectedContentRules.isItemHidden].
 *
 * Ogni funzione, quando [ProtectedContentData.hiddenCategories] e
 * [ProtectedContentData.hiddenItems] sono entrambe vuote, restituisce la
 * stessa istanza ricevuta (nessuna copia, nessuna allocazione).
 */
object ProtectedFilter {

    /** Vero quando non c'è nessun contenuto nascosto da applicare. */
    private fun isEmpty(data: ProtectedContentData): Boolean =
        data.hiddenCategories.isEmpty() && data.hiddenItems.isEmpty()

    /**
     * Catalogo visibile: categorie e contenuti nascosti tolti, [Catalog.updatedAtMillis] invariato.
     *
     * @param emptyCategorySourceId sorgente le cui categorie spariscono quando
     *   restano senza film: è il caso delle categorie unite delle liste M3U in
     *   Film, che si nascondono per lista e non per identificativo. `null`
     *   lascia le categorie come sono (nessuna colonna vuota creata o tolta).
     */
    fun filterCatalog(
        catalog: Catalog,
        data: ProtectedContentData,
        emptyCategorySourceId: String? = null,
    ): Catalog {
        if (isEmpty(data)) return catalog
        val liveCategories = catalog.liveCategories.filterNot {
            ProtectedContentRules.isCategoryHidden(data, ProtectedKind.LIVE, it.categoryId)
        }
        val vodCategories = catalog.vodCategories.filterNot {
            ProtectedContentRules.isCategoryHidden(data, ProtectedKind.VOD, it.categoryId)
        }
        val seriesCategories = catalog.seriesCategories.filterNot {
            ProtectedContentRules.isCategoryHidden(data, ProtectedKind.SERIES, it.categoryId)
        }
        val liveStreams = catalog.liveStreams.filterNot {
            isItemHidden(data, ProtectedKind.LIVE, it.streamId, it.allCategoryIds)
        }
        val vodStreams = catalog.vodStreams.filterNot {
            isItemHidden(data, ProtectedKind.VOD, it.streamId, it.allCategoryIds)
        }
        val vodCategoryIds = if (emptyCategorySourceId == null) {
            null
        } else {
            // Categorie unite rimaste senza film (tutti protetti): spariscono
            // invece di restare come colonne vuote.
            val used = vodStreams.mapNotNullTo(HashSet()) { it.categoryId }
            vodCategories
                .filterNot { category ->
                    SourceIds.sourceOf(category.categoryId) == emptyCategorySourceId &&
                        category.categoryId !in used
                }
                .mapTo(HashSet()) { it.categoryId }
        }
        val series = catalog.series.filterNot {
            isItemHidden(data, ProtectedKind.SERIES, it.seriesId, it.allCategoryIds)
        }
        val visibleVodCategories = if (vodCategoryIds == null) {
            vodCategories
        } else {
            vodCategories.filter { it.categoryId in vodCategoryIds }
        }
        if (
            liveCategories.size == catalog.liveCategories.size &&
            visibleVodCategories.size == catalog.vodCategories.size &&
            seriesCategories.size == catalog.seriesCategories.size &&
            liveStreams.size == catalog.liveStreams.size &&
            vodStreams.size == catalog.vodStreams.size &&
            series.size == catalog.series.size
        ) {
            // Nascosti presenti ma nessuno di questi riguarda il catalogo.
            return catalog
        }
        return catalog.copy(
            liveCategories = liveCategories,
            liveStreams = liveStreams,
            vodCategories = visibleVodCategories,
            vodStreams = vodStreams,
            seriesCategories = seriesCategories,
            series = series,
        )
    }

    /** Film visibili: quelli nascosti singolarmente e quelli di categorie nascoste. */
    fun filterVodStreams(list: List<VodStream>, data: ProtectedContentData): List<VodStream> {
        if (isEmpty(data)) return list
        val filtered = list.filterNot {
            isItemHidden(data, ProtectedKind.VOD, it.streamId, it.allCategoryIds)
        }
        return if (filtered.size == list.size) list else filtered
    }

    /** Serie visibili: quelle nascoste singolarmente e quelle di categorie nascoste. */
    fun filterSeries(list: List<SeriesItem>, data: ProtectedContentData): List<SeriesItem> {
        if (isEmpty(data)) return list
        val filtered = list.filterNot {
            isItemHidden(data, ProtectedKind.SERIES, it.seriesId, it.allCategoryIds)
        }
        return if (filtered.size == list.size) list else filtered
    }

    /**
     * Preferiti visibili. Formati reali degli id (vedi [FavoriteItem]): film
     * `vod_<streamId>`, serie `series_<seriesId>`, categoria Live
     * `livecat_<categoryId>`, vecchio canale Live `live_<streamId>`.
     * Restano i tipi che non hanno un contenuto protetto associato.
     */
    fun filterFavorites(list: List<FavoriteItem>, data: ProtectedContentData): List<FavoriteItem> {
        if (isEmpty(data)) return list
        val filtered = list.filterNot { hidden(data, it) }
        return if (filtered.size == list.size) list else filtered
    }

    private fun hidden(data: ProtectedContentData, favorite: FavoriteItem): Boolean =
        when (favorite.type) {
            // FavoriteItem.categoryId resta la categoria principale salvata
            // insieme al preferito (nessuna chiave di salvataggio cambia): qui
            // non si conoscono le altre categorie del contenuto, quindi questa
            // voce segue le regole di sempre.
            FavoriteItem.VOD -> ProtectedContentRules.isItemHidden(
                data = data,
                kind = ProtectedKind.VOD,
                itemId = favorite.id.removePrefix("vod_"),
                categoryId = favorite.categoryId,
            )

            FavoriteItem.SERIES -> ProtectedContentRules.isItemHidden(
                data = data,
                kind = ProtectedKind.SERIES,
                itemId = favorite.id.removePrefix("series_"),
                categoryId = favorite.categoryId,
            )

            FavoriteItem.LIVE_CATEGORY -> {
                // L'id è `livecat_<categoryId>`; la categoria è nota anche dal campo.
                val categoryId = favorite.categoryId
                    ?: favorite.id.removePrefix("livecat_").takeIf { it != favorite.id }
                categoryId != null &&
                    ProtectedContentRules.isCategoryHidden(data, ProtectedKind.LIVE, categoryId)
            }

            // Vecchi preferiti canale: non vengono più creati ma possono essere
            // rimasti in un archivio scritto da una versione precedente.
            FavoriteItem.LIVE -> ProtectedContentRules.isItemHidden(
                data = data,
                kind = ProtectedKind.LIVE,
                itemId = favorite.id.removePrefix("live_"),
                categoryId = favorite.categoryId,
            )

            else -> false
        }

    /** "Continua a guardare": film per streamId+categoria, serie per seriesId+categoria. */
    fun filterContinueEntries(list: List<ContinueEntry>, data: ProtectedContentData): List<ContinueEntry> {
        if (isEmpty(data)) return list
        val filtered = list.filterNot { entry ->
            when {
                entry.isMovie -> {
                    val streamId = entry.streamId
                    streamId != null && ProtectedContentRules.isItemHidden(
                        data = data,
                        kind = ProtectedKind.VOD,
                        itemId = streamId,
                        categoryId = entry.categoryId,
                    )
                }

                entry.isSeries -> {
                    val seriesId = entry.seriesId
                    seriesId != null && ProtectedContentRules.isItemHidden(
                        data = data,
                        kind = ProtectedKind.SERIES,
                        itemId = seriesId,
                        categoryId = entry.categoryId,
                    )
                }

                else -> false
            }
        }
        return if (filtered.size == list.size) list else filtered
    }

    /**
     * "I miei canali": [MyChannel] non ha la categoria, quindi si ricava dai
     * canali Live del catalogo (mappa streamId → tutte le sue categorie
     * costruita una sola volta). Se il canale ha più categorie e una qualsiasi
     * di queste è nascosta, il canale sparisce.
     */
    fun filterMyChannels(
        list: List<MyChannel>,
        data: ProtectedContentData,
        liveStreams: List<LiveStream>,
    ): List<MyChannel> {
        if (isEmpty(data) || list.isEmpty()) return list
        val categoriesById = liveStreams.associate { it.streamId to it.allCategoryIds }
        val filtered = list.filterNot { channel ->
            isItemHidden(
                data = data,
                kind = ProtectedKind.LIVE,
                itemId = channel.streamId,
                categoryIds = categoriesById[channel.streamId].orEmpty(),
            )
        }
        return if (filtered.size == list.size) list else filtered
    }

    /**
     * Contenuto nascosto per id oppure perché è nascosta una QUALSIASI delle
     * sue categorie: `isCategoryHidden` su ciascun id dell'insieme, così
     * l'appartenenza non dipende dalla categoria principale.
     */
    internal fun isItemHidden(
        data: ProtectedContentData,
        kind: ProtectedKind,
        itemId: String,
        categoryIds: Set<String>,
    ): Boolean {
        if (ProtectedContentRules.isItemHidden(data, kind, itemId, categoryId = null)) return true
        return categoryIds.any { ProtectedContentRules.isCategoryHidden(data, kind, it) }
    }
}
