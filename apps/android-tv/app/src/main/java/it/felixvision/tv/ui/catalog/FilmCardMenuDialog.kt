package it.felixvision.tv.ui.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.Text
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors

/** Tag della finestra dei comandi di una card film. */
const val FILM_CARD_MENU_TAG = "film_card_menu"

/** Tag della riga Preferiti (aggiunge o toglie). */
const val FILM_CARD_MENU_FAVORITE_TAG = "film_card_menu_favorite"

/** Tag della riga Visto / non visto. */
const val FILM_CARD_MENU_WATCHED_TAG = "film_card_menu_watched"

/** Testi della finestra dei comandi. */
object FilmCardMenuTexts {
    const val FAVORITE_ADD = "★ Aggiungi ai Preferiti"
    const val FAVORITE_REMOVE = "★ Rimuovi dai Preferiti"
    const val WATCHED = "Segna come visto"
    const val UNWATCHED = "Segna come non visto"
}

/**
 * Finestra dei comandi di una card film, aperta dalla pressione lunga di OK.
 *
 * Serve alle voci delle liste M3U: lì OK avvia subito il video, quindi la
 * scheda di dettaglio non si apre mai e i suoi due comandi — Preferiti e
 * Visto/non visto — resterebbero irraggiungibili. Il menù offre esattamente
 * quei due comandi, con l'etichetta che dice cosa succede adesso (aggiunge o
 * toglie, segna o toglie il segno). Indietro chiude senza cambiare nulla.
 *
 * Le voci dell'account Xtream non passano di qui: la loro scheda di dettaglio
 * ha già i due pulsanti e la pressione lunga resta il Preferiti immediato.
 */
@Composable
fun FilmCardMenuDialog(
    title: String,
    isFavorite: Boolean,
    isWatched: Boolean,
    scale: UiScale,
    onToggleFavorite: () -> Unit,
    onToggleWatched: () -> Unit,
    onDismiss: () -> Unit,
) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { initialFocus.requestFocus() }
    }

    QuickLockDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler { onDismiss() }
        Box(
            modifier = Modifier
                .closeOnBack(onDismiss)
                .fillMaxSize()
                .background(FvpColors.Background.copy(alpha = 0.85f))
                .padding(scale.dp(32f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(scale.dp(480f))
                    .background(FvpColors.Surface, shape = RoundedCornerShape(scale.dp(12f)))
                    .padding(scale.dp(20f))
                    .testTag(FILM_CARD_MENU_TAG),
                verticalArrangement = Arrangement.spacedBy(scale.dp(10f)),
            ) {
                Text(
                    text = title,
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(20f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FilmCardMenuRow(
                    text = if (isFavorite) FilmCardMenuTexts.FAVORITE_REMOVE else FilmCardMenuTexts.FAVORITE_ADD,
                    tag = FILM_CARD_MENU_FAVORITE_TAG,
                    scale = scale,
                    focusRequester = initialFocus,
                    onClick = onToggleFavorite,
                )
                FilmCardMenuRow(
                    text = if (isWatched) FilmCardMenuTexts.UNWATCHED else FilmCardMenuTexts.WATCHED,
                    tag = FILM_CARD_MENU_WATCHED_TAG,
                    scale = scale,
                    focusRequester = null,
                    onClick = onToggleWatched,
                )
            }
        }
    }
}

@Composable
private fun FilmCardMenuRow(
    text: String,
    tag: String,
    scale: UiScale,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    DenseListItem(
        selected = false,
        onClick = onClick,
        headlineContent = {
            Text(text = text, color = FvpColors.TextSecondary)
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        colors = ListItemDefaults.colors(
            containerColor = FvpColors.Surface,
            contentColor = FvpColors.TextSecondary,
            focusedContainerColor = FvpColors.SurfaceElevated,
            focusedContentColor = FvpColors.TextPrimary,
        ),
        border = ListItemDefaults.border(
            focusedBorder = Border(BorderStroke(scale.dp(2f), FvpColors.GreenFocus)),
        ),
        shape = ListItemDefaults.shape(shape = RoundedCornerShape(scale.dp(8f))),
        scale = ListItemDefaults.scale(focusedScale = 1.04f),
    )
}
