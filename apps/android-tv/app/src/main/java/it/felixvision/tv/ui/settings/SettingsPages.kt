package it.felixvision.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import it.felixvision.tv.data.images.CacheCleanup
import it.felixvision.tv.data.log.IssueEntry
import it.felixvision.tv.data.log.IssueLog
import it.felixvision.tv.data.pairing.PairingPanelState
import it.felixvision.tv.data.playback.LiveStreamFormat
import it.felixvision.tv.player.ZappingSeconds
import it.felixvision.tv.ui.access.AccessViewModel
import it.felixvision.tv.ui.access.PairingPanel
import it.felixvision.tv.data.sources.SourceType
import it.felixvision.tv.data.sources.Sources
import it.felixvision.tv.ui.components.FvpCheckboxButton
import it.felixvision.tv.ui.components.FvpCompactButton
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.FvpStatusText
import it.felixvision.tv.ui.components.HeldOkKeyBlocker
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsBlockSpacing
import it.felixvision.tv.ui.theme.settingsRowSpacing
import it.felixvision.tv.ui.theme.settingsRowText
import it.felixvision.tv.ui.theme.settingsSectionPadding
import it.felixvision.tv.vpn.VpnState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import it.felixvision.tv.ui.components.fvpGlassPanel

/** Tag di test delle pagine delle Impostazioni. */
const val SETTINGS_PAGE_TITLE_TAG = "settings_page_title"
const val SETTINGS_PAGE_ACCOUNT_TAG = "settings_page_account"
const val SETTINGS_PAGE_APPEARANCE_TAG = "settings_page_appearance"
const val SETTINGS_PAGE_VPN_TAG = "settings_page_vpn"
const val SETTINGS_PAGE_CATALOG_TAG = "settings_page_catalog"
const val SETTINGS_PAGE_PLAYER_TAG = "settings_page_player"
const val SETTINGS_PAGE_APP_TAG = "settings_page_app"
const val SETTINGS_PAGE_BACKUP_TAG = "settings_page_backup"

/** Riquadro "Durata zapping" dentro la pagina Player. */
const val SETTINGS_PLAYER_SECTION_TAG = "settings_player_section"

/** Etichetta della riga di scelta della durata dello zapping. */
const val SETTINGS_ZAPPING_DURATION_LABEL = "Durata zapping"

/** Tag di test del pulsante di [seconds] nella pagina Player. */
fun zappingSecondsTag(seconds: Int): String = "settings_zapping_seconds_$seconds"

/** Tag di test del valore al centro della riga, del pulsante "−" e di quello "+". */
const val ZAPPING_VALUE_TAG = "settings_zapping_value"
const val ZAPPING_DECREASE_TAG = "settings_zapping_decrease"
const val ZAPPING_INCREASE_TAG = "settings_zapping_increase"

/** Testi dei due pulsanti che cambiano la durata di un secondo. */
const val ZAPPING_DECREASE_LABEL = "−"
const val ZAPPING_INCREASE_LABEL = "+"

/** Prefisso del pulsante della durata di zapping attiva. */
const val ZAPPING_ACTIVE_PREFIX = "✓ "

/** Valore al centro della riga: "12 s". */
fun zappingValueLabel(seconds: Int): String = "$seconds s"

/** Etichetta del pulsante: "<n> s", con "✓ " se è il valore attivo. */
fun zappingSecondsButtonLabel(seconds: Int, active: Int): String =
    if (seconds == active) "$ZAPPING_ACTIVE_PREFIX${seconds} s" else "${seconds} s"

/** Tag di test della riga "Formato live" dentro la pagina Player. */
const val SETTINGS_LIVE_FORMAT_SECTION_TAG = "settings_live_format_section"

/** Etichetta della riga di scelta del formato del flusso Live. */
const val SETTINGS_LIVE_FORMAT_LABEL = "Formato live"

/** Nota sotto le scelte: cosa cambia e quando si applica. */
const val SETTINGS_LIVE_FORMAT_HINT =
    "Automatico segue l'account. Cambia il formato solo se un canale non parte."

/** Tag di test del pulsante del formato [format] nella pagina Player. */
fun liveFormatTag(format: LiveStreamFormat): String = "settings_live_format_${format.storageKey}"

/** Etichetta del pulsante: "✓ " se è il formato attivo. */
fun liveFormatButtonLabel(format: LiveStreamFormat, active: LiveStreamFormat): String =
    if (format == active) "$ZAPPING_ACTIVE_PREFIX${format.label}" else format.label

/**
 * Tempi della ripetizione dei pulsanti "−" e "+" della pagina Player: con OK
 * tenuto premuto il valore comincia a scorrere dopo [START_DELAY_MILLIS] e poi
 * cambia di un secondo ogni [STEP_MILLIS], finché il tasto non si rilascia.
 *
 * [SYSTEM_REPEAT_COUNT] è il conteggio della prima ripetizione che il sistema
 * manda per un tasto tenuto premuto: da lì in poi il conto lo fa
 * [repeatStepCount] e le ripetizioni successive del sistema si ignorano.
 */
object ZappingRepeat {

    /** Attesa prima che il valore cominci a scorrere. */
    const val START_DELAY_MILLIS = 500L

    /** Intervallo tra due cambi durante la pressione prolungata. */
    const val STEP_MILLIS = 100L

    /** Conteggio della prima ripetizione del sistema: fa partire lo scorrimento. */
    const val SYSTEM_REPEAT_COUNT = 1

    /**
     * Vero se la pressione è durata abbastanza da valere la ripetizione,
     * quando il sistema non ha mandato ripetizioni: `eventTime − downTime`
     * almeno [START_DELAY_MILLIS].
     */
    fun heldLongEnough(eventTime: Long, downTime: Long): Boolean =
        eventTime - downTime >= START_DELAY_MILLIS
}

/** Riquadro Account dentro la pagina Account. */
const val SETTINGS_ACCOUNT_SECTION_TAG = "settings_account_section"

/** Riquadro "Sorgenti" dentro la pagina Account: elenco con l'interruttore. */
const val SETTINGS_SOURCES_SECTION_TAG = "settings_sources_section"

