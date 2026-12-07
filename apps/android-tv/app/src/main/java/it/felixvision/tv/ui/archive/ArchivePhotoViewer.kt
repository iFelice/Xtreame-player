package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Text
import it.felixvision.tv.data.archive.ArchiveCredentials
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.fvpGlassPanel
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.delay

/** Tag di test del visualizzatore, del nome, della posizione e degli avvisi. */
const val ARCHIVE_VIEWER_TAG = "archive_photo_viewer"
const val ARCHIVE_VIEWER_NAME_TAG = "archive_photo_name"
const val ARCHIVE_VIEWER_POSITION_TAG = "archive_photo_position"
const val ARCHIVE_VIEWER_MESSAGE_TAG = "archive_photo_message"
const val ARCHIVE_VIEWER_IMAGE_TAG = "archive_photo_image"
const val ARCHIVE_VIEWER_SLIDESHOW_TAG = "archive_photo_slideshow"
const val ARCHIVE_VIEWER_INTERVAL_TAG = "archive_photo_interval"

/** Avviso non bloccante quando una foto non si decodifica. */
const val ARCHIVE_PHOTO_ERROR_MESSAGE = "Questa foto non si apre: passo alla successiva"

/** Quanto resta a schermo l'avviso di una foto non leggibile. */
const val ARCHIVE_PHOTO_ERROR_MILLIS = 1_200L

/**
 * Visualizzatore delle foto dell'archivio: una foto alla volta, a schermo
 * intero, decodificata ridimensionata ([ArchivePhotoLoader]) e con il
 * precaricamento della successiva e della precedente.
 *
 * Tasti:
 * - **destra / sinistra**: foto avanti e indietro nella cartella (ai bordi si
 *   ferma, non gira in tondo) e la presentazione si ferma;
 * - **su / giù**: intervallo della presentazione fra 3, 5, 10 e 30 secondi;
 * - **OK**: avvia o ferma la presentazione automatica; a fine cartella la
 *   presentazione si ferma;
 * - **Indietro**: torna all'elenco con il focus sulla foto appena vista.
 *
 * Lo stato della presentazione ([SlideshowState]) e i passi ([SlideshowStep],
 * [PhotoStep]) sono puri: nei test il tempo si simula con `mainClock`.
 */
