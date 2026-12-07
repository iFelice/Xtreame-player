package it.felixvision.tv.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import it.felixvision.tv.R
import it.felixvision.tv.player.ZappingSeconds
import it.felixvision.tv.ui.access.AccessViewModel
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.vpn.VpnState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Titolo della schermata Impostazioni. */
const val SETTINGS_TITLE = "Impostazioni"

/** Tag di test del titolo e della griglia delle Impostazioni. */
const val SETTINGS_TITLE_TAG = "settings_title"
const val SETTINGS_GRID_TAG = "settings_grid"

/**
 * Tag di test delle dodici card, nell'ordine in cui compaiono nella griglia:
 * le otto di sempre, poi Log, Connessione remota e i due segnaposto.
 */
const val SETTINGS_CARD_ACCOUNT_TAG = "settings_card_account"
const val SETTINGS_CARD_APPEARANCE_TAG = "settings_card_appearance"
const val SETTINGS_CARD_PROTECTED_TAG = "settings_card_protected"
const val SETTINGS_CARD_VPN_TAG = "settings_card_vpn"
const val SETTINGS_CARD_CATALOG_TAG = "settings_card_catalog"
const val SETTINGS_CARD_PLAYER_TAG = "settings_card_player"
const val SETTINGS_CARD_APP_TAG = "settings_card_app"
const val SETTINGS_CARD_BACKUP_TAG = "settings_card_backup"
const val SETTINGS_CARD_LOG_TAG = "settings_card_log"
const val SETTINGS_CARD_REMOTE_TAG = "settings_card_remote"
const val SETTINGS_CARD_ARCHIVE_TAG = "settings_card_archive"
const val SETTINGS_CARD_COMING_SOON_TAG = "settings_card_coming_soon"

/** Pallino della card Log quando ci sono messaggi da verificare. */
const val SETTINGS_LOG_DOT_TAG = "settings_card_log_dot"

/** Titolo della card e della pagina del Log. */
const val SETTINGS_LOG_TITLE = "Log"

/** Riga di stato della card Log senza messaggi. */
const val SETTINGS_LOG_EMPTY_STATUS = "Nessun problema"

/** Riga di stato della card Log con un messaggio solo. */
const val SETTINGS_LOG_ONE_STATUS = "1 problema"

/** "3 problemi": riga di stato della card Log. */
fun logCardStatusLine(count: Int): String = when (count) {
    0 -> SETTINGS_LOG_EMPTY_STATUS
    1 -> SETTINGS_LOG_ONE_STATUS
    else -> "$count problemi"
}

/** Titolo della card e della pagina "Connessione remota". */
const val SETTINGS_REMOTE_TITLE = "Connessione remota"

/** Riga di stato della card "Connessione remota". */
const val SETTINGS_REMOTE_STATUS = "QR e codice"

/** Titolo del segnaposto rimasto e riga di stato. */
const val SETTINGS_COMING_SOON_TITLE = "In arrivo"
const val SETTINGS_COMING_SOON_STATUS = "Prossimamente"

/** Titolo della card e della pagina dell'archivio e riga di stato. */
const val SETTINGS_ARCHIVE_TITLE = "Archivio"
const val SETTINGS_ARCHIVE_STATUS_NONE = "Nessun archivio"
const val SETTINGS_ARCHIVE_STATUS_ONE = "1 archivio"


/** Suffisso del tag della riga di stato, del titolo e dell'icona di una card. */
const val SETTINGS_CARD_STATUS_SUFFIX = "_status"
const val SETTINGS_CARD_TITLE_SUFFIX = "_title"
const val SETTINGS_CARD_ICON_SUFFIX = "_icon"

/**
 * Chiave semantica con il colore corrente dell'icona di una card: il test legge
 * il tint reale (per esempio [FvpColors.Orange] sulla card App con un
 * aggiornamento disponibile).
 */
