package it.felixvision.tv.ui.player

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import it.felixvision.tv.data.archive.ArchiveError
import it.felixvision.tv.data.archive.ArchiveVideoException
import it.felixvision.tv.data.archive.ArchiveVideoStream
import it.felixvision.tv.data.playback.AudioFormatLabels
import it.felixvision.tv.data.playback.VideoFormat
import it.felixvision.tv.player.openDescriptor
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * Una riproduzione WebDAV. LibVLC conosce soltanto il descrittore del video;
 * coda, ripresa, telecomando e pannelli restano quelli di [PlayerEngine].
 */
internal class ArchiveVlcPlayer(
    private val stream: ArchiveVideoStream,
    private val onChanged: () -> Unit,
    private val onEnded: () -> Unit,
    private val onError: (ArchiveError?) -> Unit,
) {
    private var player by mutableStateOf<MediaPlayer?>(null)
    private var lifetime: Job? = null
    private var released = false
    private var started = false
    private var volume = 100
    var playbackSpeed = 1f
        private set

    var positionMillis = 0L
        private set
    var durationMillis = 0L
        private set
    var playWhenReady = true
        private set
    var isPlaying = false
        private set
    var isBuffering = true
        private set
    var audioFormatLabel = ""
        private set
    var audioTracks = emptyList<TrackOption>()
        private set
    var subtitleTracks = emptyList<TrackOption>()
        private set

    /** Un solo ciclo di vita, anche se si esce mentre il GET è ancora in corso. */
    fun open(
        context: Context,
        scope: CoroutineScope,
        startPositionMillis: Long,
        autoPlay: Boolean,
        initialVolume: Float,
        initialSpeed: Float,
    ) {
        positionMillis = startPositionMillis.coerceAtLeast(0L)
        playWhenReady = autoPlay
        isBuffering = autoPlay
        setVolume(initialVolume)
        setSpeed(initialSpeed)
        lifetime = scope.launch {
            var descriptor: ParcelFileDescriptor? = null
            var library: LibVLC? = null
            try {
                withContext(Dispatchers.IO) {
                    descriptor = stream.openDescriptor(context) { error ->
                        scope.launch { if (!released) reportError(error) }
                    }
                    ensureActive()
                    // Il loader di LibVLC 3.7 chiama System.exit se manca una
                    // libreria per l'ABI della TV. Anticipiamo il caricamento
                    // così il LinkageError resta un errore del solo player.
                    System.loadLibrary("vlc")
                    System.loadLibrary("vlcjni")
                    library = LibVLC(context, arrayListOf("--no-video-title-show", "--no-sub-autodetect-file"))
                }
                val vlc = checkNotNull(library)
                val native = MediaPlayer(vlc)
                player = native
                val media = Media(vlc, checkNotNull(descriptor).fileDescriptor)
                try {
                    // MediaCodec quando disponibile, altrimenti i decoder di VLC.
                    media.setHWDecoderEnabled(true, false)
                    if (positionMillis > 0L) media.addOption(":start-time=${positionMillis / 1000.0}")
                    if (!playWhenReady) media.addOption(":start-paused")
                    native.media = media
                } finally {
                    media.release()
                }
                // Gli eventi di LibVLC arrivano sul main thread. La riproduzione
                // parte dopo attachViews, mai con una superficie ancora assente.
                native.setEventListener { event -> if (!released) handleEvent(native, event) }
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!released) reportError(error)
            } catch (_: LinkageError) {
                if (!released) onError(null)
            } finally {
                released = true
                stream.cancel()
                val native = player
                player = null
                native?.setEventListener(null)
                native?.detachViews()
                // stop può aspettare il thread del demux: non bloccare la UI.
                // Il descrittore deve restare valido fino al rilascio di VLC.
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        native?.stop()
                    } finally {
                        native?.release()
                        library?.release()
                        try {
                            descriptor?.close() ?: stream.close()
                        } catch (_: IOException) {
                            // Il GET è già annullato e non ci sono scritture da salvare.
                        }
                    }
                }
            }
        }
    }

    private fun reportError(error: Exception) {
        onError(
            when (error) {
                is ArchiveVideoException -> error.error
                is InterruptedIOException -> ArchiveError.TIMEOUT
                is SocketException -> ArchiveError.NO_NETWORK
                else -> null
            },
        )
    }

    private fun handleEvent(native: MediaPlayer, event: MediaPlayer.Event) {
        when (event.type) {
            MediaPlayer.Event.Buffering -> isBuffering = playWhenReady && event.buffering < 100f
            MediaPlayer.Event.Playing -> {
                started = true
                isPlaying = playWhenReady
                isBuffering = false
                native.setVolume(volume)
                native.setRate(playbackSpeed)
                if (!playWhenReady && native.isPlaying) native.pause()
                refreshTracks(native)
            }
            MediaPlayer.Event.Paused -> {
                isPlaying = false
                isBuffering = false
            }
            MediaPlayer.Event.TimeChanged -> {
                // Il motore campiona la posizione ogni 500 ms, come per Media3.
                if (event.timeChanged >= 0L) positionMillis = event.timeChanged
                return
            }
            MediaPlayer.Event.LengthChanged -> {
                if (event.lengthChanged > 0L) durationMillis = event.lengthChanged
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected ->
                refreshTracks(native)
            MediaPlayer.Event.EndReached -> {
                // Anche un file illeggibile può produrre EndReached senza
                // un errore esplicito. Non saltare in silenzio tutta la coda.
                if (!started || (positionMillis == 0L && durationMillis == 0L)) return onError(null)
                if (durationMillis == 0L) durationMillis = positionMillis
                positionMillis = durationMillis
                return onEnded()
            }
            MediaPlayer.Event.EncounteredError -> return onError(null)
            else -> return
        }
        onChanged()
    }

    private fun refreshTracks(native: MediaPlayer) {
        val audioId = native.audioTrack
        audioTracks = options(native.audioTracks, audioId, "Audio")
        subtitleTracks = options(native.spuTracks, native.spuTrack, "Sottotitoli")
        if (started) audioFormatLabel = audioLabel(native, audioId)
    }

    private fun audioLabel(native: MediaPlayer, audioId: Int): String {
        if (audioId < 0) return ""
        val media = native.media ?: return ""
        try {
            for (index in 0 until media.trackCount) {
                val track = media.getTrack(index) as? IMedia.AudioTrack ?: continue
                if (track.id == audioId) {
                    val channels = AudioFormatLabels.channelsLabel(track.channels)
                    return listOfNotNull(track.codec?.takeIf { it.isNotBlank() }, channels).joinToString(" · ")
                }
            }
            return ""
        } finally {
            // Anche getMedia() trattiene un riferimento nativo.
            media.release()
        }
    }

    private fun options(
        tracks: Array<MediaPlayer.TrackDescription>?,
        selected: Int,
        prefix: String,
    ): List<TrackOption> = tracks.orEmpty().filter { it.id >= 0 }.mapIndexed { index, track ->
        TrackOption(
            label = track.name?.takeIf { it.isNotBlank() } ?: "$prefix ${index + 1}",
            group = null,
            trackIndex = track.id,
            selected = track.id == selected,
        )
    }

    fun selectAudio(id: Int) {
        player?.setAudioTrack(id)
    }

    fun selectSubtitle(id: Int?) {
        player?.setSpuTrack(id ?: -1)
    }

    fun setVolume(fraction: Float) {
        volume = if (fraction <= 0f) 0 else (100f * fraction).roundToInt().coerceIn(1, 100)
        player?.setVolume(volume)
    }

    fun setSpeed(value: Float) {
        playbackSpeed = value
        player?.setRate(value)
    }

    fun togglePlayPause() {
        playWhenReady = !playWhenReady
        val native = player ?: return
        if (!native.getVLCVout().areViewsAttached()) return
        if (playWhenReady) native.play() else if (native.isPlaying) native.pause()
    }

    fun seekTo(targetMillis: Long) {
        val native = player ?: return
        if (!native.isSeekable) return
        native.setTime(targetMillis)
        positionMillis = targetMillis
    }

    fun release() {
        released = true
        stream.cancel()
        lifetime?.cancel()
    }

    /** Solo Archivio: la TextureView permette le trasformazioni Compose sul video. */
    @Composable
    fun Video(format: VideoFormat, modifier: Modifier = Modifier) {
        val native = player ?: return
        key(native) {
            AndroidView(
                factory = { context ->
                    VLCVideoLayout(context).apply {
                        keepScreenOn = true
                        native.attachViews(this, null, true, true)
                        native.setVolume(volume)
                        native.setRate(playbackSpeed)
                        native.play()
                    }
                },
                update = {
                    val scale = when (format) {
                        VideoFormat.FIT -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
                        VideoFormat.ZOOM -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
                        VideoFormat.RATIO_16_9 -> MediaPlayer.ScaleType.SURFACE_16_9
                        VideoFormat.RATIO_4_3 -> MediaPlayer.ScaleType.SURFACE_4_3
                    }
                    if (native.videoScale != scale) native.videoScale = scale
                },
                onRelease = { if (!released) native.detachViews() },
                modifier = modifier,
            )
        }
    }
}