@Composable
fun ArchivePhotoViewer(
    photos: List<ArchiveEntry>,
    startIndex: Int,
    credentials: ArchiveCredentials,
    loader: ArchivePhotoLoader,
    slideshowSeconds: Int,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onSlideshowSecondsChange: (Int) -> Unit = {},
    onBack: (Int) -> Unit = {},
    onFocusReturn: (ArchiveEntry) -> Unit = {},
) {
    var index by remember(photos) {
        mutableIntStateOf(startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)))
    }
    // La presentazione parte sempre ferma; l'intervallo è quello salvato.
    var slideshow by remember(slideshowSeconds) {
        mutableStateOf(SlideshowState(running = false, intervalSeconds = slideshowSeconds))
    }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    val current = photos.getOrNull(index)
    val latestOnFocusReturn by rememberUpdatedState(onFocusReturn)
    val latestOnBack by rememberUpdatedState(onBack)
    val rootFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { rootFocus.requestFocus() }
    }

    // Uscita: la memoria delle foto caricate torna libera subito.
    DisposableEffect(loader) {
        onDispose { loader.release() }
    }

    /** Ferma la presentazione e torna all'elenco, ricordando la foto vista. */
    fun leave() {
        slideshow = if (slideshow.running) slideshow.stopped() else slideshow
        current?.let { latestOnFocusReturn(it) }
        latestOnBack(index)
    }

    // Caricamento della foto corrente, con il precaricamento delle vicine.
    LaunchedEffect(current?.url, reloadTick) {
        val entry = current ?: return@LaunchedEffect
        val loaded = loader.load(entry, credentials)
        bitmap = loaded
        if (loaded == null) {
            // Errore di decodifica: avviso non bloccante e si passa alla
            // successiva, senza crash.
            message = ARCHIVE_PHOTO_ERROR_MESSAGE
            val next = SlideshowStep.next(index, photos.size)
            delay(ARCHIVE_PHOTO_ERROR_MILLIS)
            message = null
            if (next == null) {
                slideshow = slideshow.stopped()
            } else {
                index = next
            }
            return@LaunchedEffect
        }
        val neighbours = listOfNotNull(
            photos.getOrNull(index + 1),
            photos.getOrNull(index - 1),
        )
        if (neighbours.isNotEmpty()) loader.preload(neighbours, credentials)
    }

    // Presentazione automatica: un passo ogni intervallo, fino all'ultima foto.
    LaunchedEffect(slideshow.running, slideshow.intervalSeconds, index, photos.size) {
        if (!slideshow.running) return@LaunchedEffect
        delay(SlideshowState.intervalMillis(slideshow.intervalSeconds))
        val next = SlideshowStep.next(index, photos.size)
        when (next) {
            null -> slideshow = slideshow.stopped()
            else -> index = next
        }
    }

    /** Su/Giù sull'intervallo: la scelta si salva e vale dal passo successivo. */
    fun changeInterval(step: Int) {
        val position = SlideshowState.CHOICES.indexOf(slideshow.intervalSeconds)
            .let { if (it < 0) SlideshowState.CHOICES.indexOf(SlideshowState.DEFAULT_INTERVAL_SECONDS) else it }
        val next = (position + step).coerceIn(0, SlideshowState.CHOICES.lastIndex)
        val seconds = SlideshowState.CHOICES[next]
        if (seconds == slideshow.intervalSeconds) return
        slideshow = slideshow.withInterval(seconds)
        onSlideshowSecondsChange(seconds)
    }

    // Riserva per il dispositivo vero: Indietro chiude anche se il focus è
    // uscito dal visualizzatore.
    BackHandler(enabled = true) { leave() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                // Indietro: la pressione si consuma e l'azione scatta al
                // rilascio, come nelle altre finestre dell'app.
                if (event.key == Key.Back) {
                    return@onPreviewKeyEvent when (event.type) {
                        KeyEventType.KeyDown -> true
                        KeyEventType.KeyUp -> {
                            leave()
                            true
                        }
                        else -> false
                    }
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight -> {
                        slideshow = slideshow.stopped()
                        val target = PhotoStep.next(index, photos.size)
                        if (target != index) index = target
                        true
                    }
                    Key.DirectionLeft -> {
                        slideshow = slideshow.stopped()
                        val target = PhotoStep.previous(index, photos.size)
                        if (target != index) index = target
                        true
                    }
                    Key.DirectionUp -> {
                        changeInterval(1)
                        true
                    }
                    Key.DirectionDown -> {
                        changeInterval(-1)
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        slideshow = slideshow.toggle()
                        true
                    }
                    else -> false
                }
            }
            .testTag(ARCHIVE_VIEWER_TAG),
    ) {
        bitmap?.let { image ->
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = current?.name.orEmpty(),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(ARCHIVE_VIEWER_IMAGE_TAG),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(scale.dp(24f))
                .fvpGlassPanel(scale, 10f)
                .padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
            verticalArrangement = Arrangement.spacedBy(scale.dp(2f)),
        ) {
            Text(
                text = current?.name.orEmpty(),
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .widthIn(max = scale.dp(560f))
                    .testTag(ARCHIVE_VIEWER_NAME_TAG),
            )
            Text(
                text = ArchivePath.positionLabel(index, photos.size),
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
                modifier = Modifier.testTag(ARCHIVE_VIEWER_POSITION_TAG),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = scale.dp(20f))
                .fvpGlassPanel(scale, 10f)
                .padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
            horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = slideshowLabel(slideshow),
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
                modifier = Modifier.testTag(ARCHIVE_VIEWER_SLIDESHOW_TAG),
            )
            Text(
                text = intervalLabel(slideshow.intervalSeconds),
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(13f),
                modifier = Modifier.testTag(ARCHIVE_VIEWER_INTERVAL_TAG),
            )
        }

        message?.let { text ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(scale.dp(24f))
                    .fvpGlassPanel(scale, 10f)
                    .padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
            ) {
                Text(
                    text = text,
                    color = FvpColors.Error,
                    fontSize = scale.sp(13f),
                    modifier = Modifier.testTag(ARCHIVE_VIEWER_MESSAGE_TAG),
                )
            }
        }
    }

}

/** Testo dello stato della presentazione. */
fun slideshowLabel(state: SlideshowState): String =
    if (state.running) "Presentazione in corso" else "Presentazione ferma"

/** Testo dell'intervallo: "Ogni 5 s". */
fun intervalLabel(seconds: Int): String = "Ogni $seconds s"
