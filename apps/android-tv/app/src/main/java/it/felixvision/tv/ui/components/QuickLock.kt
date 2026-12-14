package it.felixvision.tv.ui.components

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.playback.ChannelNumberInput
import it.felixvision.tv.data.protection.ProtectedContentData
import it.felixvision.tv.data.protection.QuickLockSequence

/** Una sessione per account; ogni finestra ha un proprio riconoscitore. */
internal class QuickLock(
    val enabled: () -> Boolean,
    private val perform: (QuickLock) -> Unit,
) {
    fun lock() = perform(this)
    var editor: Any? = null
    var restrictPlayer: ((ProtectedContentData?, Catalog?) -> Boolean)? = null
}

internal val LocalQuickLock = compositionLocalOf<QuickLock?> { null }
internal val LocalLockBadge = compositionLocalOf { false }

@Composable
internal fun Modifier.quickLockKeys(): Modifier {
    val shortcut = LocalQuickLock.current ?: return this
    val sequence = remember(shortcut) { QuickLockSequence() }
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        if (shortcut.editor != null || !shortcut.enabled()) {
            sequence.reset()
            return@onPreviewKeyEvent false
        }
        val digit = ChannelNumberInput.digitFromKeyCode(key.keyCode)
        if (!sequence.press(digit, key.eventTime, key.repeatCount != 0)) return@onPreviewKeyEvent false
        shortcut.lock()
        true
    }
}

/** PIN e campi modificabili ricevono sempre tutte le cifre. */
@Composable
internal fun Modifier.excludeQuickLock(): Modifier {
    val shortcut = LocalQuickLock.current ?: return this
    val token = remember { Any() }
    fun clear() { if (shortcut.editor === token) shortcut.editor = null }
    DisposableEffect(shortcut) { onDispose { clear() } }
    return onFocusChanged { if (it.hasFocus) shortcut.editor = token else clear() }
}

/** Ripartire dal catalogo filtrato elimina dettagli, anteprime e numeri in attesa.
 * Il player vive fuori da questa chiave per non riavviare i contenuti consentiti. */
@Composable
internal fun QuickLockHost(tick: Int, playerOpen: Boolean, scale: UiScale, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().catalogShortcutKeys().quickLockKeys()) {
        key(tick) { content() }
        if (!playerOpen) LockBadge(scale, Modifier.align(Alignment.BottomEnd))
    }
}

/** Dialog ha una finestra Android separata: non attraversa il preview della Home. */
@Composable
internal fun QuickLockDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest, properties) {
        Box(Modifier.catalogShortcutKeys().quickLockKeys(), propagateMinConstraints = true) { content() }
    }
}

@Composable
internal fun LockBadge(scale: UiScale, modifier: Modifier = Modifier) {
    if (!LocalLockBadge.current) return
    Canvas(
        modifier.padding(scale.dp(24f)).size(scale.dp(44f))
            .background(Color.Black.copy(alpha = 0.8f), CircleShape).testTag("quick_lock_badge"),
    ) {
        val u = size.minDimension / 44f
        drawRoundRect(Color.White, Offset(13 * u, 20 * u), Size(18 * u, 14 * u), CornerRadius(3 * u))
        drawRoundRect(Color.White, Offset(16 * u, 11 * u), Size(12 * u, 18 * u), CornerRadius(6 * u), style = Stroke(3 * u))
        drawCircle(Color.Black, 2 * u, Offset(22 * u, 26 * u))
    }
}
