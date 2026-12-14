@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package it.felixvision.tv.ui.player

import androidx.annotation.OptIn
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import it.felixvision.tv.AppContainer
import it.felixvision.tv.data.channels.MyChannel
import it.felixvision.tv.data.channels.MyChannelPlayback
import it.felixvision.tv.data.channels.MyChannels
import it.felixvision.tv.data.playback.ChannelNumbering
import it.felixvision.tv.data.playback.SeekAcceleration
import it.felixvision.tv.data.playback.SeekAccumulator
import it.felixvision.tv.data.playback.SeekFeedback
import it.felixvision.tv.player.ZappingChannelStatus
import it.felixvision.tv.player.ZappingController
import it.felixvision.tv.ui.archive.ARCHIVE_BANNERS_MILLIS
import it.felixvision.tv.ui.archive.ArchiveFileTitle
import it.felixvision.tv.ui.catalog.MyChannelDialog
import it.felixvision.tv.ui.components.LocalQuickLock
import it.felixvision.tv.ui.components.LockBadge
import it.felixvision.tv.ui.components.quickLockKeys
import it.felixvision.tv.ui.components.ChannelNumberIndicator
import it.felixvision.tv.ui.components.fvpLongPress
import it.felixvision.tv.ui.components.rememberChannelSchedulePrograms
import it.felixvision.tv.ui.components.rememberMinuteNow
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Ogni quanto il player fa avanzare il conto dello zapping automatico. */
private const val ZAPPING_TICK_MILLIS = 500L

/** SurfaceView predefinita di Media3, come nella miniatura della Guida TV. */
internal fun media3PlayerView(context: Context) = PlayerView(context).apply {
    useController = false
    keepScreenOn = true
}

/**
 * Schermata player a tutto schermo, in una finestra Dialog sopra la scheda di
 * origine. Solo l'Archivio usa la superficie trasformabile di LibVLC.
 * I controlli restano in Compose con [FvpColors] e [UiScale].
 *
 * Ciclo di vita: il player viene rilasciato in onStop e alla chiusura, sempre
 * salvando la posizione. Lo schermo resta acceso per tutta la riproduzione.
 */
