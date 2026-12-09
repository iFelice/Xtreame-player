package it.felixvision.tv.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.m3u.M3uNoveltyNotice
import it.felixvision.tv.data.m3u.M3uNoveltyReview
import it.felixvision.tv.data.sources.Source
import it.felixvision.tv.data.sources.SourceType
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Pannello "Storico delle date" nella pagina Liste M3U: si vede solo quando c'è
 * qualcosa da chiedere, spiega l'effetto della conferma e porta alla conferma
 * l'impronta del contenuto esaminato.
 *
 * Un solo `setContent` per test, valori dimostrativi, nessun server.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class M3uNoveltyPanelScreenTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val m3uSource = Source(
        id = "s2",
        type = SourceType.M3U,
        label = "M1",
        m3uUrl = "http://server.esempio:8080/lista.m3u8",
    )

    private fun review(notice: M3uNoveltyNotice) = M3uNoveltyReview(
        notice = notice,
        known = 10,
        total = 4,
        unseen = 1,
        missing = 8,
        entering = 1,
        fingerprint = "abc123",
        futureDates = 2,
        full = false,
    )

    private fun row(notice: M3uNoveltyNotice) = M3uNoveltyPanel.row(
        sourceId = m3uSource.id,
        label = m3uSource.label,
        name = "lista",
        review = review(notice),
    )!!

    @Test
    fun `senza problemi la pagina non mostra il pannello`() {
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    noveltyRows = emptyList(),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_novelty_title").assertDoesNotExist()
    }

    @Test
    fun `la conferma porta l'impronta del contenuto esaminato`() {
        var confirmed: Pair<String, String>? = null
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    noveltyRows = listOf(row(M3uNoveltyNotice.REDUCTION_CONFIRMATION)),
                    onConfirmNovelty = { sourceId, fingerprint -> confirmed = sourceId to fingerprint },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_novelty_title").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_novelty_name_s2").assertTextEquals("M1 · lista")
        rule.onNodeWithTag("settings_m3u_novelty_preview_s2").assertIsDisplayed()

        rule.onNodeWithTag("settings_m3u_novelty_confirm_s2")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertEquals("s2" to "abc123", confirmed)
    }

    @Test
    fun `l'orologio indietro offre solo il riallineamento`() {
        var aligned: String? = null
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    noveltyRows = listOf(row(M3uNoveltyNotice.CLOCK_BEHIND)),
                    onAlignNoveltyClock = { sourceId -> aligned = sourceId },
                )
            }
        }
        rule.waitForIdle()

        // Nessun pulsante di conferma: le date non si toccano.
        rule.onNodeWithTag("settings_m3u_novelty_confirm_s2").assertDoesNotExist()
        rule.onNodeWithTag("settings_m3u_novelty_secondary_s2")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("s2", aligned)
    }

    @Test
    fun `il messaggio dell'ultima azione resta visibile`() {
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    noveltyRows = listOf(row(M3uNoveltyNotice.FIRST_READ_CONFIRMATION)),
                    noveltyMessage = "Fatto: lo storico è aggiornato, nessuna voce entra in Novità.",
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_novelty_message").assertIsDisplayed()
    }

    @Test
    fun `una riga senza impronta non mostra la conferma`() {
        val row = M3uNoveltyPanel.row(
            sourceId = m3uSource.id,
            label = m3uSource.label,
            name = "lista",
            review = review(M3uNoveltyNotice.FULL),
        )!!

        assertNull(row.confirmLabel)
    }
}
