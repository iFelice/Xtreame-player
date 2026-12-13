package it.felixvision.tv.ui.archive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.Archives
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.fvpGlassPanel
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsRowSpacing

/**
 * Finestra di scelta dell'archivio, sullo stile della scelta della sorgente in
 * Film: un pulsante per ogni archivio abilitato, con il nome dell'archivio, e
 * "Annulla".
 *
 * Indietro la chiude: la pressione si consuma sulla radice e l'azione scatta
 * al rilascio, con [BackHandler] come riserva per il dispositivo vero. La
 * finestra ha una sola forma (contenitore e bordo).
 */
@Composable
internal fun ArchiveSwitchDialog(
    archives: List<Archive>,
    scale: UiScale,
    onSelect: (Archive) -> Unit,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    var focusRequested by remember { mutableStateOf(false) }

    LaunchedEffect(archives) {
        if (!focusRequested) {
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
            focusRequested = true
        }
    }

    QuickLockDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.activity.compose.BackHandler { onDismiss() }
        Column(
            modifier = Modifier
                .fvpGlassPanel(scale, 14f)
                .padding(scale.dp(20f))
                .width(scale.dp(DIALOG_WIDTH_BASE))
                .testTag(ARCHIVE_SWITCH_DIALOG_TAG)
                .onPreviewKeyEvent { event ->
                    if (event.key != Key.Back) return@onPreviewKeyEvent false
                    when (event.type) {
                        KeyEventType.KeyDown -> true
                        KeyEventType.KeyUp -> {
                            onDismiss()
                            true
                        }
                        else -> false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = ARCHIVE_SWITCH_TITLE,
                color = FvpColors.TextPrimary,
                fontSize = MaterialTheme.typography.titleSmall.fontSize,
                fontWeight = FontWeight.Bold,
            )
            // Al massimo tre archivi: una colonna pigra con chiave stabile, così
            // il focus non salta quando l'elenco si ricompone.
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(scale.dp(6f)),
            ) {
                items(items = archives, key = { it.id }) { item ->
                    FvpPrimaryButton(
                        text = Archives.displayName(item),
                        onClick = { onSelect(item) },
                        scale = scale,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (item.id == archives.first().id) Modifier.focusRequester(firstFocus) else Modifier)
                            .testTag(archiveChoiceTag(item.id)),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FvpSecondaryButton(
                    text = ARCHIVE_CANCEL_LABEL,
                    onClick = onDismiss,
                    scale = scale,
                    modifier = Modifier.testTag(ARCHIVE_CANCEL_TAG),
                )
            }
        }
    }
}

/** Larghezza della finestra, in unità di progetto. */
private const val DIALOG_WIDTH_BASE = 420f
