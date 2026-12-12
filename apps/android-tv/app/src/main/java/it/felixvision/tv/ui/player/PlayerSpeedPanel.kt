package it.felixvision.tv.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.Text
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.delay

/** Due livelli alternativi: nessuna finestra opaca o oscuramento sul video. */
@Composable
internal fun PlayerSpeedPanel(
    panel: SpeedPanel,
    current: Int,
    scale: UiScale,
    onCustomize: () -> Unit,
    onPreview: (Int) -> Unit,
    onConfirm: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    var returnToCustom by remember { mutableStateOf(false) }
    LaunchedEffect(panel) {
        withFrameNanos { }
        focus.requestFocus()
    }
    Column(
        modifier = modifier
            .padding(end = scale.dp(28f))
            .width(scale.dp(210f).coerceAtLeast(165.dp))
            .playerOverlay(scale)
            .padding(scale.dp(14f))
            .testTag("player_speed_panel"),
        verticalArrangement = Arrangement.spacedBy(scale.dp(6f)),
    ) {
        Text(
            text = if (panel == SpeedPanel.CUSTOM) "Personalizza" else "Velocità",
            fontSize = scale.sp(18f),
            color = FvpColors.TextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        if (panel == SpeedPanel.CUSTOM) {
            CustomSpeed(current, scale, focus, onPreview, onConfirm)
        } else {
            val options = PlaybackSpeed.presets + listOf<Int?>(null)
            val selected = current.takeIf { it in PlaybackSpeed.presets }
            val initial = if (returnToCustom) null else selected
            options.forEach { option ->
                DenseListItem(
                    selected = option == selected,
                    onClick = {
                        if (option == null) {
                            returnToCustom = true
                            onCustomize()
                        } else {
                            onConfirm(option)
                        }
                    },
                    headlineContent = {
                        Text(
                            text = (if (option == selected) "✓ " else "") +
                                (option?.let(PlaybackSpeed::label) ?: "Personalizza"),
                            maxLines = 1,
                            fontSize = scale.sp(15f),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(scale.dp(40f).coerceAtLeast(32.dp))
                        .then(if (option == initial) Modifier.focusRequester(focus) else Modifier)
                        .testTag("player_speed_${option ?: "custom"}"),
                    colors = formatColors(),
                    scale = ListItemDefaults.scale(focusedScale = 1.03f),
                    border = ListItemDefaults.border(
                        focusedBorder = Border(BorderStroke(2.dp, FvpColors.GreenFocus)),
                    ),
                    shape = ListItemDefaults.shape(shape = RoundedCornerShape(scale.dp(8f))),
                )
            }
        }
    }
}

@Composable
private fun CustomSpeed(
    current: Int,
    scale: UiScale,
    focus: FocusRequester,
    onPreview: (Int) -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var draft by remember { mutableIntStateOf(current) }
    var lastPreview by remember { mutableIntStateOf(current) }
    val preview by rememberUpdatedState(onPreview)
    // Cambio del numero o chiusura del pannello annullano l'anteprima in attesa.
    LaunchedEffect(draft) {
        val value = draft
        if (value == lastPreview) return@LaunchedEffect
        delay(PlaybackSpeed.PREVIEW_DELAY_MILLIS)
        if (value == draft) {
            preview(value)
            lastPreview = value
        }
    }
    fun adjust(delta: Int) { draft = PlaybackSpeed.clamp(draft + delta) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FvpColors.SurfaceElevated, RoundedCornerShape(scale.dp(8f)))
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                // Chiudi al rilascio: lo stesso OK non deve riaprire Velocità
                // quando il focus torna sul pulsante della barra.
                if (event.key == Key.Enter || event.key == Key.DirectionCenter) {
                    if (event.type == KeyEventType.KeyUp) onConfirm(draft)
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> adjust(-1)
                    Key.DirectionRight -> adjust(1)
                    Key.DirectionUp, Key.DirectionDown -> Unit
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusable()
            .testTag("player_speed_stepper"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpeedStep("−", draft > PlaybackSpeed.MIN, scale) { adjust(-1) }
        Text(
            text = PlaybackSpeed.label(draft),
            fontSize = scale.sp(21f),
            fontWeight = FontWeight.Bold,
            color = FvpColors.TextPrimary,
            modifier = Modifier.testTag("player_speed_value"),
        )
        SpeedStep("+", draft < PlaybackSpeed.MAX, scale) { adjust(1) }
    }
    Text(
        text = "OK · Conferma",
        color = FvpColors.TextPrimary,
        fontSize = scale.sp(13f),
        modifier = Modifier.focusProperties { canFocus = false }.clickable { onConfirm(draft) },
    )
}

@Composable
private fun SpeedStep(label: String, enabled: Boolean, scale: UiScale, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = scale.sp(22f),
        fontWeight = FontWeight.Bold,
        color = if (enabled) FvpColors.GreenFocus else FvpColors.TextSecondary,
        modifier = Modifier
            .focusProperties { canFocus = false }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(scale.dp(12f)),
    )
}