/** Testo dell'interruttore di una sorgente. */
const val SETTINGS_SOURCE_TOGGLE_LABEL = "Mostra"

/** Riga unica delle liste M3U nella pagina Account. */
const val SETTINGS_M3U_GROUP_TITLE = "Liste M3U"

/** Pulsante che apre la pagina con l'elenco delle liste. */
const val SETTINGS_M3U_OPEN_LABEL = "Apri"

/** Riquadro dell'abbinamento da remoto dentro la pagina Account. */
const val SETTINGS_PAIRING_SECTION_TAG = "settings_pairing_section"

/** Riga "Aggiorna catalogo" della pagina Catalogo. */
const val SETTINGS_CATALOG_REFRESH_ROW_TAG = "settings_catalog_refresh_row"

/** Tag di test del pulsante di aggiornamento del catalogo. */
const val SETTINGS_CATALOG_REFRESH_TAG = "settings_refresh"

/** Cache svuotabile della pagina Catalogo: testi e tag di test. */
const val SETTINGS_CACHE_TITLE = "Cache"
const val SETTINGS_CACHE_SIZE_LABEL = "Spazio occupato"
const val SETTINGS_CACHE_SECTION_TAG = "settings_cache_section"
const val SETTINGS_CACHE_SIZE_ROW_TAG = "settings_cache_size_row"
const val SETTINGS_CACHE_SIZE_TAG = "settings_cache_size"
const val SETTINGS_CACHE_CLEAR_LABEL = "Svuota cache"
const val SETTINGS_CACHE_CLEAR_TAG = "settings_cache_clear"
const val SETTINGS_CACHE_RESULT_TAG = "settings_cache_result"
const val SETTINGS_CACHE_NOTE = "Il catalogo salvato non viene cancellato; la cache EPG viene rimossa."

/** "<n> MB" occupati dalle cache, arrotondati al megabyte. */
fun cacheSizeLabel(bytes: Long): String = "${CacheCleanup.megabytes(bytes)} MB"

/** Messaggio dopo la pulizia: "Cache svuotata · liberati <n> MB". */
fun cacheClearedMessage(freedBytes: Long): String =
    "Cache svuotata · liberati ${CacheCleanup.megabytes(freedBytes)} MB"

/** Titolo di una pagina: "Impostazioni › Account". */
fun settingsPageTitle(card: SettingsCard): String = "$SETTINGS_TITLE › ${card.title}"

/**
 * Cornice di una pagina delle Impostazioni: occupa tutta l'area dei contenuti,
 * con il titolo "Impostazioni › <Nome>" e il contenuto che scorre in verticale.
 *
 * Nessuna riga chiede di essere portata in vista: le pagine con più pulsanti
 * lasciano al focus il compito di far scorrere il contenuto, così non ci sono
 * richieste di scorrimento concorrenti.
 */
@Composable
internal fun SettingsPage(
    card: SettingsCard,
    scale: UiScale,
    modifier: Modifier = Modifier,
    pageTag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = scale.dp(24f), vertical = scale.dp(16f))
            .testTag(pageTag),
        verticalArrangement = Arrangement.spacedBy(scale.settingsBlockSpacing),
    ) {
        Text(
            text = settingsPageTitle(card),
            color = FvpColors.TextPrimary,
            fontSize = scale.sp(22f),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(SETTINGS_PAGE_TITLE_TAG),
        )
        content()
    }
}

/**
 * Pagina "Impostazioni › Account": i dati dell'account che stavano nel riquadro
 * Account, le sorgenti (account Xtream e lista "Liste M3U") e l'uscita
 * dall'account, con la sua casella nella finestra di conferma.
 *
 * La configurazione da remoto ha una card sua ("Connessione remota"): qui non
 * c'è più il QR, così la pagina resta corta. Le righe d'errore delle liste non
 * si mostrano più in nessuna pagina: i problemi permanenti vanno nel Log.
 *
 * Il focus d'ingresso va su "Esci dall'account", l'unico pulsante sempre
 * presente nella pagina: chi la compone passa il [FocusRequester] ricordato in
 * [SettingsNavigation], altrimenti se ne usa uno locale.
 */
