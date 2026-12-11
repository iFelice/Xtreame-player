package it.felixvision.tv.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.sources.RemovalAction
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
        refusal: RemovalRefusal? = null,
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
                    removalRefusal = refusal,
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
        page(
            removalRow = row(),
            refusal = RemovalRefusal(
                RemovalAction.Stale.Reason.Unreadable,
                M3uRemovalPanel.UNREADABLE,
            ),
            onRetry = { retried++ },
        )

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
    fun `il riprova c'e anche quando la spiegazione porta il motivo tecnico`() {
        // Il caso riportato sull'AVD: dopo il rifiuto comparivano solo "Conferma"
        // e "Annulla", senza "Riprova". La pagina decideva confrontando il **testo**
        // con la costante; da quando la spiegazione aggiunge il motivo fra
        // parentesi l'uguaglianza era falsa e il pulsante non nasceva più.
        page(
            removalRow = row(),
            refusal = RemovalRefusal(
                RemovalAction.Stale.Reason.Unreadable,
                M3uRemovalPanel.UNREADABLE + " (Lista non raggiungibile)",
            ),
        )

        rule.onNodeWithTag("settings_m3u_removal_retry").assertIsDisplayed()
        rule.onNodeWithTag("settings_m3u_removal_notice")
            .assertTextContains("Lista non raggiungibile", substring = true)
    }

    @Test
    fun `il riprova non c'e per un rifiuto che rileggere non risolve`() {
        // Indice diverso o proposta superata: rileggere non cambierebbe niente,
        // quindi il comando sarebbe una promessa vuota.
        page(
            removalRow = row(),
            refusal = RemovalRefusal(RemovalAction.Stale.Reason.Changed, M3uRemovalPanel.STALE),
        )

        rule.onNodeWithTag("settings_m3u_removal_retry").assertDoesNotExist()
    }

    @Test
    fun `dopo un esito riuscito il riquadro resta e offre ancora la conferma`() {
        var message by mutableStateOf<String?>(null)
        // Il caso riportato: "Riprova" sparisce mentre è a fuoco. Qui si verifica
        // che il riquadro non si smonti (il focus è gestito nella pagina con un
        // FocusRequester, che in Robolectric non si può pilotare come col
        // telecomando): resta il testo dell'esito e il comando di conferma.
        // Il motivo viaggia con il testo: è quello che decide se "Riprova" c'è.
        var refusal by mutableStateOf<RemovalRefusal?>(
            RemovalRefusal(RemovalAction.Stale.Reason.Unreadable, M3uRemovalPanel.UNREADABLE),
        )
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    removalRow = row(),
                    removalRefusal = refusal,
                    removalMessage = message,
                    onConfirmRemoval = {},
                    onDismissRemoval = {},
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_removal_confirm").assertExists()
        rule.onNodeWithTag("settings_m3u_removal_retry").assertExists()

        // L'esito del "riprova" toglie il pulsante (non c'è più un motivo per
        // riprovare): il focus deve restare **dentro il riquadro**, non uscire.
        // L'esito del "riprova" è un successo: nessun rifiuto da mostrare, e il
        // testo dell'esito arriva dal messaggio, non dal rifiuto.
        refusal = null
        message = M3uRemovalPanel.REVERIFIED
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_removal_retry").assertDoesNotExist()
        // Il riquadro resta, con il suo comando di conferma disponibile.
        rule.onNodeWithTag("settings_m3u_removal_card").assertExists()
        rule.onNodeWithTag("settings_m3u_removal_confirm").assertExists().assertIsEnabled()
        rule.onNodeWithTag("settings_m3u_removal_message")
            .assertTextContains(M3uRemovalPanel.REVERIFIED, substring = true)
    }

    @Test
    fun `quando la rimozione si applica il riquadro sparisce e resta la pagina`() {
        // Il caso riportato: dopo una rimozione applicata il riquadro (con il suo
        // pulsante di conferma) sparisce, e il focus che era lì cade sulla voce
        // del menu Impostazioni. La pagina deve riprenderselo e rimetterlo su una
        // riga della lista.
        var row by mutableStateOf<M3uRemovalRow?>(row())
        rule.setContent {
            FvpTheme {
                M3uListsPage(
                    sources = listOf(m3uSource),
                    listsVisible = true,
                    scale = scale,
                    removalRow = row,
                    onConfirmRemoval = {},
                    onDismissRemoval = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_m3u_removal_confirm").assertExists()

        // Rimozione applicata: la proposta non c'è più.
        row = null
        rule.waitForIdle()

        rule.onNodeWithTag("settings_m3u_removal_card").assertDoesNotExist()
        // La pagina è ancora quella delle liste, con la sua riga raggiungibile:
        // il focus non è uscito dalla pagina.
        rule.onNodeWithTag("settings_m3u_row_${m3uSource.id}").assertExists()
        rule.onNodeWithTag("settings_m3u_toggle_${m3uSource.id}").assertExists()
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
            refusal = RemovalRefusal(RemovalAction.Stale.Reason.Changed, M3uRemovalPanel.STALE),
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