val SettingsCardIconTintKey = SemanticsPropertyKey<Color>("SettingsCardIconTint")

/** Titolo della card e della pagina del catalogo. */
const val SETTINGS_CATALOG_TITLE = "Catalogo"

/** Titolo della card e della pagina del player. */
const val SETTINGS_PLAYER_TITLE = "Player"

/** Titolo della card e della pagina del backup. */
const val SETTINGS_BACKUP_TITLE = "Backup"

/** Riga di stato della card Backup: le due funzioni disponibili. */
const val SETTINGS_BACKUP_STATUS = "Esporta e importa"

/**
 * Vero quando lo stato dell'aggiornamento è Available, Downloading o
 * Installing: in questi stati l'icona della card App si colora di
 * [FvpColors.Orange].
 */
fun AppUpdateStatus.hasActiveUpdate(): Boolean = when (this) {
    is AppUpdateStatus.Available,
    is AppUpdateStatus.Downloading,
    is AppUpdateStatus.Installing,
    -> true

    else -> false
}

/** Righe di stato della card del catalogo. */
const val CATALOG_STATUS_REFRESHING = "Aggiornamento in corso…"
const val CATALOG_STATUS_NEVER = "Mai aggiornato"

/** Prefisso della riga di stato della card dell'app senza aggiornamenti. */
const val APP_VERSION_STATUS_PREFIX = "Versione "

/**
 * Misure della griglia delle Impostazioni, in unità di progetto: passano sempre
 * da [UiScale], come il resto dell'app.
 */
object SettingsCardDimens {

    /** Altezza fissa di una card. */
    const val HEIGHT_BASE = 150f

    /** Raggio degli angoli di una card: unico per contenitore e bordi. */
    const val CORNER_BASE = 18f

    /** Icona in alto nella card. */
    const val ICON_BASE = 30f

    /** Titolo della card. */
    const val TITLE_TEXT_BASE = 18f

    /** Riga di stato della card. */
    const val STATUS_TEXT_BASE = 13f

    /** Margine interno della card. */
    const val CARD_PADDING_BASE = 14f

    /** Spazio tra titolo e riga di stato. */
    const val CARD_TEXT_SPACING_BASE = 6f

    /** Spessore del bordo a riposo. */
    const val REST_BORDER_BASE = 1f

    /** Spessore del bordo con il focus. */
    const val FOCUS_BORDER_BASE = 2f

    /** Ingrandimento della card con il focus. */
    const val FOCUSED_SCALE = 1.03f

    /** Spazio tra le card e tra le righe della griglia. */
    const val GRID_SPACING_BASE = 16f

    /** Pallino dei messaggi sulla card Log. */
    const val LOG_DOT_BASE = 8f

    /** Opacità delle card segnaposto ("In arrivo"): spente, non spariscono. */
    const val PLACEHOLDER_ALPHA = 0.45f

    /** Card per riga: la griglia è 4 + 4 + 3. */
    const val CARDS_PER_ROW = 4

    /** Margine orizzontale della griglia, come il resto delle Impostazioni. */
    const val GRID_HORIZONTAL_PADDING_BASE = 24f

    /** Margine verticale della griglia. */
    const val GRID_VERTICAL_PADDING_BASE = 16f
}

/**
 * Le undici card della griglia Impostazioni, quattro per riga, nell'ordine in
 * cui compaiono: Account, Aspetto, Contenuti protetti, VPN / Catalogo, Player,
 * App, Backup / Log, Connessione remota, Archivio, In arrivo.
 *
 * Ogni card apre la pagina della sua funzione. Le icone riusano i drawable già
 * presenti dove esistono (`ic_replay` per il Catalogo) e ne aggiungono di nuovi
 * a tratto semplice dove mancavano.
 *
 * La card **Archivio** prende il posto di uno dei due segnaposto "In arrivo":
 * mostra quanti archivi WebDAV sono configurati e apre la pagina con l'elenco,
 * il modulo e il pulsante "Prova connessione".
 *
 * Il segnaposto rimasto non è una funzione: mostra "In arrivo" con la riga
 * "Prossimamente", ha il fondo spento e non si apre. Non prende il focus,
 * quindi con il telecomando si passa oltre, come se non ci fosse.
 */
