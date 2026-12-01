package it.felixvision.tv.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.catalog.Category
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.progress.ProgressKeys
import it.felixvision.tv.data.progress.WatchProgress
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Menù della pressione lunga sulle card film.
 *
 * Le voci delle liste M3U non aprono la scheda di dettaglio (OK avvia subito il
 * video), quindi i due comandi della scheda — Preferiti e Visto/non visto —
 * devono stare nel menù della pressione lunga. Le voci Xtream tengono il
 * comportamento di sempre: la pressione lunga cambia i Preferiti e basta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class FilmCardMenuTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val category = Category(categoryId = "m3u_all:1", categoryName = "Categoria lista")
    private val m3uFilm = VodStream(streamId = "m3u_1:101", name = "Film lista", categoryId = "m3u_all:1")
    private val xtreamFilm = VodStream(streamId = "201", name = "Film account", categoryId = "m3u_all:1")

    // Un film recente in un'altra categoria tiene in piedi Novità, che è la
    // categoria iniziale: senza, la griglia parte vuota e la colonna delle voci
    // non si può confermare.
    private val recentFilm = VodStream(streamId = "900", name = "Film recente", categoryId = "777")

    private val filmTag = "film_${m3uFilm.streamId}"
    private val filmSeenTag = "film_${m3uFilm.streamId}_seen"

    /** OK sulla voce della colonna: la categoria diventa quella e il focus va sulla prima card. */
    private fun confirmCategory() {
        rule.onNodeWithTag("film_category_${category.categoryId}")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun longPress(tag: String) {
        rule.onNodeWithTag(tag).performKeyInput { pressKey(Key.Menu) }
        rule.waitForIdle()
    }

    @Test
    fun `Film - la pressione lunga su una card di lista apre i due comandi`() {
        val focus = FocusRequester()
        var favoriteCalls = 0
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(category),
                    streams = listOf(m3uFilm),
                    recentStreams = listOf(recentFilm),
                    scale = scale,
                    contentFocusRequester = focus,
                    favorites = listOf(
                        FavoriteItem(
                            id = "vod_${m3uFilm.streamId}",
                            type = "vod",
                            title = m3uFilm.name,
                            categoryId = m3uFilm.categoryId,
                        ),
                    ),
                    progress = mapOf(ProgressKeys.movie(m3uFilm.streamId) to WatchProgress(markedWatched = true)),
                    onLongPressFilm = { favoriteCalls++ },
                )
            }
        }
        rule.waitForIdle()
        confirmCategory()
        rule.onNodeWithTag(filmTag).assertIsDisplayed()

        longPress(filmTag)

        // Il menù si apre con le due righe, ognuna con lo stato di adesso.
        rule.onNodeWithTag(FILM_CARD_MENU_TAG).assertIsDisplayed()
        rule.onNodeWithTag(FILM_CARD_MENU_FAVORITE_TAG)
            .assertTextEquals(FilmCardMenuTexts.FAVORITE_REMOVE)
        rule.onNodeWithTag(FILM_CARD_MENU_WATCHED_TAG)
            .assertTextEquals(FilmCardMenuTexts.UNWATCHED)
        // Aprire il menù non cambia niente da solo.
        assertEquals(0, favoriteCalls)
    }

    @Test
    fun `Film - il menu toglie il visto e aggiunge ai preferiti`() {
        val focus = FocusRequester()
        var favoriteCalls = 0
        val toggles = mutableListOf<Pair<String, Boolean>>()
        var progressMap by mutableStateOf(
            mapOf<String, WatchProgress>(
                ProgressKeys.movie(m3uFilm.streamId) to WatchProgress(markedWatched = true),
            ),
        )
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(category),
                    streams = listOf(m3uFilm),
                    recentStreams = listOf(recentFilm),
                    scale = scale,
                    contentFocusRequester = focus,
                    progress = progressMap,
                    onLongPressFilm = { favoriteCalls++ },
                    onToggleWatched = { film, watched, _ ->
                        toggles += film.streamId to watched
                        progressMap = if (watched) {
                            mapOf(ProgressKeys.movie(film.streamId) to WatchProgress(markedWatched = true))
                        } else {
                            emptyMap()
                        }
                    },
                )
            }
        }
        rule.waitForIdle()
        confirmCategory()
        rule.onNodeWithTag(filmSeenTag, useUnmergedTree = true).assertExists()

        // "Segna come non visto": la voce esce dall'archivio e l'occhio sparisce.
        longPress(filmTag)
        rule.onNodeWithTag(FILM_CARD_MENU_WATCHED_TAG).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf(m3uFilm.streamId to false), toggles)
        rule.onNodeWithTag(FILM_CARD_MENU_TAG).assertDoesNotExist()
        rule.onNodeWithTag(filmSeenTag, useUnmergedTree = true).assertDoesNotExist()

        // Riaprendo il menù l'etichetta dice il contrario, e la riga dei
        // Preferiti aggiunge la voce (qui non è tra i preferiti).
        longPress(filmTag)
        rule.onNodeWithTag(FILM_CARD_MENU_WATCHED_TAG).assertTextEquals(FilmCardMenuTexts.WATCHED)
        rule.onNodeWithTag(FILM_CARD_MENU_FAVORITE_TAG)
            .assertTextEquals(FilmCardMenuTexts.FAVORITE_ADD)
        rule.onNodeWithTag(FILM_CARD_MENU_FAVORITE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, favoriteCalls)
        rule.onNodeWithTag(FILM_CARD_MENU_TAG).assertDoesNotExist()
    }

    @Test
    fun `Film - la pressione lunga su una card Xtream resta il preferito immediato`() {
        val focus = FocusRequester()
        var favoriteCalls = 0
        rule.setContent {
            FvpTheme {
                FilmSection(
                    categories = listOf(category),
                    streams = listOf(xtreamFilm),
                    recentStreams = listOf(recentFilm),
                    scale = scale,
                    contentFocusRequester = focus,
                    onLongPressFilm = { favoriteCalls++ },
                )
            }
        }
        rule.waitForIdle()
        confirmCategory()

        longPress("film_${xtreamFilm.streamId}")

        assertEquals(1, favoriteCalls)
        rule.onNodeWithTag(FILM_CARD_MENU_TAG).assertDoesNotExist()
    }
}
