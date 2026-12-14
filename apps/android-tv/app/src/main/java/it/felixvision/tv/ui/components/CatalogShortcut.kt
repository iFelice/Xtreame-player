package it.felixvision.tv.ui.components

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import it.felixvision.tv.data.playback.ChannelNumberInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Riconoscitore indipendente per ogni finestra Android. */
internal class CatalogShortcutSequence {
    private var zeroReleasedAt: Long? = null
    fun zeroReleased(time: Long) { zeroReleasedAt = time }
    fun reset() { zeroReleasedAt = null }
    fun takeBack(time: Long): Boolean {
        val zero = zeroReleasedAt
        reset()
        return zero != null && time >= zero && time - zero <= 2_000L
    }
}

internal class CatalogShortcut(val enabled: () -> Boolean, val run: () -> Unit)
internal val LocalCatalogShortcut = compositionLocalOf<CatalogShortcut?> { null }
// Il visualizzatore foto è una finestra separata dalla schermata principale.
internal val LocalCatalogShortcutExcluded = compositionLocalOf { false }

@Composable
internal fun Modifier.catalogShortcutKeys(): Modifier {
    val shortcut = LocalCatalogShortcut.current ?: return this
    val excluded = LocalCatalogShortcutExcluded.current
    val quickLock = LocalQuickLock.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val state = remember(shortcut) { CatalogShortcutWindow() }
    DisposableEffect(state) { onDispose { state.job?.cancel() } }
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (state.replaying) return@onPreviewKeyEvent false
        if (state.backDown != null) {
            if (key.keyCode != KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
            if (key.action == KeyEvent.ACTION_UP) {
                state.job?.cancel()
                val down = state.backDown
                state.backDown = null
                if (!state.triggered && down != null && !key.isCanceled) {
                    // Una pressione breve deve mantenere esattamente il normale
                    // percorso Indietro della finestra, inclusi i suoi BackHandler.
                    state.replaying = true
                    try {
                        view.rootView.dispatchKeyEvent(down)
                        view.rootView.dispatchKeyEvent(key)
                    } finally {
                        state.replaying = false
                    }
                }
                state.triggered = false
            }
            return@onPreviewKeyEvent true
        }
        if (excluded || quickLock?.editor != null || !shortcut.enabled()) {
            state.sequence.reset()
            state.zeroDown = false
            return@onPreviewKeyEvent false
        }
        val digit = ChannelNumberInput.digitFromKeyCode(key.keyCode)
        if (key.action == KeyEvent.ACTION_UP && digit == 0) {
            if (state.zeroDown && !key.isCanceled) state.sequence.zeroReleased(key.eventTime)
            state.zeroDown = false
        } else if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
            state.zeroDown = digit == 0
            if (key.keyCode == KeyEvent.KEYCODE_BACK && state.sequence.takeBack(key.eventTime)) {
                state.backDown = key
                state.triggered = false
                state.job = scope.launch {
                    delay(1_000L)
                    if (!excluded && quickLock?.editor == null && shortcut.enabled() && state.backDown != null) {
                        state.triggered = true
                        // Il popup prende il focus prima del rilascio: non lasciare
                        // una pressione pendente nella finestra sottostante.
                        state.backDown = null
                        shortcut.run()
                    }
                }
                return@onPreviewKeyEvent true
            }
            if (digit != 0) state.sequence.reset()
        }
        false
    }
}

private class CatalogShortcutWindow {
    val sequence = CatalogShortcutSequence()
    var zeroDown = false
    var backDown: KeyEvent? = null
    var triggered = false
    var replaying = false
    var job: Job? = null
}
