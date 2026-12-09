package it.felixvision.tv.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.progress.ProgressKeys
import it.felixvision.tv.data.progress.WatchProgress
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Riga NOVITÀ delle liste M3U nella pagina Novità della Home.
 *
 * Deve essere **separata** da quella Xtream (titolo suo, riga sua), mostrare i
 * film nell'ordine ricevuto — primo inserimento, non pubblicazione — e aprire
 * subito la riproduzione, perché le voci delle liste non hanno una scheda.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class NovitaM3uRowTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val xtreamFilm = VodStream(streamId = "001", name = "Film Xtream", categoryId = "001")
    private val m3uVecchio = VodStream(
        streamId = "m3u_1a2b:aaaa",
        name = "Vecchio ma nuovo",
        categoryId = "m3u_all:m3u_cat_0",
    )
    private val m3uNuovo = VodStream(
        streamId = "m3u_1a2b:bbbb",
        name = "Nuovo",
        categoryId = "m3u_all:m3u_cat_0",
    )

    @Test
    fun `la riga NOVITA M3U e separata e apre subito il film`() {
        var played: VodStream? = null
        rule.setContent {
            FvpTheme {
                NovitaSection(
                    recentFilms = listOf(xtreamFilm),
                    recentSeries = emptyList(),
                    // Già ordinate per primo inserimento: la vecchia data di
                    // pubblicazione non conta.
                    m3uNoveltyFilms = listOf(m3uVecchio, m3uNuovo),
                    scale = scale,
                    onPlayFilm = { film -> played = film },
                )
            }
        }
        rule.waitForIdle()

        // Due righe, due titoli: nessuna mescolanza.
        rule.onNodeWithTag("novita_films_row").assertIsDisplayed()
        rule.onNodeWithTag("novita_m3u_row").assertIsDisplayed()
        rule.onNodeWithText(M3U_NOVITA_HOME_TITLE).assertIsDisplayed()
        rule.onNodeWithTag("novita_film_${xtreamFilm.streamId}").assertIsDisplayed()

        // Ordine ricevuto, non ricalcolato qui.
        val primo = rule.onNodeWithTag("novita_m3u_film_${m3uVecchio.streamId}")
            .fetchSemanticsNode().boundsInRoot.left
        val secondo = rule.onNodeWithTag("novita_m3u_film_${m3uNuovo.streamId}")
            .fetchSemanticsNode().boundsInRoot.left
        assertTrue("il primo inserimento sta a sinistra", primo < secondo)

        rule.onNodeWithTag("novita_m3u_film_${m3uVecchio.streamId}")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(m3uVecchio.streamId, played?.streamId)
    }

    @Test
    fun `senza novita delle liste la riga non esiste`() {
        rule.setContent {
            FvpTheme {
                NovitaSection(
                    recentFilms = listOf(xtreamFilm),
                    recentSeries = emptyList(),
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("novita_films_row").assertIsDisplayed()
        rule.onNodeWithTag("novita_m3u_row").assertDoesNotExist()
        rule.onNodeWithTag("novita_m3u_title").assertDoesNotExist()
    }

    @Test
    fun `la riga M3U mostra il progresso e la stella dei preferiti`() {
        rule.setContent {
            FvpTheme {
                NovitaSection(
                    recentFilms = emptyList(),
                    recentSeries = emptyList(),
                    m3uNoveltyFilms = listOf(m3uNuovo),
                    scale = scale,
                    favorites = listOf(
                        FavoriteItem(
                            id = "vod_${m3uNuovo.streamId}",
                            type = "vod",
                            title = m3uNuovo.name,
                            categoryId = m3uNuovo.categoryId,
                        ),
                    ),
                    progress = mapOf(
                        ProgressKeys.movie(m3uNuovo.streamId) to WatchProgress(markedWatched = true),
                    ),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("novita_m3u_film_${m3uNuovo.streamId}_fav_star", useUnmergedTree = true)
            .assertExists()
        rule.onNodeWithTag("novita_m3u_film_${m3uNuovo.streamId}_seen", useUnmergedTree = true)
            .assertExists()
    }
}
