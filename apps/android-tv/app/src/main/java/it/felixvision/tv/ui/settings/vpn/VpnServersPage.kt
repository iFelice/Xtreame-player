package it.felixvision.tv.ui.settings.vpn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import it.felixvision.tv.ui.components.*
import it.felixvision.tv.ui.settings.SettingsCardDimens
import it.felixvision.tv.ui.settings.vpnStatusLine
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.vpn.*

const val VPN_GUIDE_URL = "https://account.protonvpn.com"

private data class VpnGridEntry(val id: String, val content: @Composable () -> Unit)

/** TV-only server management. Configuration/crypto/backend work stays in the controller. */
@Composable
internal fun VpnServersPage(
    controller: VpnController,
    scale: UiScale,
    onToggle: () -> Unit,
    onSetup: () -> Unit,
    modifier: Modifier = Modifier,
    configureFocus: FocusRequester? = null,
    entryFocus: FocusRequester? = null,
) {
    val localFocus = remember { FocusRequester() }
    val addFocus = configureFocus ?: localFocus
    LaunchedEffect(Unit) {
        withFrameNanos { }
        (entryFocus ?: addFocus).requestFocus()
    }
    val servers by controller.servers.collectAsState()
    val active by controller.activeId.collectAsState()
    val state by controller.state.collectAsState()
    val trying by controller.tryingServer.collectAsState()
    var removing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<VpnServer?>(null) }
    var renaming by remember { mutableStateOf<VpnServer?>(null) }
    var guide by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(false) }
    var guideOpened by remember { mutableStateOf(controller.guideShown) }
    fun add() {
        if (servers.size >= VpnStore.MAX_SERVERS) limit = true
        else if (!guideOpened) { guideOpened = true; controller.markGuideShown(); guide = true }
        else onSetup()
    }
    fun backSelection() {
        if (selected.isNotEmpty()) selected = emptySet() else removing = false
    }
    BackHandler(removing) { backSelection() }
    Column(
        modifier.fillMaxSize().onPreviewKeyEvent {
            if (removing && it.key == Key.Back) {
                if (it.type == KeyEventType.KeyUp) backSelection()
                true
            } else false
        }.verticalScroll(rememberScrollState()).padding(
            horizontal = scale.dp(SettingsCardDimens.GRID_HORIZONTAL_PADDING_BASE),
            vertical = scale.dp(SettingsCardDimens.GRID_VERTICAL_PADDING_BASE),
        ),
        verticalArrangement = Arrangement.spacedBy(scale.dp(SettingsCardDimens.GRID_SPACING_BASE)),
    ) {
        Text("VPN", color = FvpColors.TextPrimary, fontSize = scale.sp(22f))
        if (servers.isEmpty()) Text("Nessuna configurazione", color = FvpColors.TextSecondary)
        if (removing) {
            Text(
                "Seleziona i server che vuoi rimuovere",
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(16f),
            )
        }
        val cards = mutableListOf<VpnGridEntry>()
        if (servers.isNotEmpty()) cards.add(VpnGridEntry("toggle") {
            VpnPageCard(
                text = if (state == VpnState.Off) "Accendi" else "Spegni",
                onClick = onToggle,
                scale = scale,
            )
        })
        servers.forEach { server ->
            cards.add(VpnGridEntry("server_${server.id}") {
                var held by remember(server.id) { mutableStateOf(false) }
                val status = if (server.id == active) " · Attivo · ${vpnStatusLine(state)}" else ""
                val attempt = if (state == VpnState.Connecting && trying != null) " · $trying" else ""
                VpnPageCard(
                    text = (if (server.id in selected) "✓ " else "") + server.name + status +
                        (if (server.id == active) attempt else ""),
                    onClick = {
                        if (!held) {
                            if (removing) selected = if (server.id in selected) selected - server.id else selected + server.id
                            else if (server.id != active) controller.activateServer(server.id)
                        }
                    },
                    scale = scale,
                    iconOrange = server.id == active && state is VpnState.Connected,
                    iconTag = "vpn_server_icon_${server.id}",
                    modifier = Modifier.onPreviewKeyEvent { event ->
                        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                        if (!ok || removing) false
                        else if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount > 0) {
                            if (!held) { held = true; menu = server }
                            true
                        } else if (event.type == KeyEventType.KeyUp && held) { held = false; true }
                        else { if (event.type == KeyEventType.KeyDown) held = false; false }
                    },
                )
            })
        }
        cards.add(VpnGridEntry("add") {
            VpnPageCard(
                text = "Aggiungi server",
                onClick = { add() },
                scale = scale,
                modifier = Modifier
                    .focusRequester(addFocus)
                    .then(if (entryFocus != null) Modifier.focusRequester(entryFocus) else Modifier),
            )
        })
        if (servers.isNotEmpty()) cards.add(VpnGridEntry("remove") {
            // Non rimuovere questa entry in modalità selezione: la sua
            // rimozione fa perdere il focus e nasconde lo stato della selezione.
            VpnPageCard("Rimuovi server", { if (!removing) removing = true }, scale)
        })
        if (selected.isNotEmpty()) cards.add(VpnGridEntry("remove_selected") {
            VpnPageCard("Rimuovi selezionati (${selected.size})", { confirm = true }, scale)
        })
        cards.add(VpnGridEntry("guide") {
            VpnPageCard("Guida", { guideOpened = true; controller.markGuideShown(); guide = true }, scale)
        })
        // Come nelle Impostazioni: quattro celle uguali, anche nell'ultima
        // riga incompleta. Con un server, Guida apre da sola la seconda riga.
        cards.chunked(SettingsCardDimens.CARDS_PER_ROW).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(scale.dp(SettingsCardDimens.GRID_SPACING_BASE)),
            ) {
                row.forEach { (id, content) ->
                    key(id) { Box(Modifier.weight(1f).testTag("vpn_grid_$id")) { content() } }
                }
                repeat(SettingsCardDimens.CARDS_PER_ROW - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (limit) VpnDialog(scale, { limit = false }) { focus ->
        Text(VpnStore.LIMIT_MESSAGE, color = FvpColors.TextPrimary)
        VpnPageCard("Chiudi", { limit = false }, scale, Modifier.focusRequester(focus))
    }
    if (confirm) VpnDialog(scale, { confirm = false }) { focus ->
        Text("Rimuovere ${selected.size} server?", color = FvpColors.TextPrimary)
        VpnPageCard("No", { confirm = false }, scale, Modifier.focusRequester(focus))
        VpnPageCard("Sì", {
            controller.removeServers(selected)
            selected = emptySet(); removing = false; confirm = false
        }, scale)
    }
    menu?.let { server ->
        VpnDialog(scale, { menu = null }) { focus ->
            Text(server.name, color = FvpColors.TextPrimary)
            VpnPageCard("Attiva", { controller.activateServer(server.id); menu = null }, scale, Modifier.focusRequester(focus))
            VpnPageCard("Rinomina", { renaming = server; menu = null }, scale)
        }
    }
    renaming?.let { server ->
        VpnRenameDialog(server.name, scale, { renaming = null }) { name ->
            controller.renameServer(server.id, name)
            renaming = null
        }
    }
    if (guide) VpnGuide(scale, onContinue = {
        guide = false
        if (servers.size >= VpnStore.MAX_SERVERS) limit = true else onSetup()
    }, onClose = { guide = false })
}

/**
 * Tutte le azioni della pagina VPN hanno l'aspetto delle card della griglia
 * Impostazioni: l'interruttore, le righe dei server, Aggiungi/Rimuovi, Guida e
 * i pulsanti dei dialoghi. Le righe dei server sono generate da una lista
 * dinamica, ma usano questo stesso composable: anche i server aggiunti dopo
 * nascono già con l'aspetto a card, senza casi speciali.
 *
 * Solo la grafica cambia: testi, callback, focus, selezione e stato [enabled]
 * restano quelli del chiamante. L'altezza e la larghezza seguono le misure
 * [SettingsCardDimens] usate dalla griglia, passando sempre da [UiScale].
 */
@Composable
private fun VpnPageCard(
    text: String,
    onClick: () -> Unit,
    scale: UiScale,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconOrange: Boolean = false,
    iconTag: String? = null,
) {
    VpnActionCard(
        text = text,
        onClick = onClick,
        scale = scale,
        enabled = enabled,
        iconOrange = iconOrange,
        iconTag = iconTag,
        modifier = modifier
            .fillMaxWidth()
            .height(scale.dp(SettingsCardDimens.HEIGHT_BASE)),
    )
}

@Composable
internal fun VpnRenameDialog(initialName: String, scale: UiScale, onClose: () -> Unit, onSave: (String) -> Unit) {
    val name = rememberTextFieldState(initialName)
    VpnDialog(scale, onClose) { focus ->
        FvpTextField("Nome server", name, "Nome server", scale, focusRequester = focus, openKeyboardOnOk = true,
            fieldTag = "vpn_server_name")
        VpnPageCard("Salva", { onSave(name.text.toString().trim()) }, scale,
            enabled = name.text.toString().trim().length in 1..30)
    }
}

@Composable
private fun VpnDialog(scale: UiScale, onClose: () -> Unit, content: @Composable ColumnScope.(FocusRequester) -> Unit) {
    val focus = remember { FocusRequester() }
    QuickLockDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { onClose() }
        LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
        Column(Modifier.fillMaxWidth(0.9f).ignoreHeldOkUntilReleased().onPreviewKeyEvent {
            if (it.key == Key.Back) {
                if (it.type == KeyEventType.KeyUp) onClose()
                true
            } else false
        }.background(FvpColors.Surface, RoundedCornerShape(scale.dp(12f))).padding(scale.dp(24f)),
            verticalArrangement = Arrangement.spacedBy(scale.dp(12f))) { content(focus) }
    }
}

