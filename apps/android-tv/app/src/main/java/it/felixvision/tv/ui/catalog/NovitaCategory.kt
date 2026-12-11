package it.felixvision.tv.ui.catalog

import it.felixvision.tv.data.catalog.Category
import it.felixvision.tv.data.catalog.SeriesItem
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.catalog.allCategoryIds

const val NOVITA_CATEGORY_ID = "__fvp_novita__"

/** Massimo di film e serie recenti mostrati per riga nella pagina Novità. */
const val NOVITA_HOME_ROW_LIMIT = 60

/** Righe della pagina Novità: i recenti Xtream e, separata, NOVITÀ delle liste M3U. */
const val NOVITA_HOME_M3U_LIMIT = 60

/** Massimo di elementi recenti disponibili nella categoria Novità di Film e Serie. */
const val NOVITA_CATEGORY_RECENT_LIMIT = 120

/**
 * La home mostra una selezione più breve rispetto alle sezioni Film e Serie.
 *
 * [limit] esiste perché la riga NOVITÀ delle liste M3U ha un tetto suo: il
 * chiamante deve applicare il filtro dei contenuti protetti **prima** del
 * taglio, e questo è il taglio.
 */
fun <T> novitaHomeItems(items: List<T>, limit: Int = NOVITA_HOME_ROW_LIMIT): List<T> =
    items.take(limit)

/**
 * Nome della categoria locale nella colonna delle categorie: maiuscolo, con la
 * À accentata. Il menu laterale ([it.felixvision.tv.ui.navigation.DrawerSection])
 * resta invece "Novità".
 */
const val NOVITA_CATEGORY_NAME = "NOVITÀ"

/** Categoria locale seguita dalle categorie del provider, nello stesso ordine. */
fun withNovitaCategory(categories: List<Category>): List<Category> =
    listOf(Category(categoryId = NOVITA_CATEGORY_ID, categoryName = NOVITA_CATEGORY_NAME)) + categories

/**
 * I contenuti recenti mantengono il proprio categoryId originale.
 *
 * Un contenuto compare in OGNI categoria che il provider gli assegna
 * (`category_id` principale + `category_ids`), non solo nella principale:
 * l'appartenenza si verifica con `categoryId in it.allCategoryIds`. L'ordine
 * dentro la categoria resta quello dell'elenco del provider.
 */
fun filmsForCategory(categoryId: String, streams: List<VodStream>, recent: List<VodStream>): List<VodStream> =
    if (categoryId == NOVITA_CATEGORY_ID) recent else streams.filter { categoryId in it.allCategoryIds }

/** Come [filmsForCategory]: un contenuto compare in tutte le sue categorie. */
fun seriesForCategory(categoryId: String, series: List<SeriesItem>, recent: List<SeriesItem>): List<SeriesItem> =
    if (categoryId == NOVITA_CATEGORY_ID) recent else series.filter { categoryId in it.allCategoryIds }
