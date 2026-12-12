package it.felixvision.tv.ui.archive

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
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

/** Asset caricata e URL della foto a cui appartiene. */
private data class LoadedArchivePhoto(val url: String, val asset: ArchivePhotoAsset)

private enum class ArchivePhotoAction { ZOOM_IN, ZOOM_OUT, ROTATE_CLOCKWISE, ROTATE_COUNTERCLOCKWISE }

private fun archivePhotoActionForKeyCode(keyCode: Int): ArchivePhotoAction? = when (keyCode) {
    AndroidKeyEvent.KEYCODE_PROG_RED,
    AndroidKeyEvent.KEYCODE_ZOOM_IN,
    AndroidKeyEvent.KEYCODE_PLUS -> ArchivePhotoAction.ZOOM_IN

    AndroidKeyEvent.KEYCODE_PROG_GREEN,
    AndroidKeyEvent.KEYCODE_ZOOM_OUT,
    AndroidKeyEvent.KEYCODE_MINUS -> ArchivePhotoAction.ZOOM_OUT

    AndroidKeyEvent.KEYCODE_PROG_BLUE,
    AndroidKeyEvent.KEYCODE_R -> ArchivePhotoAction.ROTATE_CLOCKWISE

    AndroidKeyEvent.KEYCODE_PROG_YELLOW,
    AndroidKeyEvent.KEYCODE_Q -> ArchivePhotoAction.ROTATE_COUNTERCLOCKWISE

    else -> null
}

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
 * - **destra / sinistra**: cambiano foto; con zoom attivo spostano l'immagine;
 * - **su / giù**: mostrano i comandi, poi cambiano l'intervallo; con zoom attivo spostano l'immagine;
 * - **OK**: avvia o ferma la presentazione, oppure ripristina l'immagine
 *   trasformata; a fine cartella la presentazione si ferma;
 * - **rosso / verde** (o **+ / −**): zoom avanti e indietro;
 * - **blu / giallo** (o **R / Q**): rotazione di 90 gradi;
 * - **doppio tocco / pinch**: zoom e rotazione su schermi touch;
 * - **Indietro**: torna all'elenco e ripristina il focus sulla foto appena vista.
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
    var slideshow by remember(photos) {
        mutableStateOf(SlideshowState(running = false, intervalSeconds = slideshowSeconds))
    }
    var loadedPhoto by remember { mutableStateOf<LoadedArchivePhoto?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var lastViewed by remember(photos) { mutableStateOf<ArchiveEntry?>(null) }
    // Il timer non dipende da indice, presentazione o caricamento delle foto.
    var bannersVisible by remember { mutableStateOf(true) }
    var bannerTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(bannerTick) {
        delay(ARCHIVE_BANNERS_MILLIS)
        bannersVisible = false
    }

    val current = photos.getOrNull(index)
    val activeAsset = loadedPhoto?.takeIf { it.url == current?.url }?.asset
    var imageTransform by remember(current?.url) { mutableStateOf(ArchivePhotoTransform()) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val latestCurrentUrl by rememberUpdatedState(current?.url)
    val latestOnFocusReturn by rememberUpdatedState(onFocusReturn)
    val latestOnBack by rememberUpdatedState(onBack)
    val rootFocus = remember { FocusRequester() }
    val panStepPx = with(LocalDensity.current) { scale.dp(72f).toPx() }

    fun updateTransform(
        zoomFactor: Float = 1f,
        pan: Offset = Offset.Zero,
        rotationDelta: Float = 0f,
    ) {
        val previous = imageTransform
        val rotated = previous.zoomBy(zoomFactor).rotateBy(rotationDelta)
        val limits = rotated.panLimits(
            viewportWidth = viewportSize.width.toFloat(),
            viewportHeight = viewportSize.height.toFloat(),
            imageWidth = activeAsset?.width ?: 0,
            imageHeight = activeAsset?.height ?: 0,
        )
        val updated = rotated.panBy(pan, limits)
        if (updated != previous) {
            imageTransform = updated
            if (updated.isZoomed) bannersVisible = false
            slideshow = slideshow.stopped()
        }
    }

    val transformableState = rememberTransformableState { zoomChange, panChange, rotationChange ->
        updateTransform(zoomChange, panChange, rotationChange)
    }
    val doubleTapAction: () -> Unit = {
        val currentTransform = imageTransform
        if (currentTransform.isZoomed) {
            updateTransform(zoomFactor = 1f / currentTransform.zoom)
        } else {
            updateTransform(zoomFactor = 2f)
        }
    }
    val latestDoubleTapAction by rememberUpdatedState(doubleTapAction)

    LaunchedEffect(rootFocus) {
        repeat(3) {
            withFrameNanos { }
            val focused = runCatching { rootFocus.requestFocus() }.getOrDefault(false)
            if (focused) return@LaunchedEffect
        }
    }

    // Uscita: la memoria delle foto caricate torna libera subito.
    DisposableEffect(loader) {
        onDispose { loader.release() }
    }

    /** Ferma la presentazione e torna all'elenco, ricordando la foto vista. */
    fun leave() {
        slideshow = if (slideshow.running) slideshow.stopped() else slideshow
        latestOnBack(index)
        // Se il nuovo GET è ancora in corso o la foto è guasta, torna
        // all'ultima immagine decodificata, non a quella richiesta.
        (lastViewed ?: photos.getOrNull(startIndex))?.let(latestOnFocusReturn)
    }

    // Caricamento della foto corrente, con il precaricamento delle vicine.
    // L'asset è associato al suo URL: quando cambia l'indice non si disegna
    // quello precedente sotto il nome della foto nuova, né si applica un
    // risultato arrivato da una richiesta ormai superata.
    LaunchedEffect(current?.url) {
        val entry = current ?: return@LaunchedEffect
        val loaded = loader.loadAsset(entry, credentials)
        if (latestCurrentUrl != entry.url) return@LaunchedEffect
        loadedPhoto = loaded?.let { LoadedArchivePhoto(entry.url, it) }
        if (loaded == null) {
            // Errore di decodifica: avviso non bloccante e si passa alla
            // successiva, senza bloccare il visualizzatore.
            message = ARCHIVE_PHOTO_ERROR_MESSAGE
            val next = SlideshowStep.next(index, photos.size)
            delay(ARCHIVE_PHOTO_ERROR_MILLIS)
            if (latestCurrentUrl != entry.url) return@LaunchedEffect
            message = null
            if (next == null) {
                slideshow = slideshow.stopped()
            } else {
                index = next
            }
            return@LaunchedEffect
        }
        lastViewed = entry
        message = null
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

    /** La prima pressione a comandi nascosti non cambia il tempo salvato. */
    fun showOrChangeInterval(step: Int) {
        bannerTick++
        if (!bannersVisible) {
            bannersVisible = true
            return
        }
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

                val native = event.nativeKeyEvent
                val photoAction = archivePhotoActionForKeyCode(native.keyCode)
                if (photoAction != null) {
                    if (event.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                        when (photoAction) {
                            ArchivePhotoAction.ZOOM_IN -> updateTransform(zoomFactor = 1.25f)
                            ArchivePhotoAction.ZOOM_OUT -> updateTransform(zoomFactor = 0.8f)
                            ArchivePhotoAction.ROTATE_CLOCKWISE -> updateTransform(rotationDelta = 90f)
                            ArchivePhotoAction.ROTATE_COUNTERCLOCKWISE -> updateTransform(rotationDelta = -90f)
                        }
                    }
                    return@onPreviewKeyEvent true
                }

                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight -> {
                        if (imageTransform.isZoomed) {
                            updateTransform(pan = Offset(-panStepPx, 0f))
                        } else {
                            slideshow = slideshow.stopped()
                            val target = PhotoStep.next(index, photos.size)
                            if (target != index) index = target
                        }
                        true
                    }
                    Key.DirectionLeft -> {
                        if (imageTransform.isZoomed) {
                            updateTransform(pan = Offset(panStepPx, 0f))
                        } else {
                            slideshow = slideshow.stopped()
                            val target = PhotoStep.previous(index, photos.size)
                            if (target != index) index = target
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        if (imageTransform.isZoomed) {
                            updateTransform(pan = Offset(0f, panStepPx))
                        } else if (native.repeatCount == 0) {
                            showOrChangeInterval(1)
                        }
                        true
                    }
                    Key.DirectionDown -> {
                        if (imageTransform.isZoomed) {
                            updateTransform(pan = Offset(0f, -panStepPx))
                        } else if (native.repeatCount == 0) {
                            showOrChangeInterval(-1)
                        }
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        if (native.repeatCount != 0) return@onPreviewKeyEvent true
                        if (imageTransform.isTransformed) {
                            imageTransform = imageTransform.reset()
                            slideshow = slideshow.stopped()
                        } else {
                            slideshow = slideshow.toggle()
                        }
                        true
                    }
                    else -> false
                }
            }
            .testTag(ARCHIVE_VIEWER_TAG),
    ) {
        activeAsset?.let { asset ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(current?.url) {
                        detectTapGestures(onDoubleTap = { latestDoubleTapAction() })
                    }
                    .transformable(state = transformableState)
                    .graphicsLayer {
                        scaleX = imageTransform.zoom
                        scaleY = imageTransform.zoom
                        rotationZ = imageTransform.rotationDegrees
                        translationX = imageTransform.translationX
                        translationY = imageTransform.translationY
                    }
                    .semantics(mergeDescendants = true) {
                        contentDescription = current?.name.orEmpty()
                    }
                    .testTag(ARCHIVE_VIEWER_IMAGE_TAG),
            ) {
                when (asset) {
                    is ArchivePhotoAsset.Still -> Image(
                        bitmap = asset.bitmap.asImageBitmap(),
                        contentDescription = null, // Il contenitore identifica anche le GIF.
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    is ArchivePhotoAsset.Animated -> AnimatedArchivePhoto(
                        asset = asset,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (bannersVisible && !imageTransform.isZoomed) {
            ArchiveFileTitle(
                name = current?.name.orEmpty(),
                position = ArchivePath.positionLabel(index, photos.size),
                scale = scale,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = scale.dp(20f))
                    .fvpGlassPanel(scale, 10f)
                    .padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
                horizontalArrangement = Arrangement.spacedBy(scale.dp(16f)),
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
                ArchiveTransformLegend(scale)
                Text(
                    text = when {
                        imageTransform.isTransformed -> "OK · Ripristina"
                        slideshow.running -> "OK · Ferma"
                        else -> "OK · Avvia"
                    },
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(13f),
                )
            }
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

/** Disegna la GIF corrente mantenendo il rapporto d'aspetto e il ciclo dei frame. */
@Suppress("DEPRECATION")
@Composable
private fun AnimatedArchivePhoto(
    asset: ArchivePhotoAsset.Animated,
    modifier: Modifier = Modifier,
) {
    var frameTimeMillis by remember(asset.animation) { mutableIntStateOf(0) }
    LaunchedEffect(asset.animation, asset.durationMillis) {
        val startedAt = SystemClock.uptimeMillis()
        while (true) {
            frameTimeMillis = (
                (SystemClock.uptimeMillis() - startedAt) % asset.durationMillis.toLong()
                ).toInt()
            delay(33L)
        }
    }

    Canvas(modifier) {
        if (asset.width <= 0 || asset.height <= 0) return@Canvas
        val imageWidth = asset.width.toFloat()
        val imageHeight = asset.height.toFloat()
        val fitScale = minOf(size.width / imageWidth, size.height / imageHeight)
        val left = (size.width - imageWidth * fitScale) / 2f
        val top = (size.height - imageHeight * fitScale) / 2f
        val canvas = drawContext.canvas.nativeCanvas
        val saveCount = canvas.save()
        canvas.translate(left, top)
        canvas.scale(fitScale, fitScale)
        asset.animation.setTime(frameTimeMillis)
        asset.animation.draw(canvas, 0f, 0f)
        canvas.restoreToCount(saveCount)
    }
}

/** Testo dello stato della presentazione. */
fun slideshowLabel(state: SlideshowState): String =
    if (state.running) "Presentazione in corso" else "Presentazione ferma"

/** Testo dell'intervallo: "Ogni 5 s". */
fun intervalLabel(seconds: Int): String = "Ogni $seconds s"