enum class SettingsCard(
    val title: String,
    val testTag: String,
    @DrawableRes val iconRes: Int,
    /** Card segnaposto: solo informazione, non cliccabile e non focalizzabile. */
    val placeholder: Boolean = false,
) {
    Account("Account", SETTINGS_CARD_ACCOUNT_TAG, R.drawable.ic_settings_account),
    Appearance(SETTINGS_APPEARANCE_TITLE, SETTINGS_CARD_APPEARANCE_TAG, R.drawable.ic_settings_text_size),
    Protected(SETTINGS_PROTECTED_TITLE, SETTINGS_CARD_PROTECTED_TAG, R.drawable.ic_settings_lock),
    Vpn(SETTINGS_VPN_TITLE, SETTINGS_CARD_VPN_TAG, R.drawable.ic_settings_vpn),
    Catalog(SETTINGS_CATALOG_TITLE, SETTINGS_CARD_CATALOG_TAG, R.drawable.ic_replay),
    Player(SETTINGS_PLAYER_TITLE, SETTINGS_CARD_PLAYER_TAG, R.drawable.ic_settings_player),
    App("App", SETTINGS_CARD_APP_TAG, R.drawable.ic_settings_app),
    Backup(SETTINGS_BACKUP_TITLE, SETTINGS_CARD_BACKUP_TAG, R.drawable.ic_settings_backup),
    Log(SETTINGS_LOG_TITLE, SETTINGS_CARD_LOG_TAG, R.drawable.ic_settings_log),
    Remote(SETTINGS_REMOTE_TITLE, SETTINGS_CARD_REMOTE_TAG, R.drawable.ic_settings_remote),
    Archive(SETTINGS_ARCHIVE_TITLE, SETTINGS_CARD_ARCHIVE_TAG, R.drawable.ic_settings_archive),
    ComingSoon(
        SETTINGS_COMING_SOON_TITLE,
        SETTINGS_CARD_COMING_SOON_TAG,
        R.drawable.ic_nav_sparkles,
        placeholder = true,
    ),
    ;

    /** Tag di test del titolo della card. */
    val titleTag: String get() = testTag + SETTINGS_CARD_TITLE_SUFFIX

    /** Tag di test della riga di stato della card. */
    val statusTag: String get() = testTag + SETTINGS_CARD_STATUS_SUFFIX

    /** Tag di test dell'icona della card. */
    val iconTag: String get() = testTag + SETTINGS_CARD_ICON_SUFFIX
}

/** Riga di stato di una card: testo e colore (verde o rosso solo dove serve). */
data class SettingsCardStatus(
    val text: String,
    val color: Color = FvpColors.TextSecondary,
)

/**
 * Dati delle righe di stato delle otto card. È solo lettura: la griglia non
 * chiama il ViewModel, così si compone e si prova con dati finti.
 */
data class SettingsCardsState(
    val username: String = "",
    val expiresAtEpochSeconds: Long? = null,
    val interfaceSize: InterfaceSize = InterfaceSize.COMPACT,
    val protectedSummary: ProtectedSummary = ProtectedSummary(),
    val vpnState: VpnState = VpnState.NoConfig,
    val catalogLastUpdateMillis: Long? = null,
    val catalogRefreshing: Boolean = false,
    val zappingSeconds: Int = ZappingSeconds.DEFAULT,
    val versionName: String = "",
    val updateStatus: AppUpdateStatus = AppUpdateStatus.Checking,
    /** Messaggi nel Log da verificare: 0 nessun problema. */
    val logCount: Int = 0,
    /** Archivi WebDAV configurati: riga di stato della card Archivio. */
    val archiveCount: Int = 0,
)