@Composable
internal fun SettingsAccountPage(
    state: SettingsUiState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onExitClicked: () -> Unit = {},
    entryFocusRequester: FocusRequester? = null,
    onSourceToggle: (String, Boolean) -> Unit = { _, _ -> },
    /** Interruttore generale della riga "Liste M3U". */
    onListsVisibleChange: (Boolean) -> Unit = {},
    /** Apre la pagina "Liste M3U" (elenco, "Mostra" per lista, riordino). */
    onOpenLists: () -> Unit = {},
) {
    val localExitFocus = remember { FocusRequester() }
    val exitFocus = entryFocusRequester ?: localExitFocus
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { exitFocus.requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Account,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_ACCOUNT_TAG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_ACCOUNT_SECTION_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SettingsCard.Account.title,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            SettingsRow(label = "Utente", value = state.username, scale = scale)
            SettingsRow(label = "Stato", value = state.status, scale = scale)
            SettingsRow(label = "Scadenza", value = formatExpiry(state.expiresAtEpochSeconds), scale = scale)
            SettingsRow(
                label = "Connessioni in uso (tutti i dispositivi)",
                value = formatConnections(state.activeConnections, state.maxConnections),
                scale = scale,
                rowTestTag = "settings_connections_row",
            )
            SettingsRow(
                label = "Server",
                value = state.serverLabel,
                scale = scale,
                rowTestTag = "settings_server_row",
            )
            // Uscita dall'account: ultimo elemento del riquadro, subito dopo la
            // riga "Server", allineata a sinistra come gli altri pulsanti.
            FvpSecondaryButton(
                text = SETTINGS_EXIT_LABEL,
                onClick = onExitClicked,
                scale = scale,
                modifier = Modifier
                    .padding(top = scale.settingsRowSpacing)
                    .focusRequester(exitFocus)
                    .testTag(SETTINGS_EXIT_TAG),
            )
        }

        // Sorgenti: una riga per ogni account Xtream e una sola riga per le
        // liste M3U. Le liste possono essere cento: l'elenco, l'interruttore di
        // ognuna e il riordino stanno nella pagina "Liste M3U", aperta con
        // "Apri". Nessun indirizzo di lista compare mai qui.
        if (state.sources.isNotEmpty()) {
            val sourceNames = Sources.displayNames(state.sources)
            val xtreamSources = state.sources.filter { it.type == SourceType.XTREAM }
            val lists = state.sources.filter { it.type == SourceType.M3U }
            // Archivi WebDAV: una riga ciascuno, con il loro interruttore
            // "Mostra". Non entrano nel catalogo: sono una sorgente a sé, che la
            // voce "Archivio" del menu legge direttamente.
            val archiveSources = state.sources.filter { it.type == SourceType.ARCHIVE }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fvpGlassPanel(scale, 14f)
                    .padding(scale.settingsSectionPadding)
                    .testTag(SETTINGS_SOURCES_SECTION_TAG),
                verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
            ) {
                Text(
                    text = "Sorgenti",
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(16f),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Gli account Xtream sono al massimo tre, le liste M3U non hanno limite. " +
                        "Disattivare una sorgente la toglie dal catalogo, senza cancellare i suoi dati. " +
                        "Gli archivi WebDAV si configurano in Impostazioni → Archivio.",
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                )
                // Account Xtream: nome visibile e interruttore "Mostra".
                xtreamSources.forEach { source ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_source_row_${source.label}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(scale.dp(2f))) {
                            Text(
                                text = sourceNames[source.id] ?: Sources.typeName(source.type),
                                color = FvpColors.TextPrimary,
                                fontSize = scale.settingsRowText,
                                modifier = Modifier.testTag("settings_source_title_${source.label}"),
                            )
                            Text(
                                text = Sources.statusLabel(source),
                                color = FvpColors.TextSecondary,
                                fontSize = scale.settingsRowText,
                            )
                        }
                        FvpCheckboxButton(
                            text = SETTINGS_SOURCE_TOGGLE_LABEL,
                            checked = source.enabled,
                            onCheckedChange = { enabled -> onSourceToggle(source.id, enabled) },
                            scale = scale,
                            modifier = Modifier.testTag("settings_source_toggle_${source.label}"),
                        )
                    }
                }
                // Archivi WebDAV: una riga per archivio, con il "Mostra". La
                // riga porta il nome dell'archivio, mai l'indirizzo.
                archiveSources.forEach { source ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_source_row_${source.label}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(scale.dp(2f))) {
                            Text(
                                text = sourceNames[source.id] ?: Sources.typeName(source.type),
                                color = FvpColors.TextPrimary,
                                fontSize = scale.settingsRowText,
                                modifier = Modifier.testTag("settings_source_title_${source.label}"),
                            )
                            Text(
                                text = Sources.statusLabel(source),
                                color = FvpColors.TextSecondary,
                                fontSize = scale.settingsRowText,
                            )
                        }
                        FvpCheckboxButton(
                            text = SETTINGS_SOURCE_TOGGLE_LABEL,
                            checked = source.enabled,
                            onCheckedChange = { enabled -> onSourceToggle(source.id, enabled) },
                            scale = scale,
                            modifier = Modifier.testTag("settings_source_toggle_${source.label}"),
                        )
                    }
                }
                // Liste M3U: una riga sola, con il "Mostra" di tutte e "Apri".
                if (lists.isNotEmpty()) {
                    val activeLists = lists.count { it.enabled }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_sources_m3u_row"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(scale.dp(2f))) {
                            Text(
                                text = SETTINGS_M3U_GROUP_TITLE,
                                color = FvpColors.TextPrimary,
                                fontSize = scale.settingsRowText,
                                modifier = Modifier.testTag("settings_sources_m3u_title"),
                            )
                            Text(
                                text = if (state.listsVisible) {
                                    "$activeLists attive su ${lists.size} liste"
                                } else {
                                    "Nascoste dal catalogo · $activeLists attive su ${lists.size} liste"
                                },
                                color = FvpColors.TextSecondary,
                                fontSize = scale.settingsRowText,
                                modifier = Modifier.testTag("settings_sources_m3u_status"),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
                            FvpCheckboxButton(
                                text = SETTINGS_SOURCE_TOGGLE_LABEL,
                                checked = state.listsVisible,
                                onCheckedChange = { visible -> onListsVisibleChange(visible) },
                                scale = scale,
                                modifier = Modifier.testTag("settings_sources_m3u_toggle"),
                            )
                            FvpSecondaryButton(
                                text = SETTINGS_M3U_OPEN_LABEL,
                                onClick = onOpenLists,
                                scale = scale,
                                modifier = Modifier.testTag("settings_sources_m3u_open"),
                            )
                        }
                    }
                }
            }
        }

        val accountReadAt = state.lastAccountReadMillis
        if (accountReadAt != null) {
            Text(
                text = if (state.isReadingAccount) {
                    "Aggiornamento dati account…"
                } else {
                    "Dati account aggiornati alle ${settingsClockText(accountReadAt)}"
                },
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
                modifier = Modifier.testTag("settings_account_read"),
            )
        } else if (state.isReadingAccount) {
            Text(
                text = "Aggiornamento dati account…",
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
            )
        }

        if (state.connectionsWarning) {
            Text(
                text = ConnectionsAdvisory.MESSAGE,
                color = FvpColors.Error,
                fontSize = scale.sp(14f),
                modifier = Modifier.testTag("settings_connections_warning"),
            )
        }

        state.message?.let { FvpStatusText(message = it, scale = scale) }
        state.error?.let {
            Text(text = it, color = FvpColors.Error, fontSize = scale.sp(14f))
        }

    }
}

/** Tag di test delle pagine Log e Connessione remota. */
const val SETTINGS_PAGE_LOG_TAG = "settings_page_log"
const val SETTINGS_PAGE_REMOTE_TAG = "settings_page_remote"

/** Riquadro con le righe del Log e riquadro della pagina "Connessione remota". */
const val SETTINGS_LOG_LIST_TAG = "settings_log_list"
const val SETTINGS_REMOTE_SECTION_TAG = "settings_remote_section"