@Composable
internal fun VpnGuide(scale: UiScale, onContinue: () -> Unit, onClose: () -> Unit) {
    VpnDialog(scale, onClose) { focus ->
        Text("Come aggiungere un server VPN", color = FvpColors.TextPrimary, fontSize = scale.sp(22f))
        Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(20f))) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(scale.dp(10f))) {
                listOf(
                    "Sul telefono inquadra il QR qui a destra e accedi al tuo account Proton VPN (va bene anche quello gratuito).",
                    "Apri Downloads, poi WireGuard configuration.",
                    "Dai un nome alla configurazione, scegli Android come piattaforma e un server, se il tuo piano lo consente. Premi Create, poi Download: il telefono salva un file .conf.",
                    "Premi Continua: sulla TV compare un secondo QR. Inquadralo con il telefono e scegli il file .conf appena scaricato.",
                ).forEachIndexed { i, text -> Text("${i + 1}. $text", color = FvpColors.TextPrimary, fontSize = scale.sp(15f)) }
                Text("Il piano gratuito di Proton consente una connessione alla volta: se la VPN è accesa anche su un altro dispositivo con lo stesso account, una delle due si interrompe.", color = FvpColors.TextSecondary, fontSize = scale.sp(14f))
            }
            VpnQrImage(VPN_GUIDE_URL, scale)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                FvpPrimaryButton(
                    text = "Continua",
                    onClick = onContinue,
                    scale = scale,
                    modifier = Modifier
                        .focusRequester(focus)
                        .testTag("vpn_guide_continue_button"),
                )
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                FvpSecondaryButton(
                    text = "Chiudi",
                    onClick = onClose,
                    scale = scale,
                    modifier = Modifier.testTag("vpn_guide_close_button"),
                )
            }
        }
    }
}