/** Riga di stato della card Archivio: nessuno, uno, "3 archivi". */
fun archiveCardStatusLine(count: Int): String = when (count) {
    0 -> SETTINGS_ARCHIVE_STATUS_NONE
    1 -> SETTINGS_ARCHIVE_STATUS_ONE
    else -> "$count archivi"
}

/** "<username> · scade <gg/mm/aaaa>"; senza scadenza resta il solo username. */
fun accountStatusLine(username: String, expiresAtEpochSeconds: Long?): String {
    val date = AccessViewModel.formatDate(expiresAtEpochSeconds) ?: return username
    return "$username · scade $date"
}

/** "Interfaccia compatta" | "Interfaccia media" | "Interfaccia grande". */
fun appearanceStatusLine(size: InterfaceSize): String = "Interfaccia ${size.label.lowercase()}"

/** "Aggiornamento in corso…" oppure "Aggiornato alle HH:mm". */
fun catalogStatusLine(lastUpdateMillis: Long?, refreshing: Boolean): String = when {
    refreshing -> CATALOG_STATUS_REFRESHING
    lastUpdateMillis != null -> "Aggiornato alle ${settingsClockText(lastUpdateMillis)}"
    else -> CATALOG_STATUS_NEVER
}

/**
 * "Versione <x>", oppure "Disponibile la versione <y>" in verde quando il
 * controllo ne ha trovata una più nuova (anche mentre la scarica).
 */
fun appCardStatus(versionName: String, updateStatus: AppUpdateStatus): SettingsCardStatus {
    val availableVersion = when (updateStatus) {
        is AppUpdateStatus.Available -> updateStatus.release.version
        is AppUpdateStatus.Downloading -> updateStatus.release.version
        is AppUpdateStatus.Installing -> updateStatus.release.version
        else -> null
    }
    return if (availableVersion == null) {
        SettingsCardStatus(APP_VERSION_STATUS_PREFIX + versionName)
    } else {
        SettingsCardStatus(text = updateAvailableLabel(availableVersion), color = FvpColors.Green)
    }
}

/**
 * Riga di stato della VPN con il suo colore: verde quando è connessa, rosso
 * quando il tunnel non è attivo, secondario negli altri stati.
 */
fun vpnCardStatus(state: VpnState): SettingsCardStatus {
    val color = when (state) {
        is VpnState.Connected -> FvpColors.Green
        is VpnState.NotConnected -> FvpColors.Error
        else -> FvpColors.TextSecondary
    }
    return SettingsCardStatus(text = vpnStatusLine(state), color = color)
}

/** Riga di stato di ogni card, a partire dai dati letti dall'app. */
fun settingsCardStatuses(state: SettingsCardsState): Map<SettingsCard, SettingsCardStatus> = mapOf(
    SettingsCard.Account to SettingsCardStatus(
        text = accountStatusLine(state.username, state.expiresAtEpochSeconds),
    ),
    SettingsCard.Appearance to SettingsCardStatus(
        text = appearanceStatusLine(state.interfaceSize),
    ),
    SettingsCard.Protected to SettingsCardStatus(
        text = protectedSettingsLine(state.protectedSummary),
    ),
    SettingsCard.Vpn to vpnCardStatus(state.vpnState),
    SettingsCard.Catalog to SettingsCardStatus(
        text = catalogStatusLine(state.catalogLastUpdateMillis, state.catalogRefreshing),
    ),
    SettingsCard.Player to SettingsCardStatus(
        text = playerStatusLine(state.zappingSeconds),
    ),
    SettingsCard.App to appCardStatus(state.versionName, state.updateStatus),
    SettingsCard.Backup to SettingsCardStatus(text = SETTINGS_BACKUP_STATUS),
    SettingsCard.Log to SettingsCardStatus(text = logCardStatusLine(state.logCount)),
    SettingsCard.Remote to SettingsCardStatus(text = SETTINGS_REMOTE_STATUS),
    SettingsCard.Archive to SettingsCardStatus(text = archiveCardStatusLine(state.archiveCount)),
    SettingsCard.ComingSoon to SettingsCardStatus(text = SETTINGS_COMING_SOON_STATUS),
)