/** "Svuota log" e, a Log vuoto, "Torna alle card". */
const val SETTINGS_LOG_CLEAR_LABEL = "Svuota log"
const val SETTINGS_LOG_BACK_LABEL = "Torna alle card"
const val SETTINGS_LOG_CLEAR_TAG = "settings_log_clear"
const val SETTINGS_LOG_BACK_TAG = "settings_log_back"

/** Testo della pagina Log quando non c'è niente da verificare. */
const val SETTINGS_LOG_EMPTY_TEXT = "Nessun messaggio da verificare."

/** Nota sotto le righe: cosa fa "Svuota log". */
const val SETTINGS_LOG_HINT =
    "Restano solo i problemi in corso. Svuotando il log, un problema non torna finché non rientra."

/** Tag di test della riga [index] del Log, dalla più vecchia. */
fun logRowTag(index: Int): String = "settings_log_row_$index"

/**
 * Pagina "Impostazioni › Log": le righe dei problemi permanenti, dalla più
 * vecchia, con data e ora ("23/11 18:42 — lista.m3u: non presente nell'indice").
 *
 * Con il Log vuoto resta un solo pulsante, "Torna alle card", così la pagina ha
 * sempre un elemento focalizzabile e il tasto Indietro non esce dalle
 * Impostazioni. Con il Log pieno il primo elemento è "Svuota log": i problemi in
 * corso non tornano finché non rientrano (se rientrano e si ripresentano, la
 * riga torna con data e ora nuove).
 */
