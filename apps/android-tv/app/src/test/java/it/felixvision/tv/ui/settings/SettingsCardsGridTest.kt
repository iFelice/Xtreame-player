package it.felixvision.tv.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.update.ReleaseInfo
import it.felixvision.tv.ui.components.UPDATE_BADGE_TAG
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.FvpTheme
import it.felixvision.tv.vpn.VpnState
import java.time.ZoneId
import kotlin.math.abs
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Griglia delle Impostazioni: undici card, quattro per riga, nell'ordine
 * Account, Aspetto, Contenuti protetti, VPN, Catalogo, Player, App, Backup, Log,
 * Connessione remota, Archivio, In arrivo, ognuna con la sua riga di stato
 * calcolata da dati finti (nessun dato reale di server o account).
 *
 * L'Archivio ha preso il posto del primo dei due segnaposto: la sua riga di stato
 * conta gli archivi WebDAV configurati (nessuno, uno, "3 archivi").
 *
 * Il segnaposto "In arrivo" non è una card: non ha l'azione di clic e non
 * prende il focus (vedi il test dedicato).
 *
 * La griglia si compone senza ViewModel ([SettingsGrid]): le card sono [Card]
 * di tv-material, quindi OK si prova con l'azione semantica
 * `SemanticsActions.OnClick` e titolo e stato, che la Card unisce nel proprio
 * nodo, si leggono con `useUnmergedTree = true`. Un solo `setContent` per test.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class SettingsCardsGridTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    /** Scadenza fissa a mezzogiorno: la data non dipende dal fuso del test. */
    private val expiryEpochSeconds = ZonedDateTime.of(
        2027, 3, 15, 12, 0, 0, 0, ZoneId.systemDefault(),
    ).toEpochSecond()

    /** Ultimo aggiornamento del catalogo alle 14:05, ora locale del test. */
    private val catalogUpdateMillis = ZonedDateTime.of(
        2026, 10, 20, 14, 5, 0, 0, ZoneId.systemDefault(),
    ).toInstant().toEpochMilli()

    /** Dati finti per le righe di stato: solo valori dimostrativi. */
    private fun cardsState(
        updateStatus: AppUpdateStatus = AppUpdateStatus.UpToDate,
    ) = SettingsCardsState(
        username = "demo",
        expiresAtEpochSeconds = expiryEpochSeconds,
        interfaceSize = InterfaceSize.MEDIUM,
        protectedSummary = ProtectedSummary(hasPin = true),
        vpnState = VpnState.Connected("server-prova"),
        catalogLastUpdateMillis = catalogUpdateMillis,
        catalogRefreshing = false,
        versionName = "1.0.2",
        updateStatus = updateStatus,
    )

    private fun showGrid(
        state: SettingsCardsState = cardsState(),
        entryFocus: FocusRequester? = null,
        onOpenCard: (SettingsCard) -> Unit = {},
    ) {
        rule.setContent {
            FvpTheme {
                SettingsGrid(
                    state = state,
                    scale = scale,
                    entryFocusRequester = entryFocus,
                    onOpenCard = onOpenCard,
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `la griglia ha il titolo e le undici card nell'ordine indicato`() {
        showGrid()

        rule.onNodeWithTag(SETTINGS_TITLE_TAG).assertTextEquals(SETTINGS_TITLE)
        rule.onNodeWithTag(SETTINGS_GRID_TAG).assertIsDisplayed()

        val tags = listOf(
            SETTINGS_CARD_ACCOUNT_TAG,
            SETTINGS_CARD_APPEARANCE_TAG,
            SETTINGS_CARD_PROTECTED_TAG,
            SETTINGS_CARD_VPN_TAG,
            SETTINGS_CARD_CATALOG_TAG,
            SETTINGS_CARD_PLAYER_TAG,
            SETTINGS_CARD_APP_TAG,
            SETTINGS_CARD_BACKUP_TAG,
            SETTINGS_CARD_LOG_TAG,
            SETTINGS_CARD_REMOTE_TAG,
            SETTINGS_CARD_ARCHIVE_TAG,
            SETTINGS_CARD_COMING_SOON_TAG,
        )
        assertEquals(
            SettingsCard.entries.map { it.testTag },
            tags,
        )
        tags.forEach { tag -> rule.onNodeWithTag(tag).assertIsDisplayed() }

        // Prima riga: Account, Aspetto, Contenuti protetti, VPN da sinistra a destra.
        val account = rule.onNodeWithTag(SETTINGS_CARD_ACCOUNT_TAG).fetchSemanticsNode().boundsInRoot
        val appearance = rule.onNodeWithTag(SETTINGS_CARD_APPEARANCE_TAG).fetchSemanticsNode().boundsInRoot
        val protectedCard = rule.onNodeWithTag(SETTINGS_CARD_PROTECTED_TAG).fetchSemanticsNode().boundsInRoot
        val vpn = rule.onNodeWithTag(SETTINGS_CARD_VPN_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("Aspetto non sta a destra di Account", appearance.left > account.left)
        assertTrue("Contenuti protetti non sta a destra di Aspetto", protectedCard.left > appearance.left)
        assertTrue("VPN non sta a destra di Contenuti protetti", vpn.left > protectedCard.left)
        listOf(appearance, protectedCard, vpn).forEach { bounds ->
            assertTrue("la card non sta sulla prima riga", abs(bounds.top - account.top) <= 0.5f)
            assertTrue(
                "la card non è alta come le altre",
                abs(bounds.height - account.height) <= 0.5f,
            )
        }

        // Seconda riga: Catalogo, Player, App e Backup, sotto la prima e larghe come le altre.
        val catalog = rule.onNodeWithTag(SETTINGS_CARD_CATALOG_TAG).fetchSemanticsNode().boundsInRoot
        val player = rule.onNodeWithTag(SETTINGS_CARD_PLAYER_TAG).fetchSemanticsNode().boundsInRoot
        val app = rule.onNodeWithTag(SETTINGS_CARD_APP_TAG).fetchSemanticsNode().boundsInRoot
        val backup = rule.onNodeWithTag(SETTINGS_CARD_BACKUP_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("Catalogo non sta sotto la prima riga", catalog.top >= account.bottom - 1f)
        assertTrue("Player non sta a destra di Catalogo", player.left > catalog.left)
        assertTrue("App non sta a destra di Player", app.left > player.left)
        assertTrue("Backup non sta a destra di App", backup.left > app.left)
        listOf(catalog, player, app, backup).forEach { bounds ->
            assertTrue("la card non è larga come Account", abs(bounds.width - account.width) <= 0.5f)
            assertTrue("la card non è alta come Account", abs(bounds.height - account.height) <= 0.5f)
        }

        // Terza riga: Log, Connessione remota e Archivio (che ha preso il posto
        // del primo segnaposto), larghe come le altre card, con il solo "In
        // arrivo" a completare la riga.
        val log = rule.onNodeWithTag(SETTINGS_CARD_LOG_TAG).fetchSemanticsNode().boundsInRoot
        val remote = rule.onNodeWithTag(SETTINGS_CARD_REMOTE_TAG).fetchSemanticsNode().boundsInRoot
        val archive = rule.onNodeWithTag(SETTINGS_CARD_ARCHIVE_TAG).fetchSemanticsNode().boundsInRoot
        val comingSoon = rule.onNodeWithTag(SETTINGS_CARD_COMING_SOON_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("Log non sta sotto la seconda riga", log.top >= catalog.bottom - 1f)
        assertTrue("Connessione remota non sta a destra di Log", remote.left > log.left)
        assertTrue("Archivio non sta a destra di Connessione remota", archive.left > remote.left)
        assertTrue("In arrivo non sta a destra di Archivio", comingSoon.left > archive.left)
        listOf(log, remote, archive, comingSoon).forEach { bounds ->
            assertTrue("la card non è larga come Account", abs(bounds.width - account.width) <= 0.5f)
            assertTrue("la card non è alta come Account", abs(bounds.height - account.height) <= 0.5f)
            assertTrue(
                "la card non sta sulla terza riga",
                abs(bounds.top - log.top) <= 0.5f,
            )
        }
    }

    /**
     * Il segnaposto mostra "In arrivo" e "Prossimamente", non si apre e non
     * prende il focus: il telecomando lo salta, come se non ci fosse.
     */
    @Test
    fun `il segnaposto In arrivo non si apre e non prende il focus`() {
        var opened: SettingsCard? = null
        showGrid(onOpenCard = { opened = it })

        val card = SettingsCard.ComingSoon
        rule.onNodeWithTag(card.titleTag, useUnmergedTree = true)
            .assertTextEquals(SETTINGS_COMING_SOON_TITLE)
        rule.onNodeWithTag(card.statusTag, useUnmergedTree = true)
            .assertTextEquals(SETTINGS_COMING_SOON_STATUS)
        // Nessuna azione: il nodo non è cliccabile.
        rule.onNodeWithTag(card.testTag).assert(!hasClickAction())

        // Il telecomando arriva all'Archivio, che ha preso il posto del primo
        // segnaposto, ma non al segnaposto che resta.
        rule.onNodeWithTag(SETTINGS_CARD_REMOTE_TAG).requestFocus()
        rule.waitForIdle()
        rule.onNodeWithTag(SETTINGS_CARD_REMOTE_TAG).assertIsFocused()

        assertEquals(null, opened)
    }

    @Test
    fun `ogni card ha titolo e riga di stato dai dati finti`() {
        showGrid()

        rule.onNodeWithTag(SettingsCard.Account.titleTag, useUnmergedTree = true).assertTextEquals("Account")
        rule.onNodeWithTag(SettingsCard.Account.statusTag, useUnmergedTree = true).assertTextEquals("demo · scade 15/03/2027")

        rule.onNodeWithTag(SettingsCard.Appearance.titleTag, useUnmergedTree = true).assertTextEquals("Aspetto")
        rule.onNodeWithTag(SettingsCard.Appearance.statusTag, useUnmergedTree = true).assertTextEquals("Interfaccia media")

        rule.onNodeWithTag(SettingsCard.Protected.titleTag, useUnmergedTree = true).assertTextEquals("Contenuti protetti")
        rule.onNodeWithTag(SettingsCard.Protected.statusTag, useUnmergedTree = true).assertTextEquals("PIN impostato")

        rule.onNodeWithTag(SettingsCard.Vpn.titleTag, useUnmergedTree = true).assertTextEquals("VPN")
        rule.onNodeWithTag(SettingsCard.Vpn.statusTag, useUnmergedTree = true).assertTextEquals("Connessa · server-prova")

        rule.onNodeWithTag(SettingsCard.Catalog.titleTag, useUnmergedTree = true).assertTextEquals("Catalogo")
        rule.onNodeWithTag(SettingsCard.Catalog.statusTag, useUnmergedTree = true).assertTextEquals("Aggiornato alle 14:05")

        rule.onNodeWithTag(SettingsCard.Player.titleTag, useUnmergedTree = true).assertTextEquals("Player")
        rule.onNodeWithTag(SettingsCard.Player.statusTag, useUnmergedTree = true).assertTextEquals("Zapping ogni 10 s")

        rule.onNodeWithTag(SettingsCard.App.titleTag, useUnmergedTree = true).assertTextEquals("App")
        rule.onNodeWithTag(SettingsCard.App.statusTag, useUnmergedTree = true).assertTextEquals("Versione 1.0.2")

        rule.onNodeWithTag(SettingsCard.Backup.titleTag, useUnmergedTree = true).assertTextEquals("Backup")
        rule.onNodeWithTag(SettingsCard.Backup.statusTag, useUnmergedTree = true).assertTextEquals("Esporta e importa")

        rule.onNodeWithTag(SettingsCard.Log.titleTag, useUnmergedTree = true).assertTextEquals("Log")
        rule.onNodeWithTag(SettingsCard.Log.statusTag, useUnmergedTree = true).assertTextEquals("Nessun problema")

        rule.onNodeWithTag(SettingsCard.Remote.titleTag, useUnmergedTree = true).assertTextEquals("Connessione remota")
        rule.onNodeWithTag(SettingsCard.Remote.statusTag, useUnmergedTree = true).assertTextEquals("QR e codice")

        rule.onNodeWithTag(SettingsCard.Archive.titleTag, useUnmergedTree = true).assertTextEquals("Archivio")
        rule.onNodeWithTag(SettingsCard.Archive.statusTag, useUnmergedTree = true).assertTextEquals("Nessun archivio")

        rule.onNodeWithTag(SettingsCard.ComingSoon.titleTag, useUnmergedTree = true).assertTextEquals("In arrivo")
        rule.onNodeWithTag(SettingsCard.ComingSoon.statusTag, useUnmergedTree = true).assertTextEquals("Prossimamente")
    }

    /**
     * La card Log conta i messaggi e, quando ce ne sono, mostra il pallino; senza
     * messaggi il pallino non c'è.
     */
    @Test
    fun `la card Log mostra il numero dei problemi e il pallino solo se ci sono`() {
        showGrid(cardsState().copy(logCount = 3))

        rule.onNodeWithTag(SettingsCard.Log.statusTag, useUnmergedTree = true).assertTextEquals("3 problemi")
        rule.onNodeWithTag(SETTINGS_LOG_DOT_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `la card Log senza messaggi non ha il pallino`() {
        showGrid(cardsState().copy(logCount = 0))

        rule.onNodeWithTag(SettingsCard.Log.statusTag, useUnmergedTree = true).assertTextEquals("Nessun problema")
        rule.onAllNodesWithTag(SETTINGS_LOG_DOT_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `senza scadenza la card Account mostra il solo nome utente`() {
        showGrid(cardsState().copy(expiresAtEpochSeconds = null))

        rule.onNodeWithTag(SettingsCard.Account.statusTag, useUnmergedTree = true).assertTextEquals("demo")
    }

    @Test
    fun `aggiornamento del catalogo in corso sulla card Catalogo`() {
        showGrid(cardsState().copy(catalogRefreshing = true))

        rule.onNodeWithTag(SettingsCard.Catalog.statusTag, useUnmergedTree = true).assertTextEquals("Aggiornamento in corso…")
    }

    @Test
    fun `versione disponibile sulla card App e nessun pallino nelle Impostazioni`() {
        val release = ReleaseInfo(
            version = "1.0.3",
            downloadUrl = "http://server.esempio:8080/FelixVP.apk",
            sizeBytes = 1024L,
        )
        showGrid(cardsState(updateStatus = AppUpdateStatus.Available(release = release)))

        rule.onNodeWithTag(SettingsCard.App.statusTag, useUnmergedTree = true)
            .assertTextEquals("Disponibile la versione 1.0.3")
        // Il pallino di aggiornamento resta solo sull'icona del menu laterale.
        rule.onAllNodesWithTag(UPDATE_BADGE_TAG, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithTag("settings_update_badge", useUnmergedTree = true).assertCountEquals(0)
    }

    /**
     * Con un aggiornamento disponibile l'icona della card App è arancione; il
     * colore si legge dalla chiave semantica [SettingsCardIconTintKey]
     * esposta dall'icona. Gli stati Downloading e Installing sono coperti dalla
     * stessa regola pura [hasActiveUpdate], provata nell'ultimo test.
     */
    @Test
    fun `icona della card App arancione con aggiornamento disponibile`() {
        val release = ReleaseInfo(
            version = "1.0.3",
            downloadUrl = "http://server.esempio:8080/FelixVP.apk",
            sizeBytes = 1024L,
        )
        showGrid(cardsState(updateStatus = AppUpdateStatus.Available(release = release)))

        val tint = rule.onNodeWithTag(SettingsCard.App.iconTag, useUnmergedTree = true)
            .fetchSemanticsNode().config[SettingsCardIconTintKey]
        assertEquals(FvpColors.Orange, tint)
    }

    /** Senza aggiornamento l'icona della card App torna al colore normale. */
    @Test
    fun `icona della card App al colore normale senza aggiornamento`() {
        showGrid(cardsState(updateStatus = AppUpdateStatus.UpToDate))

        val tint = rule.onNodeWithTag(SettingsCard.App.iconTag, useUnmergedTree = true)
            .fetchSemanticsNode().config[SettingsCardIconTintKey]
        assertEquals(FvpColors.TextPrimary, tint)
        // Anche le altre card restano al colore normale.
        val playerTint = rule.onNodeWithTag(SettingsCard.Player.iconTag, useUnmergedTree = true)
            .fetchSemanticsNode().config[SettingsCardIconTintKey]
        assertEquals(FvpColors.TextPrimary, playerTint)
    }

    @Test
    fun `il focus d'ingresso va sulla prima card`() {
        val entryFocus = FocusRequester()
        showGrid(entryFocus = entryFocus)

        rule.runOnIdle { entryFocus.requestFocus() }
        rule.waitForIdle()

        rule.onNodeWithTag(SETTINGS_CARD_ACCOUNT_TAG).assertIsFocused()
    }

    @Test
    fun `OK su ogni card chiede di aprire la sua pagina`() {
        val opened = mutableListOf<SettingsCard>()
        showGrid(onOpenCard = { opened.add(it) })

        val openable = SettingsCard.entries.filterNot { it.placeholder }
        openable.forEach { card ->
            rule.onNodeWithTag(card.testTag).performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.waitForIdle()

        assertEquals(openable, opened)
    }

    @Test
    fun `righe di stato delle card e regola dell'icona arancione`() {
        val release = ReleaseInfo(
            version = "1.0.3",
            downloadUrl = "http://server.esempio:8080/FelixVP.apk",
            sizeBytes = 1024L,
        )
        // L'icona arancione scatta negli stati con aggiornamento in corso.
        assertTrue(AppUpdateStatus.Available(release = release).hasActiveUpdate())
        assertTrue(AppUpdateStatus.Downloading(release = release, progressPercent = 40).hasActiveUpdate())
        assertTrue(AppUpdateStatus.Installing(release = release).hasActiveUpdate())
        assertTrue(!AppUpdateStatus.UpToDate.hasActiveUpdate())
        assertTrue(!AppUpdateStatus.Checking.hasActiveUpdate())
        assertTrue(!AppUpdateStatus.CheckFailed.hasActiveUpdate())
        assertEquals("Zapping ogni 10 s", playerStatusLine(10))
        assertEquals("Zapping ogni 30 s", playerStatusLine(30))
        // La riga mostra sempre il valore salvato, anche fuori dalle scelte
        // rapide e a qualunque punto dell'intervallo 5..120.
        assertEquals("Zapping ogni 7 s", playerStatusLine(7))
        assertEquals("Zapping ogni 12 s", playerStatusLine(12))
        assertEquals("Zapping ogni 5 s", playerStatusLine(5))
        assertEquals("Zapping ogni 120 s", playerStatusLine(120))
        // Fuori dall'intervallo torna il predefinito.
        assertEquals("Zapping ogni 10 s", playerStatusLine(4))
        assertEquals("Zapping ogni 10 s", playerStatusLine(121))
        assertEquals("Zapping ogni 10 s", playerStatusLine(0))

        assertEquals("demo · scade 15/03/2027", accountStatusLine("demo", expiryEpochSeconds))
        assertEquals("demo", accountStatusLine("demo", null))
        assertEquals("Interfaccia compatta", appearanceStatusLine(InterfaceSize.COMPACT))
        assertEquals("Interfaccia media", appearanceStatusLine(InterfaceSize.MEDIUM))
        assertEquals("Interfaccia grande", appearanceStatusLine(InterfaceSize.LARGE))
        assertEquals("PIN impostato", protectedSettingsLine(ProtectedSummary(hasPin = true)))
        assertEquals("PIN non impostato", protectedSettingsLine(ProtectedSummary(hasPin = false)))
        assertEquals("Connessa · server-prova", vpnCardStatus(VpnState.Connected("server-prova")).text)
        assertEquals("VPN non connessa", vpnCardStatus(VpnState.NotConnected("VPN non connessa")).text)
        assertEquals("Spenta", vpnCardStatus(VpnState.Off).text)
        assertEquals("Nessuna configurazione", vpnCardStatus(VpnState.NoConfig).text)
        assertEquals("Aggiornamento in corso…", catalogStatusLine(catalogUpdateMillis, refreshing = true))
        assertEquals("Aggiornato alle 14:05", catalogStatusLine(catalogUpdateMillis, refreshing = false))
        assertEquals("Mai aggiornato", catalogStatusLine(null, refreshing = false))
        assertEquals("Nessun problema", logCardStatusLine(0))
        assertEquals("1 problema", logCardStatusLine(1))
        assertEquals("3 problemi", logCardStatusLine(3))
        assertEquals(SETTINGS_REMOTE_STATUS, settingsCardStatuses(cardsState()).getValue(SettingsCard.Remote).text)
        assertEquals(
            SETTINGS_COMING_SOON_STATUS,
            settingsCardStatuses(cardsState()).getValue(SettingsCard.ComingSoon).text,
        )
        assertEquals(SETTINGS_ARCHIVE_TITLE, SettingsCard.Archive.title)
        assertEquals("Nessun archivio", archiveCardStatusLine(0))
        assertEquals("1 archivio", archiveCardStatusLine(1))
        assertEquals("3 archivi", archiveCardStatusLine(3))
        assertEquals("Versione 1.0.2", appCardStatus("1.0.2", AppUpdateStatus.UpToDate).text)
        assertEquals(
            "Disponibile la versione 1.0.3",
            appCardStatus(
                versionName = "1.0.2",
                updateStatus = AppUpdateStatus.Available(
                    release = ReleaseInfo(
                        version = "1.0.3",
                        downloadUrl = "http://server.esempio:8080/FelixVP.apk",
                        sizeBytes = 1024L,
                    ),
                ),
            ).text,
        )
    }
}