/** Riga di stato della card Player: l'intervallo attuale dello zapping. */
fun playerStatusLine(zappingSeconds: Int): String =
    "Zapping ogni ${ZappingSeconds.normalize(zappingSeconds)} s"

/** "HH:mm" di un istante; stringa vuota se il valore non è leggibile. */
internal fun settingsClockText(millis: Long): String = runCatching {
    val formatter = DateTimeFormatter.ofPattern("HH:mm")
    formatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
}.getOrDefault("")

/**
 * Griglia delle Impostazioni: titolo e otto card, quattro per riga.
 *
 * Le righe sono [Row] con pesi uguali (non una lista Lazy): con otto card la
 * griglia sta in una schermata e le card restano tutte visibili insieme. Gli
 * spazi vuoti di una riga incompleta sono [Spacer] dello stesso peso, così le
 * card hanno la stessa larghezza in entrambe le righe.
 *
 * Nessun pallino di aggiornamento sulle card: il pallino resta solo sull'icona
 * Impostazioni del menu laterale. Quando c'è un aggiornamento disponibile (stato
 * Available, Downloading o Installing) l'icona della card App si colora di
 * [FvpColors.Orange].
 *
 * @param entryFocusRequester focus d'ingresso dal menu laterale: va sulla prima
 *   card (Account).
 * @param onOpenCard chiamato con OK su una card: apre la pagina della funzione.
 */
@Composable
internal fun SettingsGrid(
    state: SettingsCardsState,
    scale: UiScale,
    modifier: Modifier = Modifier,
    cardFocusRequesters: Map<SettingsCard, FocusRequester> = rememberSettingsCardFocusRequesters(),
    entryFocusRequester: FocusRequester? = null,
    onOpenCard: (SettingsCard) -> Unit = {},
) {
    val statuses = remember(state) { settingsCardStatuses(state) }
    val appUpdateActive = remember(state.updateStatus) { state.updateStatus.hasActiveUpdate() }
    val cardHeight = scale.dp(SettingsCardDimens.HEIGHT_BASE)
    val spacing = scale.dp(SettingsCardDimens.GRID_SPACING_BASE)

    Column(
        modifier = modifier
            .fillMaxSize()
            // Margini ampi quanto basta a contenere l'ingrandimento e il bordo
            // delle card con il focus (vedi focusSafePadding).
            .padding(
                horizontal = scale.dp(SettingsCardDimens.GRID_HORIZONTAL_PADDING_BASE),
                vertical = scale.dp(SettingsCardDimens.GRID_VERTICAL_PADDING_BASE),
            )
            .testTag(SETTINGS_GRID_TAG),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Text(
            text = SETTINGS_TITLE,
            color = FvpColors.TextPrimary,
            fontSize = scale.sp(22f),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(SETTINGS_TITLE_TAG),
        )

        SettingsCard.entries.chunked(SettingsCardDimens.CARDS_PER_ROW).forEach { rowCards ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                rowCards.forEach { card ->
                    val cardFocus = cardFocusRequesters[card]
                    // Il segnaposto non prende il focus: il telecomando lo salta.
                    val focusModifier = if (card.placeholder) {
                        Modifier
                    } else {
                        Modifier.then(
                            if (cardFocus != null) Modifier.focusRequester(cardFocus) else Modifier,
                        ).then(
                            if (card == SettingsCard.entries.first() && entryFocusRequester != null) {
                                Modifier.focusRequester(entryFocusRequester)
                            } else {
                                Modifier
                            },
                        )
                    }
                    SettingsCardTile(
                        card = card,
                        status = statuses.getValue(card),
                        scale = scale,
                        // Arancione sull'icona della card App solo con un
                        // aggiornamento in corso (disponibile, in scaricamento
                        // o in installazione).
                        iconOrange = card == SettingsCard.App && appUpdateActive,
                        // Pallino dei messaggi solo sulla card Log, e solo se il
                        // Log ha qualcosa da verificare.
                        showLogDot = card == SettingsCard.Log && state.logCount > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(cardHeight)
                            .then(focusModifier),
                        onClick = { onOpenCard(card) },
                    )
                }
                // Riga incompleta: spazi vuoti dello stesso peso.
                repeat(SettingsCardDimens.CARDS_PER_ROW - rowCards.size) {
                    Spacer(modifier = Modifier.weight(1f).height(cardHeight))
                }
            }
        }
    }
}

