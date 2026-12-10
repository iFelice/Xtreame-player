package it.felixvision.tv.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.sources.Source
import it.felixvision.tv.data.sources.SourceType
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Riquadro delle **liste sparite dall'indice** nella pagina Liste M3U.
 *
 * Deve: comparire solo quando c'è qualcosa da confermare; dire **quale**
 * operazione riguarda (l'elenco delle liste, non lo storico delle date); portare
 * alla conferma l'impronta del contenuto esaminato; mostrare l'avviso quando
 * l'indice è sospettosamente corto.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class M3uRemovalPanelScreenTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val m3uSource = Source(
        id = "s2",
        type = SourceType.M3U,
        label = "M1",
        m3uUrl = "http://server.esempio:8080/buona.m3u8",
    )

    private fun row(suspect: Boolean = false) = M3uRemovalPanel.row(
        titles = listOf("lista2"),
        count = 1,
        proposedAt = "07/12 18:40",
        fingerprint = "impronta-123",
        suspect = suspect,
    )!!

    private fun page(
        removalRow: M3uRemovalRow?,
        removedNames: List<String> = emptyList(),
        notice: String? = null,
        onConfirm: (String) -> Unit = {},
        onRetry: () -> Unit = {},
        onDismiss: () -> Unit = {},
    ) {
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    removalRow = removalRow,
                    removedNames = removedNames,
                    removalNotice = notice,
                    onConfirmRemoval = onConfirm,
                    onRetryRemoval = onRetry,
                    onDismissRemoval = onDismiss,
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `senza proposte la pagina non mostra il riquadro`() {
        page(removalRow = null)

        rule.onNodeWithTag("settings_m3u_removal_card").assertDoesNotExist()
        rule.onNodeWithTag("settings_m3u_removed_title").assertDoesNotExist()
    }

    @Test
    fun `la conferma porta l'impronta del contenuto esaminato`() {
        var confirmed: String? = null
        page(removalRow = row(), onConfirm = { confirmed = it })

        rule.onNodeWithTag("settings_m3u_removal_card").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_status").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_confirm")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertEquals("impronta-123", confirmed)
    }

    @Test
    fun `l'annullamento non conferma niente`() {
        var dismissed = false
        var confirmed: String? = null
        page(
            removalRow = row(),
            onConfirm = { confirmed = it },
            onDismiss = { dismissed = true },
        )

        rule.onNodeWithTag("settings_m3u_removal_dismiss")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(null, confirmed)
    }

    @Test
    fun `il riquadro dice che riguarda l'elenco delle liste e non lo storico`() {
        page(removalRow = row())

        // "Storico delle date" è l'altra conferma: il riquadro deve dirlo, così
        // chi legge sa che sono due decisioni diverse.
        rule.onNodeWithTag("settings_m3u_removal_distinct_note").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_confirm_note").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_dismiss_note").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_proposed_at").assertIsDisplayed()
    }

    @Test
    fun `un indice sospettosamente corto lo dice`() {
        page(removalRow = row(suspect = true))

        rule.onNodeWithTag("settings_m3u_removal_caution").assertIsDisplayed()
    }

    @Test
    fun `senza sospetto non compare nessun avviso`() {
        page(removalRow = row(suspect = false))

        rule.onNodeWithTag("settings_m3u_removal_caution").assertDoesNotExist()
    }

    @Test
    fun `le liste uscite davvero dall'indice restano elencate senza interruttore`() {
        page(removalRow = null, removedNames = listOf("lista2"))

        rule.onNodeWithTag("settings_m3u_removed_title").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removed_note").assertIsDisplayed()
        // Nessuna riga che possa rimetterla nel catalogo con un tocco:
        // rientra solo se e quando l'indice la contiene di nuovo.
        rule.onNodeWithTag("settings_m3u_removal_confirm").assertDoesNotExist()
        rule.onNodeWithTag("settings_m3u_removed_name").assertTextEquals("lista2")
        rule.onNodeWithTag("settings_m3u_removed_title").assertTextEquals(M3uRemovalPanel.REMOVED_SECTION_TITLE)
    }

    @Test
    fun `una proposta non verificabile si vede ma non si conferma`() {
        var confirmed: String? = null
        val unverified = M3uRemovalPanel.row(
            titles = listOf("lista2"),
            count = 1,
            proposedAt = "07/12 18:40",
            fingerprint = "impronta-dei-dati-noti",
            unverified = true,
        )!!
        page(removalRow = unverified, onConfirm = { confirmed = it })

        rule.onNodeWithTag("settings_m3u_removal_card").assertIsDisplayed()
        // Il motivo per cui non si può confermare, scritto per esteso.
        rule.onNodeWithTag("settings_m3u_removal_unverified").assertIsDisplayed()
        // Il pulsante di conferma è spento: la semantica di click non c'è.
        rule.onNodeWithTag("settings_m3u_removal_confirm")
            .assertIsNotEnabled()
        // Il secondo pulsante resta, e toglie la segnalazione invece di confermare.
        rule.onNodeWithTag("settings_m3u_removal_dismiss").assertIsDisplayed()

        assertEquals("niente confermato", null, confirmed)
    }

    @Test
    fun `una conferma rifiutata per indice non rileggibile offre di riprovare`() {
        var retried = 0
        page(removalRow = row(), notice = M3uRemovalPanel.UNREADABLE, onRetry = { retried++ })

        rule.onNodeWithTag("settings_m3u_removal_notice")
            .assertTextContains(M3uRemovalPanel.UNREADABLE, substring = true)
        // Le liste restano: la proposta è ancora lì, con la sua conferma.
        rule.onNodeWithTag("settings_m3u_removal_card").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_confirm").assertIsEnabled()

        rule.onNodeWithTag("settings_m3u_removal_retry")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("il riprova rilegge l'indice", 1, retried)
    }

    @Test
    fun `il focus resta sul riquadro quando arriva un esito`() {
        // Dopo "Riprova" (o una conferma rifiutata) il riquadro cambia testo: il
        // focus non deve saltare via. Un pulsante che sparisce mentre è a fuoco
        // lo lascia al primo elemento del menu, e da lì non si raggiunge più il
        // riquadro senza riattraversare la pagina.
        var notice by mutableStateOf<String?>(M3uRemovalPanel.UNREADABLE)
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    removalRow = row(),
                    removalNotice = notice,
                    onConfirmRemoval = {},
                    onDismissRemoval = {},
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_removal_retry").requestFocus()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_m3u_removal_retry").assertIsFocused()

        // L'esito del "riprova" toglie il pulsante (non c'è più un motivo per
        // riprovare): il focus deve restare **dentro il riquadro**, non uscire.
        notice = M3uRemovalPanel.REVERIFIED
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_removal_retry").assertDoesNotExist()
        val focused = rule.onAllNodes(isFocused())
        assertTrue("qualcosa ha ancora il focus", focused.fetchSemanticsNodes().isNotEmpty())
        // E deve essere un comando del riquadro, non la voce del menu.
        rule.onNodeWithTag("settings_m3u_removal_confirm").assertIsFocused()
    }

    @Test
    fun `senza una conferma rifiutata il riprova non c'è`() {
        page(removalRow = row())

        rule.onNodeWithTag("settings_m3u_removal_retry").assertDoesNotExist()
    }

    @Test
    fun `una conferma rifiutata resta spiegata a schermo`() {
        page(
            removalRow = row(suspect = true),
            notice = M3uRemovalPanel.STALE,
        )

        rule.onNodeWithTag("settings_m3u_removal_notice").assertIsDisplayed()
    }

    @Test
    fun `la riga senza impronta non produce una proposta`() {
        assertEquals(
            null,
            M3uRemovalPanel.row(titles = emptyList(), count = 0, proposedAt = "", fingerprint = "x"),
        )
        assertEquals(
            null,
            M3uRemovalPanel.row(titles = listOf("lista2"), count = 1, proposedAt = "", fingerprint = null),
        )
    }
}
