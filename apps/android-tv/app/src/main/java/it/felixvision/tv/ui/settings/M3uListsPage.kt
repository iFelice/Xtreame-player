package it.felixvision.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import it.felixvision.tv.data.sources.RemovalAction
import it.felixvision.tv.data.sources.Source
import it.felixvision.tv.data.sources.Sources
import it.felixvision.tv.ui.components.FvpCheckboxButton
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.fvpLongPress
import it.felixvision.tv.ui.components.ignoreHeldOkUntilReleased
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsRowSpacing
import it.felixvision.tv.ui.theme.settingsRowText
import it.felixvision.tv.ui.components.fvpGlassPanel

/** Tag di test della pagina "Liste M3U". */
const val SETTINGS_PAGE_M3U_LISTS_TAG = "settings_page_m3u_lists"

/** Titolo della pagina e delle finestre di riordino. */
const val SETTINGS_M3U_LISTS_TITLE = "Liste M3U"
const val SETTINGS_M3U_MOVE_UP = "Sposta su"
const val SETTINGS_M3U_MOVE_DOWN = "Sposta giù"
const val SETTINGS_M3U_CLOSE = "Chiudi"

/**
 * Pagina **Impostazioni › Account › Liste M3U**: l'elenco completo delle liste,
 * nell'ordine in cui compaiono nel catalogo.
 *
 * - una riga per lista: posizione (`M1`, `M2`, …), nome del file e interruttore
 *   "Mostra" (OK accende o spegne la singola lista);
 * - **pressione lunga** sull'interruttore: menu "Sposta su" / "Sposta giù", lo
 *   stesso comportamento di "I miei canali". Ai bordi del gruppo la voce è
 *   disattivata;
 * - la posizione è il numero dell'etichetta: le liste accese stanno davanti,
 *   quelle spente in coda, e dopo ogni spostamento i numeri si ricompattano da
 *   1 a n ([Sources.moveM3u], [Sources.normalizeM3uPositions]);
 * - Indietro torna alla pagina Account.
 *
 * Con molte liste (anche cento) l'elenco è pigro: compone solo le righe visibili.
 * L'indirizzo della lista non compare mai.
 */