/** I [FocusRequester] delle otto card, uno per card, creati una volta sola. */
@Composable
internal fun rememberSettingsCardFocusRequesters(): Map<SettingsCard, FocusRequester> =
    remember { SettingsCard.entries.associateWith { FocusRequester() } }

/**
 * I [FocusRequester] d'ingresso delle pagine, uno per card, creati una volta
 * sola con [remember]: la pagina aperta li mette sul proprio primo elemento
 * focalizzabile, così il focus non esce dalla pagina e il tasto Indietro resta
 * alle Impostazioni.
 */
@Composable
internal fun rememberSettingsPageFocusRequesters(): Map<SettingsCard, FocusRequester> =
    remember { SettingsCard.entries.associateWith { FocusRequester() } }

/**
 * Una card della griglia: icona in alto, titolo e riga di stato.
 *
 * [Card] di tv-material cliccabile a **vetro medio**: fondo
 * [FvpColors.GlassSurface] (Surface al 60%) in ogni stato, bordo
 * [FvpColors.GlassBorder] (bianco al 10%) a riposo e [FvpColors.GreenFocus] di
 * 2 dp con il focus. La forma è una sola, condivisa da contenitore e bordi, così gli
 * angoli restano arrotondati allo stesso modo in tutti gli stati.
 *
 * Con [iconOrange] l'icona resta arancione ([FvpColors.Orange]) anche a riposo
 * e con il focus: è il caso della card App con un aggiornamento disponibile,
 * in scaricamento o in installazione. Il colore corrente dell'icona è esposto
 * nella chiave semantica [SettingsCardIconTintKey].
 *
 * Le card segnaposto ([SettingsCard.placeholder]) non sono una [Card]: sono un
 * contenitore con lo stesso disegno, il fondo spento e nessuna azione, quindi
 * non prendono il focus e il telecomando le salta. Con [showLogDot] compare il
 * pallino dei messaggi in alto a destra (card Log).
 */