@Composable
fun PlayerScreen(
    container: AppContainer,
    session: PlayerSession,
    scale: UiScale,
    onExit: (PlayerExitInfo) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val latestOnExit by rememberUpdatedState(onExit)
    val engine = remember(session.id) {
        PlayerEngine(
            context = context,
            container = container,
            session = session,
            onExit = { info -> latestOnExit(info) },
        )
    }
    val state = engine.state
    val videoToolsAvailable = playerVideoToolsAvailable(session.source)
    val archivePlayer = engine.archivePlayer
    val speedFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    val progressFocus = remember { FocusRequester() }
    var rootFocused by remember { mutableStateOf(false) }
    // Focus sul pulsante "Volume" della barra comandi.
    var volumeButtonFocused by remember { mutableStateOf(false) }
    val volumeFocus = PlayerVolumeKeys.volumeHasFocus(rootFocused, volumeButtonFocused)
    val volumeIsTarget = PlayerVolumeKeys.upDownAdjustVolume(state.volumePanelVisible, volumeFocus)

    // Il pannello sparisce appena il focus lascia il volume; con il focus sul
    // volume resta i 3 s di sempre, perché i tasti estranei non lo rinnovano.
    LaunchedEffect(state.volumePanelVisible, volumeFocus) {
        if (PlayerVolumeKeys.shouldClosePanel(state.volumePanelVisible, volumeFocus)) {
            engine.closeVolumePanel()
        }
    }
    var keyTick by remember { mutableStateOf(0) }
    var videoTransform by remember(session.id, state.currentTitle) {
        mutableStateOf(PlayerVideoTransform())
    }
    var videoViewportSize by remember(session.id) { mutableStateOf(IntSize.Zero) }
    var videoContentSize by remember(session.id) { mutableStateOf(IntSize.Zero) }
    val videoPanStepPx = with(LocalDensity.current) { scale.dp(72f).toPx() }
    var seekDirection by remember { mutableStateOf(0) }
    var seekStartedAt by remember { mutableStateOf(0L) }
    var lastSeekAt by remember { mutableStateOf(0L) }
    var seekFeedback by remember { mutableStateOf<SeekFeedback?>(null) }
    val playerScope = rememberCoroutineScope()

    // Zapping automatico del Live: pulsante nella barra info, indicatore dei
    // secondi e domanda di fine lista. Il controller è puro e usa l'orologio
    // dell'app, così i test possono simulare il tempo.
    val zapping = remember(session.id) {
        PlayerZapping(
            controller = ZappingController(clock = container.clock),
            onSwitchChannel = { index -> engine.selectChannel(index) },
        )
    }
    val zappingFocus = remember { FocusRequester() }
    var zappingButtonFocused by remember { mutableStateOf(false) }
    val zappingState = zapping.state

    /**
     * Avvia lo zapping dal canale in onda, con l'intervallo salvato in
     * [it.felixvision.tv.player.PlayerPreferences]. La barra info si chiude
     * subito: il primo cambio arriva dopo l'intervallo scelto.
     */
    fun startZapping() {
        if (session.source !is PlaybackSource.Live || state.isReplay) return
        val size = state.liveChannels.size
        if (size <= 0) return
        engine.hideBanner()
        zapping.start(
            seconds = container.playerPreferences.zappingSeconds,
            index = state.currentChannelIndex,
            size = size,
        )
        rootFocus.requestFocus()
    }

    /**
     * Stato del canale in onda per lo zapping: un errore o il caricamento
     * iniziale (posizione ancora a zero, non un buffering a metà visione)
     * fanno saltare subito il canale dopo i primi 5 secondi.
     */
    fun zappingChannelStatus(current: PlayerUiState): ZappingChannelStatus = when {
        current.errorMessage != null -> ZappingChannelStatus.ERROR
        current.isPlaying || current.positionMillis > 0L -> ZappingChannelStatus.PLAYING
        else -> ZappingChannelStatus.LOADING
    }

    // "I miei canali" dal player Live: pressione lunga sul canale in onda.
    val myChannelsRevision by container.myChannelsStore.revision.collectAsState()
    val myChannels by produceState<List<MyChannel>>(
        initialValue = emptyList(),
        myChannelsRevision,
        session.server,
        session.username,
    ) {
        value = container.myChannelsStore.getChannels(session.server, session.username)
    }
    var myChannelEdit by remember(session.id) { mutableStateOf<MyChannel?>(null) }
    // Menu della pressione lunga sul canale in onda (guida o "I miei canali").
    var longPressMenuOpen by remember(session.id) { mutableStateOf(false) }

    val shortcut = LocalQuickLock.current
    DisposableEffect(shortcut, engine) {
        shortcut?.restrictPlayer = { data, catalog ->
            longPressMenuOpen = false
            myChannelEdit = null
            zapping.stop()
            val listWasOpen = engine.state.channelListVisible
            val keepPlaying = engine.restrictPlayback(data, catalog)
            if (keepPlaying && listWasOpen) rootFocus.requestFocus()
            keepPlaying
        }
        onDispose { shortcut?.restrictPlayer = null }
    }

    // Player aperto da "I miei canali": la lista personale può cambiare mentre
    // si guarda (aggiunta, spostamento o rimozione dal menu del player). Lo
    // zapping e la numerazione seguono il nuovo ordine, il canale in onda resta
    // lo stesso; nel player aperto da Live non succede nulla.
    val liveSource = session.source as? PlaybackSource.Live
    val personalNumbering = liveSource?.numbering == ChannelNumbering.PERSONAL
    val liveChannelMetadata = remember(session.id) {
        liveSource
            ?.let { live -> (live.allChannels + live.channels).associateBy { it.streamId } }
            .orEmpty()
    }
    LaunchedEffect(personalNumbering, myChannels) {
        if (!personalNumbering) return@LaunchedEffect
        // Solo i canali che la schermata principale ha passato come visibili:
        // la lista salvata può contenere canali nascosti (contenuti protetti),
        // che non devono rientrare nello zapping né nella numerazione.
        val visibleIds = liveSource?.channels?.map { it.streamId }?.toSet().orEmpty()
        val current = if (visibleIds.isEmpty()) myChannels else myChannels.filter { it.streamId in visibleIds }
        val ordered = MyChannelPlayback.streams(current, liveChannelMetadata.values.toList())
        if (ordered.isEmpty()) return@LaunchedEffect
        engine.updatePersonalChannels(ordered)
    }

    fun confirmMyChannelPosition(channel: MyChannel, position: Int) {
        playerScope.launch {
            val current = container.myChannelsStore.getChannels(session.server, session.username)
            if (MyChannels.contains(current, channel.streamId)) {
                container.myChannelsStore.moveTo(session.server, session.username, channel.streamId, position)
            } else {
                container.myChannelsStore.insertAt(session.server, session.username, channel, position)
            }
            myChannelEdit = null
        }
    }

    fun moveMyChannel(channel: MyChannel, up: Boolean) {
        playerScope.launch {
            if (up) {
                container.myChannelsStore.moveUp(session.server, session.username, channel.streamId)
            } else {
                container.myChannelsStore.moveDown(session.server, session.username, channel.streamId)
            }
        }
    }

    fun removeMyChannel(channel: MyChannel) {
        playerScope.launch {
            container.myChannelsStore.remove(session.server, session.username, channel.streamId)
            myChannelEdit = null
        }
    }

    // Canale davvero in onda: resta valido anche se tolto da "I miei canali".
    val currentLiveChannel = engine.onAirChannel
    val bannerSchedulePrograms = rememberChannelSchedulePrograms(
        streamIds = listOfNotNull(currentLiveChannel?.streamId),
        loader = container.channelScheduleLoader,
        server = session.server,
        username = session.username,
        password = session.password,
    )
    val bannerScheduleNow = rememberMinuteNow(container.clock)

    LaunchedEffect(engine) { engine.start() }

    LaunchedEffect(engine) {
        while (true) {
            delay(500L)
            engine.refreshPosition()
        }
    }

    // Zapping automatico (solo Live): la logica sta in [ZappingController], qui
    // si applicano i comandi al player. Ogni schermata ha il suo stato: alla
    // riapertura del player lo zapping non riparte da solo.
    LaunchedEffect(engine, zapping) {
        while (true) {
            delay(ZAPPING_TICK_MILLIS)
            // Stato letto a ogni giro: la lambda del ciclo non può usare la
            // fotografia della composizione iniziale.
            // In HLS l'avvio è più lento (segmenti da scaricare): la finestra
            // per saltare un canale che non parte è più larga.
            zapping.tick(
                status = zappingChannelStatus(engine.state),
                startGraceMillis = if (engine.isLiveHlsInAir()) {
                    ZappingController.START_GRACE_MILLIS_HLS
                } else {
                    ZappingController.START_GRACE_MILLIS
                },
            )
        }
    }

    LaunchedEffect(engine) {
        while (true) {
            delay(10_000L)
            engine.saveProgress()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> engine.onHostStart()
                Lifecycle.Event.ON_STOP -> {
                    // Uscita dal player: lo zapping automatico si ferma e non
                    // riparte da solo alla riapertura.
                    zapping.stop()
                    engine.onHostStop()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            engine.releaseOnDispose()
        }
    }

    // Il conto parte al primo Playing, non durante il GET né alla creazione
    // della vista. Non si rinnova a ogni aggiornamento della posizione.
    LaunchedEffect(archivePlayer, state.archiveIntroVisible) {
        if (!state.archiveIntroVisible) return@LaunchedEffect
        delay(ARCHIVE_BANNERS_MILLIS)
        engine.endArchiveIntro()
    }

    // La barra richiamata si nasconde dopo 5 secondi senza tasti.
    LaunchedEffect(state.controlsVisible, state.hasModalOverlay, keyTick) {
        if (!state.controlsVisible || state.hasModalOverlay) return@LaunchedEffect
        delay(5_000L)
        if (state.controlsVisible) {
            if (!rootFocused) rootFocus.requestFocus()
            engine.hideControls()
        }
    }

    fun handleSeek(direction: Int) {
        // I salti riguardano film ed episodi: nel Live Sinistra/Destra non toccano nulla.
        if (session.source is PlaybackSource.Live && !state.isReplay) return
        val now = SystemClock.elapsedRealtime()
        if (seekDirection != direction || now - lastSeekAt > 700L) {
            seekDirection = direction
            seekStartedAt = now
        }
        lastSeekAt = now
        val step = if (state.isReplay) { if (now - seekStartedAt >= 600L) 300 else 60 } else SeekAcceleration.secondsForHold(now - seekStartedAt)
        // Un seek ripetuto a video ingrandito non deve aprire la modalità
        // spostamento sotto le dita: per quella si usa Giù.
        engine.seekBySeconds(direction * step, showBar = !videoTransform.isZoomed)
        // Etichetta sul lato del tasto: le pressioni ravvicinate si sommano.
        seekFeedback = SeekAccumulator.next(seekFeedback, direction, step, now)
    }

    fun transformVideo(action: PlayerVideoAction) {
        if (!videoToolsAvailable) return
        val contentWidth = videoContentSize.width.toFloat()
        val contentHeight = videoContentSize.height.toFloat()
        val viewportWidth = videoViewportSize.width.toFloat()
        val viewportHeight = videoViewportSize.height.toFloat()
        videoTransform = when (action) {
            PlayerVideoAction.ZOOM_IN -> videoTransform.zoomBy(
                factor = 1.25f,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
            )
            PlayerVideoAction.ZOOM_OUT -> videoTransform.zoomBy(
                factor = 0.8f,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
            )
            PlayerVideoAction.ROTATE_CLOCKWISE -> videoTransform.rotateBy(
                degrees = 90,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
            )
            PlayerVideoAction.ROTATE_COUNTERCLOCKWISE -> videoTransform.rotateBy(
                degrees = -90,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
            )
        }
        engine.closeVolumePanel()
        if (videoTransform.isZoomed) rootFocus.requestFocus()
        engine.showControls()
    }

    fun panVideo(deltaX: Float, deltaY: Float) {
        if (!videoToolsAvailable) return
        videoTransform = videoTransform.panBy(
            deltaX = deltaX,
            deltaY = deltaY,
            contentWidth = videoContentSize.width.toFloat(),
            contentHeight = videoContentSize.height.toFloat(),
            viewportWidth = videoViewportSize.width.toFloat(),
            viewportHeight = videoViewportSize.height.toFloat(),
        )
        engine.showControls()
    }

    // L'etichetta dei salti sparisce 1,5 s dopo l'ultima pressione.
    LaunchedEffect(seekFeedback) {
        val shown = seekFeedback ?: return@LaunchedEffect
        delay(SeekAccumulator.WINDOW_MILLIS)
        if (seekFeedback?.updatedAtMillis == shown.updatedAtMillis) {
            seekFeedback = null
        }
    }

    fun returnToSpeedButton() {
        playerScope.launch {
            withFrameNanos { }
            if (engine.state.controlsVisible && !engine.state.hasModalOverlay) {
                runCatching { speedFocus.requestFocus() }
            }
        }
    }

    fun handleBack() {
        if (state.speedPanel != null) {
            engine.backFromSpeedPanel()
            if (state.speedPanel == SpeedPanel.PRESETS) returnToSpeedButton()
            return
        }
        if (engine.cancelNumberInput()) {
            rootFocus.requestFocus()
            return
        }
        if (state.isReplay) {
            engine.returnToLive()
            rootFocus.requestFocus()
            return
        }
        if (state.epgVisible) {
            if (state.epgExpanded != null) {
                engine.toggleEpgDescription(state.epgExpanded!!)
            } else {
                engine.closeEpg()
                rootFocus.requestFocus()
            }
            return
        }
        if (state.volumePanelVisible) {
            // Indietro chiude il pannello del volume e lascia il player com'è.
            engine.closeVolumePanel()
            rootFocus.requestFocus()
            return
        }
        when {
            state.formatPanelVisible -> {
                engine.closeFormatPanel()
                rootFocus.requestFocus()
            }
            state.trackPanel != null -> {
                engine.closeTrackPanel()
                rootFocus.requestFocus()
            }
            state.channelListVisible -> {
                engine.closeChannelList()
                rootFocus.requestFocus()
            }
            state.resumePositionMillis != null -> {
                engine.startFromBeginning()
                rootFocus.requestFocus()
            }
            state.nextEpisode != null && !state.nextEpisode.minimized -> {
                engine.minimizeNextEpisode()
                rootFocus.requestFocus()
            }
            state.errorMessage != null -> if (state.isReplay) engine.returnToLive() else engine.requestExit()
            state.controlsVisible -> {
                engine.hideControls()
                rootFocus.requestFocus()
            }
            state.banner != null -> engine.hideBanner()
            else -> engine.requestExit()
        }
    }

    Dialog(
        onDismissRequest = { handleBack() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler { handleBack() }
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            dialogView.keepScreenOn = true
            onDispose { dialogView.keepScreenOn = false }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .quickLockKeys()
                .fvpLongPress {
                    // Menu sopra il player: guida del canale oppure "I miei
                    // canali". La riproduzione continua.
                    if (session.source is PlaybackSource.Live && !state.isReplay) {
                        if (engine.onAirChannel != null) longPressMenuOpen = true
                    }
                }
                // Qualsiasi tasto ferma lo zapping e viene consumato; sta prima
                // di ogni altro gestore, così il tasto non fa altro.
                .playerZappingKeys(zapping)
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    val videoAction = if (videoToolsAvailable && !state.hasModalOverlay) {
                        playerVideoActionForKeyCode(native.keyCode)
                    } else {
                        null
                    }
                    if (videoAction != null) {
                        if (event.type == KeyEventType.KeyDown) {
                            keyTick++
                            engine.noteUserInput()
                            if (native.repeatCount == 0) transformVideo(videoAction)
                        }
                        return@onPreviewKeyEvent true
                    }
                    // Con il focus su "Zapping", Su/Giù cambiano canale senza
                    // spostarlo; OK resta al pulsante che avvia lo zapping.
                    // Gli altri tasti non OK tornano al player come prima.
                    if (zappingButtonFocused) {
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionUp -> {
                                    if (session.source is PlaybackSource.Live && !state.isReplay) {
                                        engine.onUp()
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                Key.DirectionDown -> {
                                    if (session.source is PlaybackSource.Live && !state.isReplay) {
                                        engine.onDown()
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                Key.DirectionCenter, Key.Enter -> return@onPreviewKeyEvent false
                                else -> {
                                    zappingButtonFocused = false
                                    rootFocus.requestFocus()
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                        return@onPreviewKeyEvent false
                    }
                    // Tasti media del telecomando: Successivo/Precedente
                    // scorrono la categoria M3U o i video della cartella
                    // dell'archivio. Per gli altri contenuti non fanno
                    // nulla e il tasto resta al sistema.
                    if (event.type == KeyEventType.KeyDown && !state.hasModalOverlay) {
                        when (event.key) {
                            Key.MediaNext -> {
                                if (engine.hasMovieQueue) {
                                    engine.nextMovie()
                                    return@onPreviewKeyEvent true
                                }
                                if (engine.hasArchiveQueue) {
                                    engine.nextArchive()
                                    return@onPreviewKeyEvent true
                                }
                            }
                            Key.MediaPrevious -> {
                                if (engine.hasMovieQueue) {
                                    engine.previousMovie()
                                    return@onPreviewKeyEvent true
                                }
                                if (engine.hasArchiveQueue) {
                                    engine.previousArchive()
                                    return@onPreviewKeyEvent true
                                }
                            }
                        }
                    }
                    if (session.source is PlaybackSource.Live && !state.isReplay && !state.hasModalOverlay) {
                        if (engine.onChannelNumberKey(
                                keyCode = native.keyCode,
                                action = native.action,
                                repeatCount = native.repeatCount,
                            )
                        ) {
                            if (event.type == KeyEventType.KeyDown) {
                                keyTick++
                            }
                            return@onPreviewKeyEvent true
                        }
                    }
                    if (event.type == KeyEventType.KeyDown && session.source is PlaybackSource.Live && !state.isReplay) {
                        when (native.keyCode) {
                            AndroidKeyEvent.KEYCODE_GUIDE, AndroidKeyEvent.KEYCODE_INFO, AndroidKeyEvent.KEYCODE_TV_DATA_SERVICE -> { engine.toggleEpg(); return@onPreviewKeyEvent true }
                        }
                        if (state.epgVisible) {
                            when (event.key) {
                                Key.DirectionUp, Key.DirectionDown -> return@onPreviewKeyEvent false
                                Key.DirectionCenter, Key.Enter -> return@onPreviewKeyEvent false
                                else -> Unit
                            }
                        }
                    }
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            keyTick++
                            // Un tasto di conferma è un utente presente: il conto
                            // di "Stai ancora guardando?" riparte da zero.
                            engine.noteUserInput()
                            // Solo i tasti che agiscono sul volume rinnovano i 3 s
                            // del pannello: gli altri devono lasciarlo scadere.
                            if (state.channelListVisible && event.key == Key.DirectionRight) {
                                engine.closeChannelList()
                                rootFocus.requestFocus()
                                return@onPreviewKeyEvent true
                            }
                            if (state.hasModalOverlay) {
                                return@onPreviewKeyEvent false
                            }
                            // Pannello del volume aperto e focus sul volume: Su/Giù
                            // cambiano il livello. Con il focus su un altro comando
                            // le frecce tornano ai pulsanti.
                            if (volumeIsTarget) {
                                when (event.key) {
                                    Key.DirectionUp -> {
                                        engine.changeVolume(1)
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionDown -> {
                                        engine.changeVolume(-1)
                                        return@onPreviewKeyEvent true
                                    }
                                    else -> Unit
                                }
                            }
                            // Focus dentro la barra comandi: le frecce servono ai pulsanti.
                            val target = PlayerArrowKeys.target(
                                zoomed = videoToolsAvailable && videoTransform.isZoomed,
                                controlsVisible = state.controlsVisible,
                                rootFocused = rootFocused,
                            )
                            if (target == PlayerKeyTarget.CONTROLS) return@onPreviewKeyEvent false
                            if (target == PlayerKeyTarget.PAN) {
                                // Solo con barra visibile e focus sul video: OK
                                // passa alla timeline, da cui Giù porta ad Audio.
                                when (event.key) {
                                    Key.DirectionCenter, Key.Enter -> {
                                        if (native.repeatCount == 0) progressFocus.requestFocus()
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionUp -> {
                                        panVideo(0f, videoPanStepPx)
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionDown -> {
                                        panVideo(0f, -videoPanStepPx)
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionLeft -> {
                                        panVideo(videoPanStepPx, 0f)
                                        return@onPreviewKeyEvent true
                                    }
                                    Key.DirectionRight -> {
                                        panVideo(-videoPanStepPx, 0f)
                                        return@onPreviewKeyEvent true
                                    }
                                    else -> Unit
                                }
                            }
                            when (event.key) {
                                Key.DirectionCenter, Key.Enter -> {
                                    engine.onOk()
                                    true
                                }
                                Key.DirectionUp -> {
                                    when {
                                        // Con il pannello aperto e il focus sul
                                        // volume, Su/Giù cambiano il livello.
                                        volumeIsTarget -> engine.changeVolume(1)
                                        else -> when (
                                            PlayerArrowKeys.action(
                                                arrow = PlayerArrow.UP,
                                                liveSource = session.source is PlaybackSource.Live,
                                                replay = state.isReplay,
                                            )
                                        ) {
                                            PlayerArrowAction.LIVE_PREVIOUS_CHANNEL -> engine.onUp()
                                            // Film ed episodi: Su apre il pannello
                                            // del volume (poi Su/Giù regolano il
                                            // livello finché il focus resta lì).
                                            PlayerArrowAction.VOD_OPEN_VOLUME_PANEL -> engine.openVolumePanel()
                                            else -> Unit
                                        }
                                    }
                                    true
                                }
                                Key.DirectionDown -> {
                                    when {
                                        volumeIsTarget -> engine.changeVolume(-1)
                                        else -> when (
                                            PlayerArrowKeys.action(
                                                arrow = PlayerArrow.DOWN,
                                                liveSource = session.source is PlaybackSource.Live,
                                                replay = state.isReplay,
                                            )
                                        ) {
                                            PlayerArrowAction.LIVE_NEXT_CHANNEL -> engine.onDown()
                                            // Film ed episodi: Giù apre la barra comandi
                                            // senza mettere in pausa e porta il focus
                                            // sulla barra di avanzamento (da lì Giù
                                            // ancora va ad Audio). Se la barra era già
                                            // aperta, il focus ci entra comunque.
                                            PlayerArrowAction.VOD_OPEN_CONTROLS -> {
                                                engine.showControls()
                                                if (!videoTransform.isZoomed) {
                                                    playerScope.launch {
                                                        withFrameNanos { }
                                                        runCatching { progressFocus.requestFocus() }
                                                    }
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                    true
                                }
                                Key.DirectionLeft -> {
                                    if (session.source is PlaybackSource.Live && !state.isReplay) {
                                        engine.openChannelList()
                                    } else {
                                        handleSeek(-1)
                                    }
                                    true
                                }
                                Key.DirectionRight -> {
                                    if (session.source is PlaybackSource.Live && !state.isReplay) {
                                        if (state.banner != null) {
                                            // Barra info aperta: Destra porta al
                                            // pulsante "Zapping".
                                            runCatching { zappingFocus.requestFocus() }
                                        } else if (!state.channelListVisible &&
                                            !state.volumePanelVisible
                                        ) {
                                            // Live: Destra apre il volume, solo con
                                            // lista canali e banner chiusi.
                                            engine.openVolumePanel()
                                        }
                                    } else {
                                        // Film ed episodi: Destra resta +10 s.
                                        handleSeek(1)
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        KeyEventType.KeyUp -> {
                            if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                                seekDirection = 0
                            }
                            false
                        }
                        else -> false
                    }
                }
                .onFocusChanged { rootFocused = it.isFocused }
                .focusRequester(rootFocus)
                .focusable()
                .testTag("player_root"),
        ) {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                rootFocus.requestFocus()
            }
            // Il cambio di file può rimuovere la barra o un popup col focus.
            LaunchedEffect(archivePlayer) {
                if (archivePlayer != null && !state.hasModalOverlay) {
                    withFrameNanos { }
                    rootFocus.requestFocus()
                }
            }
            LaunchedEffect(state.isReplay) {
                if (state.isReplay) {
                    withFrameNanos { }
                    rootFocus.requestFocus()
                }
            }

            // Alla chiusura o riduzione del riquadro il focus torna al player.
            val nextEpisodePromptVisible = state.nextEpisode != null && !state.nextEpisode.minimized
            LaunchedEffect(nextEpisodePromptVisible) {
                if (!nextEpisodePromptVisible && !state.hasModalOverlay) {
                    withFrameNanos { }
                    rootFocus.requestFocus()
                }
            }

            // Chiuso il menu della pressione lunga (o la finestra di "I miei
            // canali") il focus torna al player: i tasti continuano a
            // funzionare anche con la guida appena aperta.
            // La barra info sparisce da sola dopo 4 secondi: se il focus era
            // sul pulsante "Zapping", torna al player, che altrimenti resterebbe
            // senza tasti.
            LaunchedEffect(state.banner) {
                if (state.banner == null && zappingButtonFocused) {
                    withFrameNanos { }
                    runCatching { rootFocus.requestFocus() }
                }
            }

            // All'apertura della barra info con OK nel Live (pulsante "Zapping"
            // presente) il focus iniziale va su "Zapping": un secondo OK avvia
            // lo zapping. Film e serie non aprono questa barra e restano
            // invariati.
            LaunchedEffect(state.banner) {
                if (state.banner != null && session.source is PlaybackSource.Live && !state.isReplay) {
                    withFrameNanos { }
                    runCatching { zappingFocus.requestFocus() }
                }
            }

            LaunchedEffect(longPressMenuOpen, myChannelEdit) {
                if (longPressMenuOpen || myChannelEdit != null) return@LaunchedEffect
                // Con un pannello aperto (per esempio il formato, scelto dal
                // menu appena chiuso) il focus resta dove sta: toccarlo
                // chiuderebbe il pannello al primo tasto.
                if (state.hasModalOverlay) return@LaunchedEffect
                withFrameNanos { }
                runCatching { rootFocus.requestFocus() }
            }

            val aspectRatio = VideoFormatLayout.aspectRatioFor(state.videoFormat)
            val bounds = if (aspectRatio == null) Modifier.fillMaxSize() else Modifier.aspectRatio(aspectRatio)
            if (videoToolsAvailable) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .onSizeChanged { videoViewportSize = it },
                    contentAlignment = Alignment.Center,
                ) {
                    archivePlayer?.Video(
                        format = state.videoFormat,
                        modifier = bounds
                            .onSizeChanged { videoContentSize = it }
                            .graphicsLayer {
                                val fitScale = videoTransform.rotationFitScale(
                                    contentWidth = videoContentSize.width.toFloat(),
                                    contentHeight = videoContentSize.height.toFloat(),
                                    viewportWidth = videoViewportSize.width.toFloat(),
                                    viewportHeight = videoViewportSize.height.toFloat(),
                                )
                                scaleX = videoTransform.zoom * fitScale
                                scaleY = videoTransform.zoom * fitScale
                                rotationZ = videoTransform.rotationDegrees.toFloat()
                                translationX = videoTransform.translationX
                                translationY = videoTransform.translationY
                            },
                    )
                }
                if (state.archiveIntroVisible && !state.hasModalOverlay) {
                    ArchiveFileTitle(state.currentTitle, scale, Modifier.align(Alignment.TopStart))
                }
            } else {
                // Live (anche Replay), film e serie: un solo PlayerView senza
                // layer di trasformazione. Il formato cambia solo le misure.
                val currentPlayer = engine.exoPlayer
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (currentPlayer != null) {
                        AndroidView(
                            factory = ::media3PlayerView,
                            update = { view ->
                                view.player = currentPlayer
                                view.resizeMode = VideoFormatLayout.resizeModeFor(state.videoFormat)
                            },
                            onRelease = { view -> view.player = null },
                            modifier = bounds,
                        )
                    }
                }
            }

            if (state.isReplay && !state.hasModalOverlay) {
                Text(
                    text = "REPLAY · ${state.currentTitle}",
                    color = FvpColors.TextPrimary,
                    modifier = Modifier.align(Alignment.TopStart).padding(scale.dp(28f)).playerOverlay(scale).padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
                )
            }

            // Indicatore di caricamento: appare solo se il buffering dura più
            // di SHOW_DELAY_MILLIS, così un avvio rapido non mostra nulla.
            val bufferingRequested = PlayerBufferingIndicatorDefaults.isRequested(
                isBuffering = state.isBuffering,
                hasError = state.errorMessage != null,
                hasModalOverlay = state.hasModalOverlay,
            )
            var showBuffering by remember { mutableStateOf(false) }
            LaunchedEffect(bufferingRequested) {
                if (bufferingRequested) {
                    delay(PlayerBufferingIndicatorDefaults.SHOW_DELAY_MILLIS)
                    showBuffering = true
                } else {
                    showBuffering = false
                }
            }
            if (bufferingRequested && showBuffering) {
                PlayerBufferingIndicator(
                    scale = scale,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            if ((state.controlsVisible || state.archiveIntroVisible) && !state.hasModalOverlay &&
                (session.source !is PlaybackSource.Live || state.isReplay)
            ) {
                PlayerControlsBar(
                    state = state,
                    scale = scale,
                    audioFocusRequester = audioFocus,
                    progressFocusRequester = progressFocus,
                    onTogglePlay = { engine.togglePlayPause() },
                    onSeek = { direction -> handleSeek(direction) },
                    onAudio = { engine.openTrackPanel(TrackPanelType.AUDIO) },
                    onSubtitles = { engine.openTrackPanel(TrackPanelType.SUBTITLES) },
                    onVolume = { engine.openVolumePanel() },
                    onVolumeFocusChanged = { volumeButtonFocused = it },
                    onFormat = { engine.openFormatPanel() },
                    videoTransform = videoTransform.takeIf { videoToolsAvailable },
                    speedFocusRequester = speedFocus,
                    onPlaybackSpeed = engine::openSpeedPanel,
                    queueControls = when {
                        engine.hasArchiveQueue -> PlayerQueueControls(engine.archiveQueueIndex, engine.archiveQueueSize, state.isReady)
                        engine.hasMovieQueue -> PlayerQueueControls(engine.movieQueueIndex, engine.movieQueueSize, state.isReady)
                        else -> null
                    },
                    onPreviousVideo = { if (engine.hasArchiveQueue) engine.previousArchive() else engine.previousMovie() },
                    onNextVideo = { if (engine.hasArchiveQueue) engine.nextArchive() else engine.nextMovie() },
                    onResetVideoTransform = {
                        speedFocus.requestFocus()
                        videoTransform = videoTransform.reset()
                        engine.showControls()
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                    audioFormatLabel = state.audioFormatLabel,
                    ffmpegActive = state.ffmpegActive,
                )
            }

            state.banner?.let { banner ->
                if (!state.hasModalOverlay) {
                    PlayerChannelBanner(
                        banner = banner,
                        scale = scale,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(scale.dp(28f)),
                        audioFormatLabel = state.audioFormatLabel,
                        ffmpegActive = state.ffmpegActive,
                        schedulePrograms = currentLiveChannel?.let { bannerSchedulePrograms[it.streamId] },
                        scheduleNowMillis = bannerScheduleNow,
                        // "Zapping" solo nel Live: film e serie non hanno questo
                        // banner (e con la replica del Live resta spento).
                        onZapping = if (session.source is PlaybackSource.Live && !state.isReplay) {
                            { startZapping() }
                        } else {
                            null
                        },
                        zappingModifier = Modifier
                            .focusRequester(zappingFocus)
                            .onFocusChanged { zappingButtonFocused = it.isFocused },
                    )
                }
            }

            seekFeedback?.let { feedback ->
                if (!state.hasModalOverlay) {
                    PlayerSeekFeedback(
                        feedback = feedback,
                        scale = scale,
                        modifier = Modifier
                            .align(
                                if (feedback.direction < 0) Alignment.CenterStart else Alignment.CenterEnd
                            )
                            .padding(horizontal = scale.dp(52f))
                            .padding(top = scale.dp(80f)),
                    )
                }
            }

            // "Stai ancora guardando?": ultimo pannello, sopra tutto il resto.
            state.stillWatchingEpisodes?.let { episodes ->
                PlayerStillWatchingPrompt(
                    autoEpisodes = episodes,
                    scale = scale,
                    onContinue = { engine.confirmStillWatching() },
                    onExit = { engine.exitForStillWatching() },
                )
            }

            if (state.epgVisible && session.source is PlaybackSource.Live) {
                PlayerEpgOverlay(channelName = state.currentTitle, programs = state.epgPrograms, loading = state.epgLoading, unavailable = state.epgUnavailable, expanded = state.epgExpanded, scale = scale, clock = container.clock, onDescription = engine::toggleEpgDescription, channel = currentLiveChannel, onReplay = engine::startReplay, modifier = Modifier.align(Alignment.CenterEnd))
            }

            if (state.channelListVisible) {
                PlayerChannelListOverlay(
                    channels = state.liveChannels,
                    currentIndex = state.currentChannelIndex,
                    categoryName = state.liveCategoryName,
                    scale = scale,
                    onSelect = { index ->
                        engine.selectChannel(index)
                        rootFocus.requestFocus()
                    },
                    epgClient = container.channelScheduleLoader,
                    epgServer = session.server,
                    epgUsername = session.username,
                    epgPassword = session.password,
                    clock = container.clock,
                    myChannelIds = myChannels.map { it.streamId }.toSet(),
                )
            }

            if (session.source is PlaybackSource.Live && !state.isReplay && !state.hasModalOverlay) {
                ChannelNumberIndicator(
                    overlay = state.channelNumberOverlay,
                    scale = scale,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(scale.dp(28f)),
                )
            }

            // Indicatore dello zapping automatico, in alto a destra sopra il
            // video: sparisce appena lo zapping si ferma.
            if (zappingState != null && !zappingState.awaitingEndOfList && !state.hasModalOverlay) {
                PlayerZappingIndicator(
                    remainingSeconds = zappingState.remainingSeconds,
                    scale = scale,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(scale.dp(28f)),
                )
            }

            // Fine della lista: invece di riproporre il primo canale, chiede.
            if (zappingState?.awaitingEndOfList == true) {
                PlayerZappingEndDialog(
                    scale = scale,
                    onYes = {
                        zapping.answer(restart = true)
                        runCatching { rootFocus.requestFocus() }
                    },
                    onNo = {
                        zapping.answer(restart = false)
                        runCatching { rootFocus.requestFocus() }
                    },
                )
            }

            if (state.volumePanelVisible && !state.hasModalOverlay) {
                PlayerVolumePanel(
                    level = state.volumeLevel,
                    scale = scale,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = scale.dp(28f)),
                )
            }

            state.speedPanel?.let { panel ->
                PlayerSpeedPanel(
                    panel = panel,
                    current = state.speedTenths,
                    scale = scale,
                    onCustomize = engine::customizeSpeed,
                    onPreview = engine::previewSpeed,
                    onConfirm = { speed ->
                        engine.confirmSpeed(speed)
                        returnToSpeedButton()
                    },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }

            if (state.formatPanelVisible) {
                PlayerFormatPanel(
                    current = state.videoFormat,
                    scale = scale,
                    onSelect = { format ->
                        engine.selectVideoFormat(format)
                    },
                )
            }

            state.trackPanel?.let { panel ->
                PlayerTrackPanel(
                    panel = panel,
                    audioOptions = state.audioTracks,
                    subtitleOptions = state.subtitleTracks,
                    subtitlesDisabled = state.subtitlesDisabled,
                    scale = scale,
                    onSelectAudio = { option ->
                        engine.selectAudio(option)
                        rootFocus.requestFocus()
                    },
                    onSelectSubtitle = { option ->
                        engine.selectSubtitle(option)
                        rootFocus.requestFocus()
                    },
                )
            }

            state.errorMessage?.let { message ->
                PlayerErrorOverlay(
                    message = message,
                    scale = scale,
                    onRetry = {
                        engine.retry()
                        rootFocus.requestFocus()
                    },
                    onBack = {
                        if (state.isReplay) {
                            engine.returnToLive()
                            rootFocus.requestFocus()
                        } else engine.requestExit()
                    },
                    showRetry = !state.isReplay,
                )
            }

            state.resumePositionMillis?.let { position ->
                PlayerResumePrompt(
                    positionMillis = position,
                    scale = scale,
                    onResume = {
                        engine.resumeFromSavedPosition()
                        rootFocus.requestFocus()
                    },
                    onStartOver = {
                        engine.startFromBeginning()
                        rootFocus.requestFocus()
                    },
                )
            }

            state.nextEpisode?.let { prompt ->
                if (prompt.minimized) {
                    if (!state.hasModalOverlay) PlayerNextEpisodeLabel(prompt = prompt, scale = scale)
                } else {
                    PlayerNextEpisodePrompt(
                        prompt = prompt,
                        scale = scale,
                        onWatchNow = {
                            engine.playNextEpisode()
                            rootFocus.requestFocus()
                        },
                        onPostpone = {
                            engine.postponeNextEpisode()
                            rootFocus.requestFocus()
                        },
                        onCancel = {
                            engine.cancelNextEpisode()
                            rootFocus.requestFocus()
                        },
                    )
                }
            }
            LockBadge(scale, Modifier.align(Alignment.BottomEnd))
        }
    }

    // Pressione lunga sul canale in onda: due voci, la guida del canale (come
    // GUIDE/INFO) e "I miei canali" (aggiunta o modifica).
    if (longPressMenuOpen) {
        val channel = engine.onAirChannel
        PlayerLongPressMenu(
            channelName = channel?.name ?: state.currentTitle,
            inMyChannels = channel != null && myChannels.any { it.streamId == channel.streamId },
            scale = scale,
            onGuide = {
                longPressMenuOpen = false
                engine.toggleEpg()
            },
            onFormat = {
                longPressMenuOpen = false
                engine.openFormatPanel()
            },
            onMyChannels = {
                longPressMenuOpen = false
                channel?.let {
                    myChannelEdit = MyChannel(
                        streamId = it.streamId,
                        name = it.name,
                        logo = it.streamIcon,
                    )
                }
            },
            onDismiss = { longPressMenuOpen = false },
        )
    }

    // Aggiunta o menu di modifica di "I miei canali", in una finestra sopra il
    // player.
    myChannelEdit?.let { channel ->
        MyChannelDialog(
            channel = channel,
            channels = myChannels,
            scale = scale,
            onInsertAt = { position -> confirmMyChannelPosition(channel, position) },
            onMoveUp = { moveMyChannel(channel, up = true) },
            onMoveDown = { moveMyChannel(channel, up = false) },
            onRemove = { removeMyChannel(channel) },
            onDismiss = { myChannelEdit = null },
        )
    }
}