@Composable
internal fun M3uListsPage(
    sources: List<Source>,
    listsVisible: Boolean,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onToggle: (String, Boolean) -> Unit = { _, _ -> },
    onMoveUp: (String) -> Unit = {},
    onMoveDown: (String) -> Unit = {},
    /** Nomi delle liste confermate fuori indice (sezione in fondo alla pagina). */
    removedNames: List<String> = emptyList(),
    noveltyRows: List<M3uNoveltyRow> = emptyList(),
    noveltyMessage: String? = null,
    removalRow: M3uRemovalRow? = null,
    removalMessage: String? = null,
    /** Spiegazione di una conferma rifiutata: resta anche cambiando proposta. */
    /**
     * Rifiuto da mostrare, con il suo motivo in un valore solo. Decide anche se
     * offrire "Riprova": non si confronta il testo mostrato (che contiene il
     * dettaglio tecnico fra parentesi) e non ci sono due parametri da tenere
     * allineati — è la coppia persa in cablaggio che ha fatto sparire il
     * pulsante.
     */
    removalRefusal: RemovalRefusal? = null,
    onConfirmRemoval: (String) -> Unit = {},
    /** Rilegge l'indice e riapplica la proposta se è ancora valida ("Riprova"). */
    onRetryRemoval: () -> Unit = {},
    onDismissRemoval: () -> Unit = {},
    onConfirmNovelty: (String, String) -> Unit = { _, _ -> },
    onAlignNoveltyClock: (String) -> Unit = {},
    onRecheckNovelty: (String) -> Unit = {},
) {
    BackHandler { onBack() }

    val lists = Sources.m3uPageOrder(sources)
    val names = Sources.displayNames(sources)
    // Un requester per riga: dopo uno spostamento il focus torna sulla lista
    // spostata, così due "Sposta giù" di fila muovono la stessa lista.
    val rowRequesters = remember { mutableMapOf<String, FocusRequester>() }
    // Ultima riga toccata dall'utente: dopo lo spostamento (o l'accensione, che
    // può spostarla in coda) il focus torna lì. Non si tocca il focus quando è
    // il catalogo a cambiare.
    var lastInteractedId by remember { mutableStateOf<String?>(null) }
    var entryFocused by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }

    // Focus d'ingresso, una volta sola: l'interruttore della prima lista (o
    // "Chiudi" se non c'è nessuna lista, così Indietro non esce dalla pagina).
    val emptyFocus = remember { FocusRequester() }
    // Il riquadro della proposta ha il focus su uno dei suoi comandi: serve a
    // rimetterlo sulla pagina quando il riquadro **sparisce** dopo una rimozione
    // applicata, invece di lasciarlo cadere sulla voce del menu Impostazioni.
    val removalCardFocus = remember { FocusRequester() }
    var removalHadFocus by remember { mutableStateOf(false) }
    var removalSeen by remember { mutableStateOf(removalRow != null) }
    LaunchedEffect(removalRow != null) {
        val visible = removalRow != null
        // Solo un cambiamento: al primo disegno non c'è niente da recuperare.
        if (visible == removalSeen) return@LaunchedEffect
        removalSeen = visible
        if (!visible && removalHadFocus) {
            withFrameNanos { }
            val target = lists.firstOrNull()?.let { rowRequesters[it.id] } ?: emptyFocus
            runCatching { target.requestFocus() }
            removalHadFocus = false
        }
    }

    LaunchedEffect(lists.firstOrNull()?.id) {
        if (entryFocused) return@LaunchedEffect
        withFrameNanos { }
        val target = lists.firstOrNull()?.let { rowRequesters[it.id] } ?: emptyFocus
        if (runCatching { target.requestFocus() }.isSuccess) entryFocused = true
    }

    // Dopo uno spostamento o un interruttore le posizioni cambiano: il focus
    // resta sulla riga toccata, così due "Sposta giù" di fila muovono la stessa
    // lista (e spegnendola la si ritrova in fondo, dove è finita).
    LaunchedEffect(lists.map { it.id }) {
        val id = lastInteractedId ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { rowRequesters[id]?.requestFocus() }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = scale.dp(24f), vertical = scale.dp(16f))
            .testTag(SETTINGS_PAGE_M3U_LISTS_TAG),
        verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(scale.dp(6f))) {
                Text(
                    text = SETTINGS_M3U_LISTS_TITLE,
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(22f),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag(SETTINGS_PAGE_TITLE_TAG),
                )
                Text(
                    text = "La posizione è il numero: le liste accese stanno davanti, quelle spente in coda. " +
                        "OK accende o spegne la lista, la pressione lunga apre \"Sposta su\" e \"Sposta giù\".",
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                )
                Text(
                    text = if (listsVisible) {
                        "Le liste compaiono nel catalogo secondo l'ordine di questa pagina."
                    } else {
                        "Le liste sono nascoste dal catalogo (interruttore generale spento): le scelte qui restano salvate."
                    },
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                    modifier = Modifier.testTag("settings_m3u_lists_summary"),
                )
            }
        }

        if (lists.isEmpty()) {
            item(key = "empty") {
                FvpPrimaryButton(
                    text = SETTINGS_M3U_CLOSE,
                    onClick = onBack,
                    scale = scale,
                    modifier = Modifier
                        .focusRequester(emptyFocus)
                        .testTag("settings_m3u_lists_empty_close"),
                )
            }
        }

        items(lists, key = { it.id }) { source ->
            val rowFocus = remember(source.id) { FocusRequester() }
            SideEffect { rowRequesters[source.id] = rowFocus }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fvpGlassPanel(scale, 12f)
                    .padding(horizontal = scale.dp(16f), vertical = scale.dp(10f))
                    .testTag("settings_m3u_row_${source.id}"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(scale.dp(2f))) {
                    Text(
                        text = "${source.label} · ${names[source.id] ?: Sources.typeName(source.type)}",
                        color = FvpColors.TextPrimary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag("settings_m3u_title_${source.id}"),
                    )
                    Text(
                        text = Sources.statusLabel(source),
                        color = FvpColors.TextSecondary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag("settings_m3u_status_${source.id}"),
                    )
                }
                FvpCheckboxButton(
                    text = SETTINGS_SOURCE_TOGGLE_LABEL,
                    checked = source.enabled,
                    onCheckedChange = { enabled ->
                        lastInteractedId = source.id
                        onToggle(source.id, enabled)
                    },
                    scale = scale,
                    modifier = Modifier
                        .focusRequester(rowFocus)
                        .fvpLongPress { menuFor = source.id }
                        .testTag("settings_m3u_toggle_${source.id}"),
                )
            }
        }

        // Liste uscite dall'indice e non ancora confermate: restano attive e sono
        // una conferma **distinta** da quella dello storico delle date.
        if (removalRow != null) {
            item(key = "removal") {
                M3uRemovalCard(
                    row = removalRow,
                    message = removalMessage,
                    refusal = removalRefusal,
                    confirmRequester = removalCardFocus,
                    onCardFocusChanged = { focused -> if (focused) removalHadFocus = true },
                    scale = scale,
                    onConfirm = { onConfirmRemoval(removalRow.fingerprint) },
                    onRetry = onRetryRemoval,
                    onDismiss = onDismissRemoval,
                )
            }
        }

        // Pannello "Storico delle date": compare solo quando c'è qualcosa da
        // chiedere, così la pagina resta la stessa quando va tutto bene.
        if (noveltyRows.isNotEmpty()) {
            item(key = "novelty_header") {
                Column(verticalArrangement = Arrangement.spacedBy(scale.dp(4f))) {
                    Text(
                        text = M3uNoveltyPanel.SECTION_TITLE,
                        color = FvpColors.TextPrimary,
                        fontSize = scale.sp(18f),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("settings_m3u_novelty_title"),
                    )
                    Text(
                        text = M3uNoveltyPanel.SECTION_NOTE,
                        color = FvpColors.TextSecondary,
                        fontSize = scale.settingsRowText,
                    )
                    if (noveltyMessage != null) {
                        Text(
                            text = noveltyMessage,
                            color = FvpColors.TextPrimary,
                            fontSize = scale.settingsRowText,
                            modifier = Modifier.testTag("settings_m3u_novelty_message"),
                        )
                    }
                }
            }
            items(
                items = noveltyRows,
                key = { row -> "novelty_${row.sourceId}" },
            ) { row ->
                M3uNoveltyRowCard(
                    row = row,
                    scale = scale,
                    onConfirm = { fingerprint -> onConfirmNovelty(row.sourceId, fingerprint) },
                    onSecondary = {
                        if (row.secondaryLabel == M3uNoveltyPanel.ALIGN_CLOCK) {
                            onAlignNoveltyClock(row.sourceId)
                        } else {
                            onRecheckNovelty(row.sourceId)
                        }
                    },
                )
            }
        }

        // Liste già confermate fuori indice: restano righe della pagina, con i
        // loro dati al sicuro e nessun interruttore che le riporti nel catalogo.
        if (removedNames.isNotEmpty()) {
            item(key = "removed_header") {
                Column(verticalArrangement = Arrangement.spacedBy(scale.dp(4f))) {
                    Text(
                        text = M3uRemovalPanel.REMOVED_SECTION_TITLE,
                        color = FvpColors.TextPrimary,
                        fontSize = scale.sp(18f),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("settings_m3u_removed_title"),
                    )
                    Text(
                        text = M3uRemovalPanel.REMOVED_SECTION_NOTE,
                        color = FvpColors.TextSecondary,
                        fontSize = scale.settingsRowText,
                        modifier = Modifier.testTag("settings_m3u_removed_note"),
                    )
                    for (name in removedNames) {
                        Text(
                            text = name,
                            color = FvpColors.TextSecondary,
                            fontSize = scale.settingsRowText,
                            modifier = Modifier.testTag("settings_m3u_removed_name"),
                        )
                    }
                }
            }
        }
    }

    val menuSource = menuFor?.let { id -> lists.firstOrNull { it.id == id } }
    if (menuSource != null) {
        M3uMoveDialog(
            source = menuSource,
            name = names[menuSource.id] ?: Sources.typeName(menuSource.type),
            canMoveUp = Sources.canMoveM3u(sources, menuSource.id, up = true),
            canMoveDown = Sources.canMoveM3u(sources, menuSource.id, up = false),
            scale = scale,
            onMoveUp = {
                onMoveUp(menuSource.id)
                lastInteractedId = menuSource.id
                menuFor = null
            },
            onMoveDown = {
                onMoveDown(menuSource.id)
                lastInteractedId = menuSource.id
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
}

/**
 * Riquadro delle **liste non più nell'indice**: dice quali sono, cosa fa la
 * conferma e cosa fa l'annullamento, e offre le due azioni.
 *
 * Non è lo stesso pannello dello storico: quello riguarda le **voci dentro una
 * lista** (quali film sono nuovi, quali date si spostano), questo riguarda
 * **l'elenco delle liste** (quali liste fa ancora parte dell'indice). La
 * spiegazione è scritta nel riquadro, così non serve ricordarla.
 */
@Composable
private fun M3uRemovalCard(
    row: M3uRemovalRow,
    message: String?,
    refusal: RemovalRefusal?,
    /** Requester della pagina: serve anche a lei se il riquadro sparisce. */
    confirmRequester: FocusRequester,
    onCardFocusChanged: (Boolean) -> Unit,
    scale: UiScale,
    onConfirm: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Il riquadro cambia forma quando arriva un esito: "Riprova" sparisce e il
    // testo si allunga. Se il focus era su quel pulsante, senza una richiesta
    // esplicita se ne va al primo elemento a fuoco della schermata (la voce del
    // menu Impostazioni) e il telecomando non è più sul riquadro.
    val confirmFocus = confirmRequester
    // Il riquadro ha **mai** avuto il focus nella sua vita? Serve perché, quando
    // il pulsante premuto sparisce, il focus non deve uscire: se l'utente ha
    // appena premuto "Riprova" o "Conferma" il riquadro ce l'aveva di sicuro,
    // anche se il cambio di stato arriva prima che `onFocusChanged` lo registri.
    var hadCardFocus by remember { mutableStateOf(false) }
    // "Riprova" serve **solo** quando la rilettura non è riuscita: è l'unico caso
    // in cui rileggere può cambiare l'esito. Si guarda il motivo, non la frase.
    val showRetry = refusal?.reason == RemovalAction.Stale.Reason.Unreadable
    // Primo disegno: non si tocca il focus (ci pensa la pagina, che lo mette
    // sulla prima lista). Poi, a ogni cambio di motivo, si guarda cosa è sparito.
    var firstPass by remember { mutableStateOf(true) }
    LaunchedEffect(refusal?.reason) {
        if (firstPass) {
            firstPass = false
            return@LaunchedEffect
        }
        // Due casi, uno opposto all'altro:
        // - arriva un rifiuto per rilettura fallita: "Riprova" **compare** e non
        //   c'è niente da recuperare (nessun comando è sparito);
        // - un esito fa sparire "Riprova" (era l'unico pulsante premuto, quindi
        //   il focus era nel riquadro): senza questa richiesta il focus se ne va
        //   al primo elemento della schermata, cioè la voce del menu Impostazioni.
        if (!showRetry && hadCardFocus) {
            withFrameNanos { }
            runCatching { confirmFocus.requestFocus() }
            hadCardFocus = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fvpGlassPanel(scale, 12f)
            .padding(horizontal = scale.dp(16f), vertical = scale.dp(12f))
            .testTag("settings_m3u_removal_card"),
        verticalArrangement = Arrangement.spacedBy(scale.dp(6f)),
    ) {
        Text(
            text = M3uRemovalPanel.SECTION_TITLE,
            color = FvpColors.TextPrimary,
            fontSize = scale.sp(18f),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("settings_m3u_removal_title"),
        )
        Text(
            text = row.status,
            color = FvpColors.TextPrimary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.testTag("settings_m3u_removal_status"),
        )
        if (row.proposedAt.isNotEmpty()) {
            Text(
                text = "Verifica del ${row.proposedAt}",
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_removal_proposed_at"),
            )
        }
        Text(
            text = M3uRemovalPanel.NOT_THE_SAME_AS_NOVELTY,
            color = FvpColors.TextSecondary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.testTag("settings_m3u_removal_distinct_note"),
        )
        if (row.unverified) {
            Text(
                text = M3uRemovalPanel.CONFIRM_UNAVAILABLE,
                color = FvpColors.TextPrimary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_removal_unverified"),
            )
        }
        if (row.caution.isNotEmpty()) {
            Text(
                text = row.caution,
                color = FvpColors.TextPrimary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_removal_caution"),
            )
        }
        Text(
            text = M3uRemovalPanel.CONFIRM_EXPLANATION,
            color = FvpColors.TextSecondary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.testTag("settings_m3u_removal_confirm_note"),
        )
        Text(
            text = M3uRemovalPanel.DISMISS_EXPLANATION,
            color = FvpColors.TextSecondary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.testTag("settings_m3u_removal_dismiss_note"),
        )
        val notice = refusal?.text
        if (notice != null) {
            Text(
                text = notice,
                color = FvpColors.TextPrimary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_removal_notice"),
            )
        }
        if (message != null && message != notice) {
            Text(
                text = message,
                color = FvpColors.TextPrimary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_removal_message"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
            // Con una proposta non verificabile il pulsante c'è ma è spento: dire
            // "non disponibile" è meglio che nascondere il comando e lasciare
            // credere che la lista sia sparita senza motivo.
            FvpPrimaryButton(
                text = M3uRemovalPanel.CONFIRM_LABEL,
                onClick = onConfirm,
                scale = scale,
                enabled = !row.unverified,
                modifier = Modifier
                    .focusRequester(confirmFocus)
                    .onFocusChanged { if (it.isFocused) { hadCardFocus = true; onCardFocusChanged(true) } }
                    .testTag("settings_m3u_removal_confirm"),
            )
            // Una conferma rifiutata perché l'indice non si è potuto rileggere
            // non deve lasciare solo "annulla": si riprova senza rifare tutto
            // l'aggiornamento del catalogo.
            if (showRetry) {
                FvpPrimaryButton(
                    text = M3uRemovalPanel.RETRY_LABEL,
                    onClick = onRetry,
                    scale = scale,
                    enabled = !row.unverified,
                    modifier = Modifier
                        .onFocusChanged { if (it.isFocused) { hadCardFocus = true; onCardFocusChanged(true) } }
                        .testTag("settings_m3u_removal_retry"),
                )
            }
            FvpSecondaryButton(
                text = if (row.unverified) M3uRemovalPanel.DISMISS_ONLY_LABEL
                else M3uRemovalPanel.DISMISS_LABEL,
                onClick = onDismiss,
                scale = scale,
                modifier = Modifier
                    .onFocusChanged { if (it.isFocused) { hadCardFocus = true; onCardFocusChanged(true) } }
                    .testTag("settings_m3u_removal_dismiss"),
            )
        }
    }
}

/**
 * Una riga del pannello: cosa ferma lo storico, cosa succederà **prima** di
 * confermare e le due azioni disponibili. Le azioni sono pulsanti veri (non il
 * tocco della riga), così un OK distratto sulla riga non conferma niente.
 */
@Composable
private fun M3uNoveltyRowCard(
    row: M3uNoveltyRow,
    scale: UiScale,
    onConfirm: (String) -> Unit,
    onSecondary: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fvpGlassPanel(scale, 12f)
            .padding(horizontal = scale.dp(16f), vertical = scale.dp(10f))
            .testTag("settings_m3u_novelty_row_${row.sourceId}"),
        verticalArrangement = Arrangement.spacedBy(scale.dp(6f)),
    ) {
        Text(
            text = row.title,
            color = FvpColors.TextPrimary,
            fontSize = scale.settingsRowText,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("settings_m3u_novelty_name_${row.sourceId}"),
        )
        Text(
            text = row.status,
            color = FvpColors.TextSecondary,
            fontSize = scale.settingsRowText,
            modifier = Modifier.testTag("settings_m3u_novelty_status_${row.sourceId}"),
        )
        if (row.preview != null) {
            Text(
                text = row.preview,
                color = FvpColors.TextPrimary,
                fontSize = scale.settingsRowText,
                modifier = Modifier.testTag("settings_m3u_novelty_preview_${row.sourceId}"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
            val fingerprint = row.fingerprint
            if (row.confirmLabel != null && fingerprint != null) {
                FvpPrimaryButton(
                    text = row.confirmLabel,
                    onClick = { onConfirm(fingerprint) },
                    scale = scale,
                    modifier = Modifier.testTag("settings_m3u_novelty_confirm_${row.sourceId}"),
                )
            }
            if (row.secondaryLabel != null) {
                FvpSecondaryButton(
                    text = row.secondaryLabel,
                    onClick = onSecondary,
                    scale = scale,
                    modifier = Modifier.testTag("settings_m3u_novelty_secondary_${row.sourceId}"),
                )
            }
        }
    }
}

/**
 * Menu della pressione lunga: "Sposta su" / "Sposta giù" e "Chiudi". Le voci di
 * spostamento sono disattivate ai bordi del gruppo (prime accese, ultime
 * spente); il focus parte dalla prima voce disponibile.
 */
@Composable
private fun M3uMoveDialog(
    source: Source,
    name: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    scale: UiScale,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDismiss: () -> Unit,
) {
    val upFocus = remember(source.id) { FocusRequester() }
    val downFocus = remember(source.id) { FocusRequester() }
    val closeFocus = remember(source.id) { FocusRequester() }
    LaunchedEffect(source.id) {
        withFrameNanos { }
        val target = when {
            canMoveUp -> upFocus
            canMoveDown -> downFocus
            else -> closeFocus
        }
        runCatching { target.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler { onDismiss() }
        Box(
            modifier = Modifier
                // Aperta dalla pressione lunga di OK: il rilascio del tasto ancora
                // premuto non deve attivare la prima voce.
                .ignoreHeldOkUntilReleased()
                .fillMaxSize()
                .background(FvpColors.Background.copy(alpha = 0.85f))
                .padding(scale.dp(32f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fvpGlassPanel(scale, 12f)
                    .padding(scale.dp(20f))
                    .testTag("settings_m3u_move_dialog"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(scale.dp(10f)),
            ) {
                Text(
                    text = "${source.label} · $name",
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(18f),
                    fontWeight = FontWeight.Bold,
                )
                FvpSecondaryButton(
                    text = SETTINGS_M3U_MOVE_UP,
                    onClick = onMoveUp,
                    scale = scale,
                    enabled = canMoveUp,
                    modifier = Modifier
                        .focusRequester(upFocus)
                        .testTag("settings_m3u_move_up"),
                )
                FvpSecondaryButton(
                    text = SETTINGS_M3U_MOVE_DOWN,
                    onClick = onMoveDown,
                    scale = scale,
                    enabled = canMoveDown,
                    modifier = Modifier
                        .focusRequester(downFocus)
                        .testTag("settings_m3u_move_down"),
                )
                FvpPrimaryButton(
                    text = SETTINGS_M3U_CLOSE,
                    onClick = onDismiss,
                    scale = scale,
                    modifier = Modifier
                        .focusRequester(closeFocus)
                        .testTag("settings_m3u_move_close"),
                )
            }
        }
    }
}
