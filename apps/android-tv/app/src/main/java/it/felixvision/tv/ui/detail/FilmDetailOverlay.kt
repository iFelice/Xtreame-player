@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package it.felixvision.tv.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import it.felixvision.tv.data.catalog.VodInfoResponse
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.progress.WatchRules
import it.felixvision.tv.ui.components.CatalogPosterImage
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.launch

@Composable
fun FilmDetailOverlay(
    film: VodStream,
    info: VodInfoResponse?,
    isLoading: Boolean,
    error: String?,
    scale: UiScale,
    isFavorite: Boolean,
    contentFocusRequester: FocusRequester,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRetry: () -> Unit,
    isWatched: Boolean = false,
    /** Durata nota (millisecondi) per "Segna come visto"; 0 se sconosciuta. */
    onToggleWatched: (Long) -> Unit = {},
    refocusTick: Int = 0,
    modifier: Modifier = Modifier,
    rootTestTag: String = "film_detail_root"
) {
    val playFocus = remember { FocusRequester() }
    val readMoreFocus = remember { FocusRequester() }
    var showPlotDialog by remember { mutableStateOf(false) }
    var hasOverflow by remember { mutableStateOf(false) }

    val plotText = info?.info?.plot?.takeIf { it.isNotBlank() } ?: ""
    val yearText = info?.info?.releasedate?.takeIf { it.isNotBlank() } ?: film.year
    val durationText = info?.info?.duration?.takeIf { it.isNotBlank() }
    val ratingText = info?.info?.rating?.takeIf { it.isNotBlank() }
    val knownDurationMillis = WatchRules.durationMillis(
        durationSecs = info?.info?.durationSecs,
        durationText = info?.info?.duration,
    )

    LaunchedEffect(Unit) {
        playFocus.requestFocus()
    }

    // Al ritorno dal player il focus torna su "Riproduci".
    LaunchedEffect(refocusTick) {
        if (refocusTick > 0) {
            withFrameNanos { }
            playFocus.requestFocus()
        }
    }

    LaunchedEffect(showPlotDialog) {
        if (!showPlotDialog) {
            withFrameNanos { }
            if (hasOverflow) {
                readMoreFocus.requestFocus()
            }
        }
    }

    QuickLockDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        BackHandler { onDismiss() }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(FvpColors.Background.copy(alpha = 0.85f))
                .padding(scale.dp(28f))
                .testTag(rootTestTag),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(scale.dp(16f)))
                    .background(FvpColors.Surface)
                    .padding(scale.dp(18f))
                    .fillMaxWidth(0.86f)
                    .heightIn(max = scale.dp(560f))
                    .testTag("film_detail_content"),
                verticalArrangement = Arrangement.spacedBy(scale.dp(8f))
            ) {
                Text(
                    text = info?.info?.name?.takeIf { it.isNotBlank() } ?: film.name,
                    color = FvpColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = scale.sp(20f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_title")
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(10f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FvpPrimaryButton(
                        text = "Riproduci",
                        onClick = onPlay,
                        scale = scale,
                        modifier = Modifier
                            .focusRequester(playFocus)
                            .testTag("detail_play")
                    )
                    FvpSecondaryButton(
                        text = if (isFavorite) "★ Rimuovi dai Preferiti" else "★ Aggiungi ai Preferiti",
                        onClick = onToggleFavorite,
                        scale = scale,
                        modifier = Modifier.testTag("detail_favorite")
                    )
                    FvpSecondaryButton(
                        text = if (isWatched) "Segna come non visto" else "Segna come visto",
                        onClick = { onToggleWatched(knownDurationMillis) },
                        scale = scale,
                        modifier = Modifier.testTag("detail_watched")
                    )
                    FvpSecondaryButton(
                        text = "Chiudi",
                        onClick = onDismiss,
                        scale = scale,
                        modifier = Modifier.testTag("detail_close")
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(14f)),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .width(scale.dp(160f))
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(scale.dp(10f)))
                            .background(FvpColors.SurfaceElevated)
                    ) {
                        CatalogPosterImage(
                            imageUrl = film.streamIcon ?: info?.info?.movieImage,
                            title = film.name,
                            scale = scale,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(scale.dp(6f))
                    ) {
                        when {
                            isLoading -> {
                                Text(
                                    text = "Caricamento...",
                                    color = FvpColors.TextSecondary,
                                    modifier = Modifier.testTag("detail_loading")
                                )
                            }
                            error != null -> {
                                Text(
                                    text = "Informazioni non disponibili",
                                    color = FvpColors.TextSecondary,
                                    modifier = Modifier.testTag("detail_error")
                                )
                                FvpSecondaryButton(
                                    text = "Riprova",
                                    onClick = onRetry,
                                    scale = scale,
                                    modifier = Modifier.testTag("detail_retry")
                                )
                            }
                            else -> {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    yearText?.let {
                                        Text(text = "Anno: $it", color = FvpColors.TextSecondary, fontSize = scale.sp(13f))
                                    }
                                    durationText?.let {
                                        Text(text = "Durata: $it", color = FvpColors.TextSecondary, fontSize = scale.sp(13f))
                                    }
                                    ratingText?.let {
                                        Text(text = "Valutazione: $it", color = FvpColors.TextSecondary, fontSize = scale.sp(13f))
                                    }
                                }
                                if (plotText.isNotBlank()) {
                                    Text(
                                        text = plotText,
                                        color = FvpColors.TextSecondary,
                                        fontSize = scale.sp(14f),
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis,
                                        onTextLayout = { result ->
                                            hasOverflow = result.hasVisualOverflow
                                        },
                                        modifier = Modifier.testTag("detail_plot")
                                    )
                                    if (hasOverflow) {
                                        FvpSecondaryButton(
                                            text = "Leggi tutto",
                                            onClick = { showPlotDialog = true },
                                            scale = scale,
                                            modifier = Modifier
                                                .focusRequester(readMoreFocus)
                                                .testTag("detail_read_more")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showPlotDialog) {
            PlotDialog(
                title = info?.info?.name?.takeIf { it.isNotBlank() } ?: film.name,
                plotText = plotText,
                scale = scale,
                onClose = { showPlotDialog = false }
            )
        }
    }
}

@Composable
private fun PlotDialog(
    title: String,
    plotText: String,
    scale: UiScale,
    onClose: () -> Unit
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val halfViewportPx = with(density) { scale.dp(180f).toPx() }
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { closeFocus.requestFocus() }

    QuickLockDialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        BackHandler { onClose() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(FvpColors.Background.copy(alpha = 0.85f))
                .padding(scale.dp(24f))
                .testTag("detail_plot_dialog")
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> {
                            if (scrollState.canScrollForward) {
                                scope.launch { scrollState.animateScrollBy(halfViewportPx) }
                                true
                            } else false
                        }
                        Key.DirectionUp -> {
                            if (scrollState.canScrollBackward) {
                                scope.launch { scrollState.animateScrollBy(-halfViewportPx) }
                                true
                            } else false
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(scale.dp(16f)))
                    .background(FvpColors.Surface)
                    .padding(scale.dp(20f))
                    .fillMaxWidth(0.84f)
                    .heightIn(max = scale.dp(520f)),
                verticalArrangement = Arrangement.spacedBy(scale.dp(12f))
            ) {
                Text(
                    text = title,
                    color = FvpColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = scale.sp(18f),
                    modifier = Modifier.testTag("detail_plot_dialog_title")
                )
                Text(
                    text = plotText,
                    color = FvpColors.TextSecondary,
                    fontSize = scale.sp(15f),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                        .testTag("detail_plot_full")
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FvpSecondaryButton(
                        text = "Chiudi",
                        onClick = onClose,
                        scale = scale,
                        modifier = Modifier
                            .focusRequester(closeFocus)
                            .testTag("detail_plot_dialog_close")
                    )
                }
            }
        }
    }
}