@Composable
internal fun SettingsLogPage(
    entries: List<IssueEntry>,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onClear: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val clearFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val empty = entries.isEmpty()
    LaunchedEffect(empty) {
        withFrameNanos { }
        runCatching { (if (empty) backFocus else clearFocus).requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Log,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_LOG_TAG,
    ) {
        if (empty) {
            Text(
                text = SETTINGS_LOG_EMPTY_TEXT,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
            FvpSecondaryButton(
                text = SETTINGS_LOG_BACK_LABEL,
                onClick = onBack,
                scale = scale,
                modifier = Modifier
                    .focusRequester(backFocus)
                    .testTag(SETTINGS_LOG_BACK_TAG),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fvpGlassPanel(scale, 14f)
                    .padding(scale.settingsSectionPadding)
                    .testTag(SETTINGS_LOG_LIST_TAG),
                verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
            ) {
                entries.forEachIndexed { index, entry ->
                    Text(
                        text = IssueLog.line(entry),
                        color = FvpColors.TextPrimary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag(logRowTag(index)),
                    )
                }
            }
            Text(
                text = SETTINGS_LOG_HINT,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
            FvpSecondaryButton(
                text = SETTINGS_LOG_CLEAR_LABEL,
                onClick = onClear,
                scale = scale,
                modifier = Modifier
                    .focusRequester(clearFocus)
                    .testTag(SETTINGS_LOG_CLEAR_TAG),
            )
        }
    }
}

/**
 * Pagina "Impostazioni › Connessione remota": il pannello di abbinamento con il
 * QR e il PIN, spostato qui dal riquadro Account (che torna corto).
 *
 * "Mostra un nuovo codice" è sempre presente: è l'unico elemento focalizzabile
 * della pagina, quindi il focus non esce e il tasto Indietro resta alle
 * Impostazioni. Il pannello non ha un pulsante suo: l'azione è questa sola.
 */
@Composable
internal fun SettingsRemotePage(
    pairing: PairingPanelState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onRenewCode: () -> Unit = {},
    entryFocusRequester: FocusRequester? = null,
) {
    val localRenewFocus = remember { FocusRequester() }
    val renewFocus = entryFocusRequester ?: localRenewFocus
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { renewFocus.requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Remote,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_REMOTE_TAG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_REMOTE_SECTION_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.dp(6f)),
        ) {
            PairingPanel(
                state = pairing,
                scale = scale,
                modifier = Modifier.fillMaxWidth(),
                // Il pulsante è sotto il pannello, così riceve il focus d'ingresso.
                onRenewCode = null,
            )
            FvpSecondaryButton(
                text = SETTINGS_REMOTE_RENEW_LABEL,
                onClick = onRenewCode,
                scale = scale,
                modifier = Modifier
                    .focusRequester(renewFocus)
                    .testTag(SETTINGS_REMOTE_RENEW_TAG),
            )
        }
    }
}

/** Testo e tag dell'unico pulsante della pagina "Connessione remota". */
const val SETTINGS_REMOTE_RENEW_LABEL = "Mostra un nuovo codice"
const val SETTINGS_REMOTE_RENEW_TAG = "settings_remote_renew"

/**
 * Pagina "Impostazioni › Aspetto": la scelta della dimensione dell'interfaccia,
 * spostata qui dal riquadro Aspetto. La scelta si applica all'istante e il focus
 * resta sul pulsante premuto, così si può cambiare ancora.
 *
 * Il focus d'ingresso va sulla dimensione attiva, con i [FocusRequester]
 * ricordati qui: la pagina non ha bisogno di quello della navigazione, perché
 * il suo primo elemento focalizzabile è sempre un pulsante della riga.
 */
@Composable
internal fun SettingsAppearancePage(
    scale: UiScale,
    modifier: Modifier = Modifier,
    interfaceSize: InterfaceSize = InterfaceSize.COMPACT,
    onInterfaceSizeSelected: (InterfaceSize) -> Unit = {},
) {
    val sizeFocusRequesters = remember { InterfaceSize.entries.associateWith { FocusRequester() } }
    LaunchedEffect(Unit) {
        val initialSize = interfaceSize
        withFrameNanos { }
        runCatching { sizeFocusRequesters.getValue(initialSize).requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Appearance,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_APPEARANCE_TAG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_APPEARANCE_SECTION_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SETTINGS_APPEARANCE_TITLE,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = SETTINGS_INTERFACE_SIZE_LABEL,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(scale.dp(8f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InterfaceSize.entries.forEach { size ->
                    FvpCompactButton(
                        text = interfaceSizeButtonLabel(size = size, active = interfaceSize),
                        onClick = { onInterfaceSizeSelected(size) },
                        scale = scale,
                        modifier = Modifier
                            .focusRequester(sizeFocusRequesters.getValue(size))
                            .testTag(interfaceSizeTag(size)),
                    )
                }
            }
        }
    }
}

/**
 * Pagina "Impostazioni › Player": la durata dello zapping automatico, da
 * [ZappingSeconds.MIN] a [ZappingSeconds.MAX] secondi (predefinita
 * [ZappingSeconds.DEFAULT]).
 *
 * Al centro della riga c'è il valore attuale, a sinistra il pulsante "−" e a
 * destra il pulsante "+": ogni OK cambia di un secondo e, tenendo premuto OK su
 * uno dei due, dopo [ZappingRepeat.START_DELAY_MILLIS] il valore scorre di un
 * secondo ogni [ZappingRepeat.STEP_MILLIS] finché il tasto non si rilascia. Ai
 * limiti il pulsante corrispondente non ha effetto e appare disattivato, ma
 * resta raggiungibile con le frecce. Sotto restano le scelte rapide 5, 10, 15 e
 * 30 con il segno "✓" sul valore attivo (con un valore diverso nessuna ce l'ha).
 *
 * Ogni modifica va subito a [onZappingSecondsSelected], che la salva nelle
 * preferenze del player ([it.felixvision.tv.player.PlayerPreferences]): lo
 * zapping automatico la legge al suo avvio e la regola "salta i canali che non
 * partono in 5 s" resta invariata.
 *
 * Sotto c'è "Formato live": Automatico, MPEG-TS o HLS. Il formato scelto vale
 * per i canali aperti dopo (il player lo legge quando costruisce la sessione) e
 * non toglie il ripiego automatico sull'altro formato quando il flusso non
 * parte. La pagina resta predisposta per lingua audio e sottotitoli: niente
 * voci segnaposto.
 *
 * Il focus d'ingresso va su "+", il primo comando della riga del valore:
 * Indietro da lì torna alla griglia con il focus sulla card Player.
 */
@Composable
internal fun SettingsPlayerPage(
    scale: UiScale,
    modifier: Modifier = Modifier,
    zappingSeconds: Int = ZappingSeconds.DEFAULT,
    onZappingSecondsSelected: (Int) -> Unit = {},
    liveFormat: LiveStreamFormat = LiveStreamFormat.DEFAULT,
    onLiveFormatSelected: (LiveStreamFormat) -> Unit = {},
) {
    // Stato locale: la modifica si vede subito (valore e "✓") e resta salvata
    // nelle preferenze del player a ogni passo.
    var selected by remember { mutableStateOf(ZappingSeconds.normalize(zappingSeconds)) }
    var selectedFormat by remember { mutableStateOf(liveFormat) }
    val active = selected
    val plusFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { plusFocus.requestFocus() }
    }

    /** Applica [value] (già nell'intervallo) e lo salva. */
    fun applyValue(value: Int) {
        val next = ZappingSeconds.clamp(value)
        if (next == selected) return
        selected = next
        onZappingSecondsSelected(next)
    }

    SettingsPage(
        card = SettingsCard.Player,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_PLAYER_TAG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_PLAYER_SECTION_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SETTINGS_PLAYER_TITLE,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = SETTINGS_ZAPPING_DURATION_LABEL,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
            // Riga del valore: "−" a sinistra, valore al centro, "+" a destra.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
            ) {
                ZappingStepButton(
                    text = ZAPPING_DECREASE_LABEL,
                    enabled = active > ZappingSeconds.MIN,
                    repeatDirection = -1,
                    currentSeconds = { selected },
                    onValue = ::applyValue,
                    scale = scale,
                    modifier = Modifier.testTag(ZAPPING_DECREASE_TAG),
                )
                Text(
                    text = zappingValueLabel(active),
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(18f),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .testTag(ZAPPING_VALUE_TAG),
                )
                ZappingStepButton(
                    text = ZAPPING_INCREASE_LABEL,
                    enabled = active < ZappingSeconds.MAX,
                    repeatDirection = 1,
                    currentSeconds = { selected },
                    onValue = ::applyValue,
                    scale = scale,
                    modifier = Modifier
                        .focusRequester(plusFocus)
                        .testTag(ZAPPING_INCREASE_TAG),
                )
            }
            // Scelte rapide: il "✓" solo sul valore attivo, nessuna con un
            // valore scelto con "+" o "−" che non sia tra queste.
            Row(
                horizontalArrangement = Arrangement.spacedBy(scale.dp(8f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZappingSeconds.QUICK_CHOICES.forEach { seconds ->
                    FvpCompactButton(
                        text = zappingSecondsButtonLabel(seconds = seconds, active = active),
                        onClick = { applyValue(seconds) },
                        scale = scale,
                        modifier = Modifier.testTag(zappingSecondsTag(seconds)),
                    )
                }
            }

            // Formato del flusso Live: "Automatico" è la regola di sempre
            // (`.ts` quando l'account lo ammette), TS e HLS lo impongono solo
            // dove l'account dichiara quel formato. Il ripiego automatico
            // sull'altro formato dopo un errore resta comunque attivo.
            Text(
                text = SETTINGS_LIVE_FORMAT_LABEL,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(top = scale.dp(4f))
                    .testTag(SETTINGS_LIVE_FORMAT_SECTION_TAG),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(scale.dp(8f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveStreamFormat.entries.forEach { format ->
                    FvpCompactButton(
                        text = liveFormatButtonLabel(format = format, active = selectedFormat),
                        onClick = {
                            if (format != selectedFormat) {
                                selectedFormat = format
                                onLiveFormatSelected(format)
                            }
                        },
                        scale = scale,
                        modifier = Modifier.testTag(liveFormatTag(format)),
                    )
                }
            }
            Text(
                text = SETTINGS_LIVE_FORMAT_HINT,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
        }
    }
}

/**
 * Pulsante "−" o "+" della riga del valore: un OK cambia di un secondo,
 * tenendo premuto OK il valore scorre dopo [ZappingRepeat.START_DELAY_MILLIS] e
 * poi ogni [ZappingRepeat.STEP_MILLIS] finché il tasto non si rilascia.
 *
 * Il tasto si legge con `onPreviewKeyEvent` sul pulsante (il primo OK cambia il
 * valore subito, senza aspettare il rilascio) e ogni evento di OK viene
 * consumato, così i pulsanti tv-material non aggiungono un secondo cambio al
 * rilascio. Con [enabled] falso il pulsante resta focalizzabile ma i tasti OK
 * non fanno nulla: è "disattivato" pur restando raggiungibile con le frecce.
 *
 * @param repeatDirection +1 per "+", −1 per "−".
 * @param currentSeconds legge il valore corrente: la ripetizione parte sempre
 *   dall'ultimo valore mostrato, anche dopo le scelte rapide.
 */
@Composable
private fun ZappingStepButton(
    text: String,
    enabled: Boolean,
    repeatDirection: Int,
    currentSeconds: () -> Int,
    onValue: (Int) -> Unit,
    scale: UiScale,
    modifier: Modifier = Modifier,
) {
    val repeatScope = rememberCoroutineScope()
    var repeatJob by remember { mutableStateOf<Job?>(null) }
    // Con il tasto ancora giù e la pressione lunga, il rilascio non deve
    // aggiungere un ultimo cambiamento.
    var repeating by remember { mutableStateOf(false) }
    val currentDirection by rememberUpdatedState(repeatDirection)
    val currentOnValue by rememberUpdatedState(onValue)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentCurrentSeconds by rememberUpdatedState(currentSeconds)

    fun step() {
        currentOnValue(currentCurrentSeconds() + currentDirection)
    }

    fun startRepeat() {
        repeatJob?.cancel()
        repeating = true
        repeatJob = repeatScope.launch {
            // L'attesa parte da un frame, non dall'istante dell'evento: con
            // l'orologio dei test in mano (e con i frame che arrivano a scatti)
            // i passi cadono sui multipli esatti di START_DELAY + STEP.
            withFrameNanos { }
            delay(ZappingRepeat.START_DELAY_MILLIS)
            while (isActive) {
                step()
                delay(ZappingRepeat.STEP_MILLIS)
            }
        }
    }

    fun stopRepeat() {
        repeatJob?.cancel()
        repeatJob = null
        repeating = false
    }

    DisposableEffect(Unit) {
        onDispose { repeatJob?.cancel() }
    }

    FvpCompactButton(
        text = text,
        // Il clic semantico (e quindi l'accessibilità) fa lo stesso passo di un
        // OK: i tasti del telecomando arrivano già da onPreviewKeyEvent, che li
        // consuma prima del pulsante, quindi il passo non si somma mai.
        onClick = { if (currentEnabled) step() },
        scale = scale,
        enabled = enabled,
        modifier = modifier.onPreviewKeyEvent { event ->
            if (!HeldOkKeyBlocker.isOkKey(event.nativeKeyEvent.keyCode)) {
                return@onPreviewKeyEvent false
            }
            when (event.type) {
                KeyEventType.KeyDown -> {
                    // Tutte le pressioni di OK finiscono qui, ripetizioni
                    // comprese: nessuna arriva al pulsante tv-material.
                    if (!currentEnabled) return@onPreviewKeyEvent true
                    when (event.nativeKeyEvent.repeatCount) {
                        0 -> step()
                        ZappingRepeat.SYSTEM_REPEAT_COUNT -> startRepeat()
                    }
                    true
                }

                KeyEventType.KeyUp -> {
                    val wasRepeating = repeating
                    stopRepeat()
                    if (!currentEnabled || wasRepeating) return@onPreviewKeyEvent true
                    // Pressione tenuta oltre la soglia senza ripetizioni dal
                    // sistema: il rilascio vale come un cambio.
                    if (ZappingRepeat.heldLongEnough(event.nativeKeyEvent.eventTime, event.nativeKeyEvent.downTime)) {
                        step()
                    }
                    true
                }

                else -> false
            }
        },
    )
}

/**
 * Pagina "Impostazioni › VPN": il riquadro [VpnSettingsSection] invariato, con
 * lo stato del tunnel e i pulsanti Accendi/Spegni, Configura e Rimuovi. La
 * pagina di configurazione con il QR si apre da qui e resta quella di prima.
 *
 * Il focus d'ingresso va su "Configura"/"Cambia configurazione".
 */
@Composable
internal fun SettingsVpnPage(
    vpnState: VpnState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onVpnToggle: () -> Unit = {},
    onVpnConfigure: () -> Unit = {},
    onVpnRemove: () -> Unit = {},
    configureFocus: FocusRequester? = null,
    entryFocusRequester: FocusRequester? = null,
) {
    val localConfigureFocus = remember { FocusRequester() }
    val focus = configureFocus ?: localConfigureFocus
    // All'apertura della pagina il focus va su "Configura" (il primo elemento
    // focalizzabile), usando il requester ricordato dalla navigazione.
    val openFocus = entryFocusRequester ?: focus
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { openFocus.requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Vpn,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_VPN_TAG,
    ) {
        VpnSettingsSection(
            state = vpnState,
            scale = scale,
            onToggle = onVpnToggle,
            onConfigure = onVpnConfigure,
            onRemove = onVpnRemove,
            modifier = Modifier.fillMaxWidth(),
            configureFocus = focus,
            entryFocusRequester = entryFocusRequester,
        )
    }
}

/**
 * Pagina "Impostazioni › Catalogo": l'aggiornamento del catalogo che stava
 * nella schermata (finestra di avanzamento compresa, aperta da [SettingsScreen])
 * e la cache delle immagini, con lo spazio occupato e il pulsante che la svuota.
 *
 * Le cache svuotabili sono quella su disco di Coil (`cacheDir/fvp_images`),
 * quella in memoria dell'`ImageLoader`, i file di `cacheDir/updates` tranne l'APK
 * in uso e la cache EPG XMLTV/short EPG. Il catalogo salvato in `filesDir` non
 * si tocca.
 *
 * Il focus d'ingresso va su "Aggiorna catalogo".
 *
 * @param cacheBytes spazio occupato dalle cache svuotabili.
 * @param onClearCache svuota le cache e restituisce i byte liberati.
 */
@Composable
internal fun SettingsCatalogPage(
    state: SettingsUiState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    catalogRefreshing: Boolean = false,
    catalogLastUpdateMillis: Long? = null,
    onRefreshCatalog: () -> Unit = {},
    cacheBytes: Long = 0L,
    onClearCache: suspend () -> Long = { 0L },
    entryFocusRequester: FocusRequester? = null,
) {
    val localRefreshFocus = remember { FocusRequester() }
    // Il primo elemento focalizzabile è il pulsante di aggiornamento.
    val refreshFocus = entryFocusRequester ?: localRefreshFocus
    val scope = rememberCoroutineScope()
    var cacheMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { refreshFocus.requestFocus() }
    }

    SettingsPage(
        card = SettingsCard.Catalog,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_CATALOG_TAG,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(SETTINGS_CATALOG_REFRESH_ROW_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
        ) {
            FvpPrimaryButton(
                text = if (catalogRefreshing) "Aggiornamento…" else "Aggiorna catalogo",
                onClick = onRefreshCatalog,
                scale = scale,
                enabled = !catalogRefreshing,
                modifier = Modifier
                    .focusRequester(refreshFocus)
                    .testTag(SETTINGS_CATALOG_REFRESH_TAG),
            )
            val lastUpdate = catalogLastUpdateMillis ?: state.lastUpdateMillis
            Text(
                text = lastUpdate?.let { "Ultimo aggiornamento: ${settingsTimestampText(it)}" }
                    ?: CATALOG_STATUS_NEVER,
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_CACHE_SECTION_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SETTINGS_CACHE_TITLE,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            SettingsRow(
                label = SETTINGS_CACHE_SIZE_LABEL,
                value = cacheSizeLabel(cacheBytes),
                scale = scale,
                rowTestTag = SETTINGS_CACHE_SIZE_ROW_TAG,
                valueTestTag = SETTINGS_CACHE_SIZE_TAG,
            )
            FvpSecondaryButton(
                text = SETTINGS_CACHE_CLEAR_LABEL,
                onClick = {
                    scope.launch {
                        cacheMessage = cacheClearedMessage(onClearCache())
                    }
                },
                scale = scale,
                modifier = Modifier.testTag(SETTINGS_CACHE_CLEAR_TAG),
            )
            cacheMessage?.let { message ->
                Text(
                    text = message,
                    color = FvpColors.Green,
                    fontSize = scale.settingsRowText,
                    modifier = Modifier.testTag(SETTINGS_CACHE_RESULT_TAG),
                )
            }
            Text(
                text = SETTINGS_CACHE_NOTE,
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
        }
    }
}

/**
 * Pagina "Impostazioni › App": versione installata, stato del controllo
 * aggiornamenti e pulsante "Aggiorna", spostati qui dal riquadro App.
 *
 * La pagina ha sempre un pulsante compatto focalizzabile, anche quando l'app è
 * aggiornata: "Aggiorna" se c'è una versione nuova, altrimenti "Controlla
 * aggiornamenti", che rilancia lo stesso controllo manuale del ViewModel. Senza
 * questo pulsante la pagina aggiornata restava senza elementi focalizzabili: il
 * focus usciva dalla pagina e il tasto Indietro non arrivava più al contenitore
 * delle Impostazioni, che tornava al menu laterale invece che alla griglia.
 *
 * Il focus d'ingresso va sul pulsante; lo stesso pulsante riprende il focus se
 * uno scaricamento annullato riporta lo stato su "Disponibile la versione <y>",
 * e quando il controllo manuale passa da "Controllo aggiornamenti…" a un esito.
 */
@Composable
internal fun SettingsAppPage(
    state: SettingsUiState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onUpdateClicked: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    entryFocusRequester: FocusRequester? = null,
) {
    val updateButtonFocus = remember { FocusRequester() }
    var wasDownloading by remember { mutableStateOf(false) }
    var wasChecking by remember { mutableStateOf(false) }
    val isDownloadingNow = state.updateStatus is AppUpdateStatus.Downloading
    val isCheckingNow = state.updateStatus is AppUpdateStatus.Checking

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { updateButtonFocus.requestFocus() }
    }
    LaunchedEffect(isDownloadingNow, state.updateStatus) {
        if (wasDownloading && state.updateStatus is AppUpdateStatus.Available) {
            withFrameNanos { }
            runCatching { updateButtonFocus.requestFocus() }
        }
        wasDownloading = isDownloadingNow
    }
    // Al termine di un controllo manuale il pulsante è cambiato (da "Aggiorna"
    // a "Controlla aggiornamenti" o viceversa): il focus ci torna sopra. Vale
    // solo se il focus era già nella pagina (lo stato ha un elemento
    // focalizzabile), così l'apertura resta gestita dal focus d'ingresso.
    LaunchedEffect(isCheckingNow, state.updateStatus) {
        if (wasChecking && !isCheckingNow) {
            withFrameNanos { }
            runCatching { updateButtonFocus.requestFocus() }
        }
        wasChecking = isCheckingNow
    }

    SettingsPage(
        card = SettingsCard.App,
        scale = scale,
        modifier = modifier,
        pageTag = SETTINGS_PAGE_APP_TAG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag("settings_app_section"),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SettingsCard.App.title,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_version_row"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Versione",
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(4f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.versionName,
                        color = FvpColors.TextPrimary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag("settings_version_name"),
                    )
                    Text(
                        text = "(${state.versionCode})",
                        color = FvpColors.TextSecondary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag("settings_version_code"),
                    )
                }
            }

            when (val update = state.updateStatus) {
                AppUpdateStatus.Checking -> UpdateStatusText(
                    text = UPDATE_STATUS_CHECKING,
                    color = FvpColors.TextSecondary,
                    scale = scale,
                )

                AppUpdateStatus.UpToDate -> UpdateStatusText(
                    text = UPDATE_STATUS_UP_TO_DATE,
                    color = FvpColors.TextSecondary,
                    scale = scale,
                )

                AppUpdateStatus.CheckFailed -> UpdateStatusText(
                    text = UPDATE_STATUS_ERROR,
                    color = FvpColors.Error,
                    scale = scale,
                )

                is AppUpdateStatus.Available -> {
                    Text(
                        text = updateAvailableLabel(update.release.version),
                        color = FvpColors.Green,
                        fontSize = scale.settingsRowText,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag(SETTINGS_UPDATE_STATUS_TAG),
                    )
                    update.noticeMessage?.let { notice ->
                        Text(
                            text = notice,
                            color = FvpColors.TextSecondary,
                            fontSize = scale.settingsRowText,
                            modifier = Modifier.testTag("settings_update_notice"),
                        )
                    }
                    update.errorMessage?.let { err ->
                        Text(
                            text = err,
                            color = FvpColors.Error,
                            fontSize = scale.settingsRowText,
                            modifier = Modifier.testTag("settings_update_error"),
                        )
                    }
                }

                is AppUpdateStatus.Downloading -> {
                    val clampedPercent = update.progressPercent.coerceIn(0, 100)
                    Text(
                        text = "Scaricamento aggiornamento… $clampedPercent%",
                        color = FvpColors.TextPrimary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag(SETTINGS_UPDATE_STATUS_TAG),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(scale.dp(6f))
                            .clip(RoundedCornerShape(scale.dp(3f)))
                            .background(FvpColors.SurfaceElevated)
                            .testTag("settings_update_progress_bar"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(clampedPercent / 100f)
                                .fillMaxHeight()
                                .background(FvpColors.Green),
                        )
                    }
                    Text(
                        text = "Premi Indietro per annullare lo scaricamento.",
                        color = FvpColors.TextSecondary,
                        fontSize = scale.sp(12f),
                    )
                }

                is AppUpdateStatus.Installing -> {
                    Text(
                        text = "Installazione aggiornamento…",
                        color = FvpColors.TextPrimary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag(SETTINGS_UPDATE_STATUS_TAG),
                    )
                }
            }

            // Il pulsante c'è sempre: "Aggiorna" con una versione disponibile,
            // altrimenti "Controlla aggiornamenti" (nuovo controllo manuale).
            // Anche a controllo in corso resta, così la pagina ha sempre un
            // elemento focalizzabile e il tasto Indietro resta alle Impostazioni.
            UpdateButton(
                label = updateButtonLabel(state.updateStatus),
                enabled = when (state.updateStatus) {
                    is AppUpdateStatus.Downloading, is AppUpdateStatus.Installing -> false
                    else -> true
                },
                updateButtonFocus = updateButtonFocus,
                // Il pulsante è il primo elemento focalizzabile della pagina:
                // riceve il focus d'ingresso ricordato dalla navigazione.
                entryFocusRequester = entryFocusRequester,
                onClick = {
                    if (state.updateStatus is AppUpdateStatus.Available) {
                        onUpdateClicked()
                    } else {
                        onCheckForUpdates()
                    }
                },
                scale = scale,
            )
        }
    }
}

/**
 * Etichetta del pulsante della pagina App per lo stato [status]: "Aggiorna" con
 * una versione disponibile (e durante scaricamento e installazione, quando il
 * pulsante è disattivato), "Controlla aggiornamenti" in tutti gli altri casi.
 */
internal fun updateButtonLabel(status: AppUpdateStatus): String = when (status) {
    is AppUpdateStatus.Available,
    is AppUpdateStatus.Downloading,
    is AppUpdateStatus.Installing,
    -> SETTINGS_UPDATE_BUTTON_LABEL

    else -> SETTINGS_CHECK_UPDATES_BUTTON_LABEL
}

/** Riga di stato del controllo aggiornamenti. */
@Composable
private fun UpdateStatusText(
    text: String,
    color: Color,
    scale: UiScale,
) {
    Text(
        text = text,
        color = color,
        fontSize = scale.settingsRowText,
        modifier = Modifier.testTag(SETTINGS_UPDATE_STATUS_TAG),
    )
}

/**
 * Unico pulsante della pagina App: "Aggiorna" con una versione disponibile,
 * "Controlla aggiornamenti" altrimenti. È disattivato solo mentre scarica o
 * installa, quando il tasto Indietro appartiene allo scaricamento.
 */
@Composable
private fun UpdateButton(
    label: String,
    enabled: Boolean,
    updateButtonFocus: FocusRequester,
    onClick: () -> Unit,
    scale: UiScale,
    entryFocusRequester: FocusRequester? = null,
) {
    FvpCompactButton(
        text = label,
        onClick = onClick,
        scale = scale,
        enabled = enabled,
        modifier = Modifier
            .padding(top = scale.settingsRowSpacing)
            .focusRequester(updateButtonFocus)
            .then(
                if (entryFocusRequester != null) {
                    Modifier.focusRequester(entryFocusRequester)
                } else {
                    Modifier
                },
            )
            .testTag(SETTINGS_UPDATE_BUTTON_TAG),
    )
}

/** Riga etichetta/valore dei riquadri delle pagine. */
@Composable
internal fun SettingsRow(
    label: String,
    value: String,
    scale: UiScale,
    rowTestTag: String? = null,
    valueTestTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (rowTestTag != null) Modifier.testTag(rowTestTag) else Modifier),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = FvpColors.TextSecondary, fontSize = scale.settingsRowText)
        Text(
            text = value,
            color = FvpColors.TextPrimary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.then(
                if (valueTestTag != null) Modifier.testTag(valueTestTag) else Modifier,
            ),
        )
    }
}

/** Scadenza dell'account con i giorni rimanenti, come nella schermata di prima. */
internal fun formatExpiry(epochSeconds: Long?): String {
    if (epochSeconds == null || epochSeconds <= 0L) return "Nessuna scadenza indicata"
    val date = AccessViewModel.formatDate(epochSeconds) ?: return "Nessuna scadenza indicata"
    val days = AccessViewModel.daysRemaining(epochSeconds)
    return when {
        days == null -> date
        days < 0L -> "$date (scaduto)"
        days == 0L -> "$date (oggi)"
        else -> "$date (${days} giorni)"
    }
}

/** Connessioni in uso dichiarate dal server. */
internal fun formatConnections(active: Int?, max: Int?): String = when {
    active != null && max != null -> "$active di $max"
    max != null -> "massimo $max"
    active != null -> "$active in uso"
    else -> "Non indicato dal server"
}

/** "dd/MM/yyyy HH:mm" di un istante; stringa vuota se non è leggibile. */
internal fun settingsTimestampText(millis: Long): String = runCatching {
    val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
    formatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
}.getOrDefault("")