@Composable
private fun SettingsCardTile(
    card: SettingsCard,
    status: SettingsCardStatus,
    scale: UiScale,
    modifier: Modifier = Modifier,
    iconOrange: Boolean = false,
    showLogDot: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = remember(scale) { RoundedCornerShape(scale.dp(SettingsCardDimens.CORNER_BASE)) }
    var focused by remember(card) { mutableStateOf(false) }

    if (card.placeholder) {
        // Segnaposto: nessun clic, nessun focus, fondo spento.
        Box(
            modifier = modifier
                .clip(shape)
                .background(FvpColors.Surface.copy(alpha = SettingsCardDimens.PLACEHOLDER_ALPHA))
                .border(
                    width = scale.dp(SettingsCardDimens.REST_BORDER_BASE),
                    color = FvpColors.SurfaceElevated.copy(alpha = SettingsCardDimens.PLACEHOLDER_ALPHA),
                    shape = shape,
                )
                .testTag(card.testTag),
        ) {
            SettingsCardBody(
                card = card,
                status = status,
                scale = scale,
                iconTint = FvpColors.TextSecondary.copy(alpha = SettingsCardDimens.PLACEHOLDER_ALPHA),
                textAlpha = SettingsCardDimens.PLACEHOLDER_ALPHA,
            )
        }
        return
    }

    val restBorder = Border(
        border = BorderStroke(
            width = scale.dp(SettingsCardDimens.REST_BORDER_BASE),
            // Vetro medio a riposo: bordo bianco al 10%, fondo Surface al 60%.
            color = FvpColors.GlassBorder,
        ),
        shape = shape,
    )
    val focusBorder = Border(
        border = BorderStroke(
            width = scale.dp(SettingsCardDimens.FOCUS_BORDER_BASE),
            color = FvpColors.GreenFocus,
        ),
        shape = shape,
    )

    Card(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focusState -> focused = focusState.isFocused }
            .testTag(card.testTag),
        scale = CardDefaults.scale(focusedScale = SettingsCardDimens.FOCUSED_SCALE),
        shape = CardDefaults.shape(shape = shape),
        // Tutti i colori previsti da CardDefaults.colors in tv-material: il fondo
        // resta Surface in ogni stato, così la card non cambia colore con il focus
        // e a parlare è solo il bordo verde.
        colors = CardDefaults.colors(
            containerColor = FvpColors.GlassSurface,
            contentColor = FvpColors.TextPrimary,
            focusedContainerColor = FvpColors.GlassSurface,
            focusedContentColor = FvpColors.TextPrimary,
            pressedContainerColor = FvpColors.GlassSurface,
            pressedContentColor = FvpColors.TextPrimary,
        ),
        border = CardDefaults.border(
            border = restBorder,
            focusedBorder = focusBorder,
            pressedBorder = focusBorder,
        ),
    ) {
        SettingsCardBody(
            card = card,
            status = status,
            scale = scale,
            iconTint = when {
                iconOrange -> FvpColors.Orange
                focused -> FvpColors.GreenFocus
                else -> FvpColors.TextPrimary
            },
            showLogDot = showLogDot,
        )
    }
}

/**
 * Contenuto di una card: icona, titolo e riga di stato. Lo usano sia le card
 * cliccabili sia i segnaposto, così le dodici card si somigliano.
 */
@Composable
private fun SettingsCardBody(
    card: SettingsCard,
    status: SettingsCardStatus,
    scale: UiScale,
    iconTint: Color,
    textAlpha: Float = 1f,
    showLogDot: Boolean = false,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scale.dp(SettingsCardDimens.CARD_PADDING_BASE)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(
                scale.dp(SettingsCardDimens.CARD_TEXT_SPACING_BASE),
                Alignment.CenterVertically,
            ),
        ) {
            Icon(
                painter = painterResource(card.iconRes),
                contentDescription = card.title,
                tint = iconTint,
                modifier = Modifier
                    .size(scale.dp(SettingsCardDimens.ICON_BASE))
                    .testTag(card.iconTag)
                    .semantics { this[SettingsCardIconTintKey] = iconTint },
            )
            Text(
                text = card.title,
                color = FvpColors.TextPrimary.copy(alpha = textAlpha),
                fontSize = scale.sp(SettingsCardDimens.TITLE_TEXT_BASE),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(card.titleTag),
            )
            Text(
                text = status.text,
                color = status.color.copy(alpha = textAlpha),
                fontSize = scale.sp(SettingsCardDimens.STATUS_TEXT_BASE),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag(card.statusTag),
            )
        }
        if (showLogDot) {
            // Pallino dei messaggi: disegno puro, non focalizzabile, in alto a
            // destra come quello dell'aggiornamento sull'icona del menu.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(scale.dp(SettingsCardDimens.CARD_PADDING_BASE))
                    .size(scale.dp(SettingsCardDimens.LOG_DOT_BASE))
                    .clip(CircleShape)
                    .background(FvpColors.Error)
                    .testTag(SETTINGS_LOG_DOT_TAG),
            )
        }
    }
}
