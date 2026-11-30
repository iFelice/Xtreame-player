package it.felixvision.tv.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.catalog.Category
import it.felixvision.tv.data.catalog.SeriesItem
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Freccia sinistra dentro le griglie di Film e Serie.
 *
 * Il difetto: da una card della **seconda** colonna, un solo tocco a sinistra
 * finiva sulla colonna delle categorie senza fermarsi sulla card della prima
 * colonna. Causa: i due rami `onPreviewKeyEvent` per il bordo sinistro non
 * controllavano il tipo di evento, quindi reagivano anche al **rilascio** del
 * tasto — e il rilascio arriva alla card su cui il focus è appena arrivato, che
 * è di prima colonna e quindi di bordo.
 *
 * Qui si pilota la pressione e il rilascio separatamente: la pressione deve
 * spostare di **una** colonna, il rilascio non deve fare niente. Con il test
 * "a tocco unico" (`pressKey`) si verifica poi che il gesto intero si fermi
 * sulla prima colonna, e che dal bordo sinistro la colonna delle categorie si
 * apra ancora.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class GridLeftEdgeFocusTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    // Una sola categoria con due contenuti: in una griglia da 5 colonne stanno
    // nella prima riga, alle colonne 1 e 2. Un film recente in un'altra
    // categoria tiene in piedi Novità, che è la categoria iniziale: così la
    // colonna delle voci è già aperta e si può confermare la categoria 001.
    private val filmCategory = Category(categoryId = "001", categoryName = "Categoria film")
    private val films = listOf(
        VodStream(streamId = "001", name = "Film uno", categoryId = "001", added = "2024-01-01"),
        VodStream(streamId = "002", name = "Film due", categoryId = "001", added = "2024-01-02"),
    )
    private val recentFilm = VodStream(streamId = "009", name = "Film recente", categoryId = "002", added = "2024-01-03")

    private val filmTags = films.map { "film_${it.streamId}" }.toSet()

    private val serieCategory = Category(categoryId = "001", categoryName = "Categoria serie")
    private val series = listOf(
        SeriesItem(seriesId = "001", name = "Serie uno", categoryId = "001", lastModified = "2024-01-01"),
        SeriesItem(seriesId = "002", name = "Serie due", categoryId = "001", lastModified = "2024-01-02"),
    )
    private val recentSerie = SeriesItem(seriesId = "009", name = "Serie recente", categoryId = "002", lastModified = "2024-01-03")

    private val serieTags = series.map { "serie_${it.seriesId}" }.toSet()

    /**
     * "Il nodo non ha il focus". Compose scrive `Focused` solo sui nodi che ce
     * l'hanno, quindi il confronto con `false` fallisce anche quando il nodo è
     * semplicemente senza focus: si nega il valore.
     */
    private fun hasNoFocus(): SemanticsMatcher =
        SemanticsMatcher("senza focus") { node ->
            node.config.getOrNull(SemanticsProperties.Focused) != true
        }

    /** Tag del nodo che ha il focus in questo momento. */
    private fun focusedTag(): String? =
        rule.onAllNodes(isFocused(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.TestTag)

    /** OK su una voce della colonna: la categoria diventa quella e il focus va sulla prima card. */
    private fun confirmCategory(tag: String) {
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun `Film - un tocco a sinistra dalla seconda colonna si ferma sulla prima`() {
        val focus = FocusRequester()
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(filmCategory),
                    streams = films,
                    recentStreams = listOf(recentFilm),
                    scale = scale,
                    contentFocusRequester = focus,
                )
            }
        }
        rule.waitForIdle()
        confirmCategory("film_category_001")
        rule.onNodeWithTag("film_grid_5").assertIsDisplayed()

        // La voce confermata porta il focus sulla prima copertina.
        val first = checkNotNull(focusedTag()) { "atteso il focus su una card della griglia" }
        assertTrue("atteso il focus su una card della griglia, trovato $first", first in filmTags)

        // Freccia destra: dalla prima alla seconda colonna, stesso rigo.
        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        val second = checkNotNull(focusedTag()) { "atteso il focus sulla seconda colonna" }
        assertTrue("atteso il focus su una card, trovato $second", second in filmTags)
        assertNotEquals("la freccia destra deve cambiare card", first, second)

        // Pressione a sinistra: il focus torna sulla prima colonna, la colonna
        // delle categorie resta compatta.
        rule.onNodeWithTag(second).performKeyInput { keyDown(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("la pressione deve spostare di una colonna", first, focusedTag())
        rule.onNodeWithTag("film_category_001").assert(hasNoFocus())

        // Rilascio dello stesso tasto: **non** deve spostare il focus sulla
        // colonna delle categorie. È il difetto che questo test difende.
        rule.onNodeWithTag(first).performKeyInput { keyUp(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("il rilascio non deve spostare il focus", first, focusedTag())
        rule.onNodeWithTag("film_category_001").assert(hasNoFocus())

        // Il gesto intero, come lo manda un telecomando (pressione + rilascio):
        // stesso risultato, si ferma sulla prima colonna.
        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals("la freccia destra torna sulla seconda colonna", second, focusedTag())
        rule.onNodeWithTag(second).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("il tocco unico si ferma sulla prima colonna", first, focusedTag())

        // Dal bordo sinistro Sinistra apre ancora la colonna delle categorie.
        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        rule.onNodeWithTag("film_category_001").assertIsFocused()
    }

    @Test
    fun `Serie - un tocco a sinistra dalla seconda colonna si ferma sulla prima`() {
        val focus = FocusRequester()
        rule.setContent {
            FvpTheme {
                SerieSection(
                    categories = listOf(serieCategory),
                    series = series,
                    recentSeries = listOf(recentSerie),
                    scale = scale,
                    contentFocusRequester = focus,
                )
            }
        }
        rule.waitForIdle()
        confirmCategory("serie_category_001")
        rule.onNodeWithTag("serie_grid_5").assertIsDisplayed()

        val first = checkNotNull(focusedTag()) { "atteso il focus su una card della griglia" }
        assertTrue("atteso il focus su una card della griglia, trovato $first", first in serieTags)

        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        val second = checkNotNull(focusedTag()) { "atteso il focus sulla seconda colonna" }
        assertTrue("atteso il focus su una card, trovato $second", second in serieTags)
        assertNotEquals("la freccia destra deve cambiare card", first, second)

        rule.onNodeWithTag(second).performKeyInput { keyDown(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("la pressione deve spostare di una colonna", first, focusedTag())
        rule.onNodeWithTag("serie_category_001").assert(hasNoFocus())

        rule.onNodeWithTag(first).performKeyInput { keyUp(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("il rilascio non deve spostare il focus", first, focusedTag())
        rule.onNodeWithTag("serie_category_001").assert(hasNoFocus())

        // Tocco unico (pressione + rilascio) dalla seconda colonna: si ferma
        // sulla prima, come in Film.
        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals("la freccia destra torna sulla seconda colonna", second, focusedTag())
        rule.onNodeWithTag(second).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        assertEquals("il tocco unico si ferma sulla prima colonna", first, focusedTag())

        rule.onNodeWithTag(first).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        rule.onNodeWithTag("serie_category_001").assertIsFocused()
    }
}
