@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package it.felixvision.tv.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.catalog.Category
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.m3u.M3uCategoryOrder
import it.felixvision.tv.data.m3u.M3uDateIndex
import it.felixvision.tv.data.m3u.M3U_ORDER_DATES_LABEL
import it.felixvision.tv.data.m3u.M3U_ORDER_FILE_LABEL
import it.felixvision.tv.data.m3u.M3uDateIndexSet
import it.felixvision.tv.data.m3u.M3uEntry
import it.felixvision.tv.data.m3u.M3uLibrary
import it.felixvision.tv.data.m3u.M3uNoveltyEntry
import it.felixvision.tv.data.m3u.M3uNoveltyState
import it.felixvision.tv.data.sources.SourceIds
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Ordinamento delle categorie M3U nella sezione Film e NOVITÀ delle liste.
 *
 * Si verifica quello che l'utente vede: l'etichetta del pulsante (due valori
 * soltanto: date e ordine del file), il primo titolo della griglia dopo OK e il
 * fatto che NOVITÀ mostri le novità delle liste, non i recenti Xtream.
 *
 * Un solo `setContent` per test; la sorgente scelta si passa esplicitamente,
 * come fa la schermata principale.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class FilmSectionM3uOrderTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)
    private val storage = InMemoryCategorySortStore()
    private val sourceId = "m3u_1a2b"
    private val categoryId = SourceIds.scoped(sourceId, "m3u_cat_0")

    private val nowSeconds = 1_796_000_400L

    private val vecchioEntry = M3uEntry(
        title = "Vecchio",
        url = "https://server.esempio/vecchio.mp4",
        tvgId = "vecchio",
        publishedAt = 757_382_400L,
    )
    private val nuovoEntry = M3uEntry(
        title = "Nuovo",
        url = "https://server.esempio/nuovo.mp4",
        tvgId = "nuovo",
        publishedAt = nowSeconds - 3_600L,
    )

    private val vecchio = VodStream(
        name = "Vecchio",
        streamId = SourceIds.scoped(sourceId, M3uLibrary.stableId(vecchioEntry)),
        categoryId = categoryId,
    )
    private val nuovo = VodStream(
        name = "Nuovo",
        streamId = SourceIds.scoped(sourceId, M3uLibrary.stableId(nuovoEntry)),
        categoryId = categoryId,
    )

    private fun dates(afterBaseline: Boolean = false): M3uDateIndexSet {
        val entries = listOf(vecchioEntry, nuovoEntry)
        val state = M3uNoveltyState(
            sourceId = sourceId,
            historyUpdatedAtMillis = (nowSeconds - 7_200L) * 1000L,
            entries = entries.map {
                M3uNoveltyEntry(
                    id = SourceIds.scoped(sourceId, M3uLibrary.stableId(it)),
                    firstSeenAtMillis = (nowSeconds - 600L) * 1000L,
                    lastSeenAtMillis = (nowSeconds - 600L) * 1000L,
                    baseline = !afterBaseline,
                )
            },
        )
        return M3uDateIndexSet.of(
            mapOf(sourceId to M3uDateIndex(sourceId, entries, state, nowSeconds)),
        )
    }

    private fun openCategory(id: String) {
        rule.onNodeWithTag("film_category_$id").requestFocus()
        rule.waitForIdle()
        // Il debounce di 300 ms applica la categoria col solo focus.
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
    }

    private fun leftOf(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left

    private fun assertBefore(first: String, second: String) {
        rule.waitForIdle()
        assertTrue("la card $first dovrebbe stare prima di $second", leftOf(first) < leftOf(second))
    }

    @Test
    fun `la categoria M3U parte dalle date e il pulsante passa all ordine del file`() {
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(Category(categoryId = categoryId, categoryName = "Scaletta")),
                    streams = listOf(vecchio, nuovo),
                    m3uDates = dates(),
                    scale = scale,
                    sortStorage = storage,
                    selectedFilmSource = SectionSourceKeys.M3U_LISTS,
                    filmSourceOptions = filmSourceOptionsFor(hasXtreamFilms = true, hasM3uFilms = true),
                )
            }
        }
        rule.waitForIdle()
        openCategory(categoryId)

        // Date attive: la pubblicazione più recente viene prima.
        rule.onNodeWithTag(FILM_SORT_BUTTON_TAG).assertTextEquals(M3U_ORDER_DATES_LABEL)
        assertBefore("film_${nuovo.streamId}", "film_${vecchio.streamId}")

        rule.onNodeWithTag(FILM_SORT_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        // Ordine del file: torna l'ordine della lista, e la scelta è salvata con
        // una chiave separata da quella Xtream.
        rule.onNodeWithTag(FILM_SORT_BUTTON_TAG).assertTextEquals(M3U_ORDER_FILE_LABEL)
        assertBefore("film_${vecchio.streamId}", "film_${nuovo.streamId}")
        assertEquals(
            M3uCategoryOrder.FILE,
            storage.m3uOrder(sourceId, CategorySortStore.SECTION_VOD, categoryId),
        )
    }

    @Test
    fun `la categoria NOVITA delle liste non ordina per data e non ha il pulsante`() {
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(Category(categoryId = categoryId, categoryName = "Scaletta")),
                    streams = listOf(vecchio, nuovo),
                    m3uDates = dates(afterBaseline = true),
                    // Novità già ordinate per primo inserimento: il più recente
                    // è "Vecchio", anche se è stato pubblicato nel 1994.
                    m3uNovelties = listOf(vecchio, nuovo),
                    scale = scale,
                    sortStorage = storage,
                    selectedFilmSource = SectionSourceKeys.M3U_LISTS,
                    filmSourceOptions = filmSourceOptionsFor(hasXtreamFilms = true, hasM3uFilms = true),
                )
            }
        }
        rule.waitForIdle()

        // La categoria NOVITÀ è già aperta all'avvio.
        rule.onNodeWithTag("film_${vecchio.streamId}").assertIsDisplayed()
        rule.onNodeWithTag(FILM_SORT_BUTTON_TAG).assertDoesNotExist()
        assertBefore("film_${vecchio.streamId}", "film_${nuovo.streamId}")
    }

    @Test
    fun `il pulsante M3U non eredita l ordine salvato per la stessa categoria Xtream`() {
        storage.set(CategorySortStore.SECTION_VOD, "001", CatalogSort.AZ)
        storage.setM3uOrder(sourceId, CategorySortStore.SECTION_VOD, categoryId, M3uCategoryOrder.FILE)

        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(Category(categoryId = categoryId, categoryName = "Scaletta")),
                    streams = listOf(vecchio, nuovo),
                    m3uDates = dates(),
                    scale = scale,
                    sortStorage = storage,
                    selectedFilmSource = SectionSourceKeys.M3U_LISTS,
                )
            }
        }
        rule.waitForIdle()
        openCategory(categoryId)

        rule.onNodeWithTag(FILM_SORT_BUTTON_TAG).assertTextEquals(M3U_ORDER_FILE_LABEL)
        // A-Z non esiste fra gli ordini M3U: resta l'ordine del file.
        assertBefore("film_${vecchio.streamId}", "film_${nuovo.streamId}")
    }
}
