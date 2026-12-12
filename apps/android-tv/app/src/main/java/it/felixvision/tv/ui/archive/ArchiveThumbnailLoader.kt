package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.ArchiveVideoStream
import it.felixvision.tv.data.archive.WebDavClient
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

/** Cache in RAM della sola sezione aperta. Il visualizzatore ha una cache distinta. */
internal class ArchiveThumbnailLoader(private val client: WebDavClient, private val archive: Archive) {
    private val cache = object : LruCache<ArchiveEntry, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: ArchiveEntry, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun load(entry: ArchiveEntry): Bitmap? {
        if (entry.isFolder) return null
        cache.get(entry)?.let { return it }
        val thumbnail = slots.withPermit {
            withTimeoutOrNull(8_000L) {
                withContext(Dispatchers.IO) { decode(entry) }
            }
        }
        if (thumbnail != null) cache.put(entry, thumbnail)
        return thumbnail
    }

    // I decoder Android sono sincroni. Quando la cella esce dalla vista si
    // interrompe il GET anche se il decoder è ancora bloccato in lettura.
    private suspend fun decode(entry: ArchiveEntry): Bitmap? = suspendCancellableCoroutine { task ->
        val result = try {
            when (entry.kind) {
                ArchiveKind.FOLDER -> null
                ArchiveKind.PHOTO -> {
                    val active = AtomicReference<Call>()
                    task.invokeOnCancellation { active.get()?.cancel() }
                    readPhoto(entry) { call ->
                        active.set(call)
                        if (!task.isActive) call.cancel()
                    }
                }
                ArchiveKind.VIDEO -> {
                    ArchiveVideoStream(client, archive, entry, preview = true).use { stream ->
                        task.invokeOnCancellation { stream.cancel() }
                        videoFrame(stream)
                    }
                }
            }
        } catch (_: Exception) {
            // Un'immagine non valida o un codec assente non impediscono di
            // aprire la voce con il suo visualizzatore (incluso LibVLC).
            null
        }
        task.resume(result)
    }

    /** Dimensioni e immagine campionata dallo stesso GET, senza tenere in RAM tutto il file. */
    private fun readPhoto(entry: ArchiveEntry, onCall: (Call) -> Unit): Bitmap? {
        if ((entry.sizeBytes ?: 0L) > WebDavClient.DEFAULT_MAX_BYTES) return null
        client.openPreview(archive, entry, onCall = onCall).use { response ->
            if (response.body.contentLength() > WebDavClient.DEFAULT_MAX_BYTES) return null
            val source = response.body.source()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // peek trattiene solo l'intestazione. Anche una risposta chunked
            // malformata non può far crescere il buffer senza limite.
            source.peek().limited(1024L * 1024L).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = archiveSampleSize(bounds.outWidth, bounds.outHeight, WIDTH, HEIGHT)
            }
            return source.limited(WebDavClient.DEFAULT_MAX_BYTES).use { BitmapFactory.decodeStream(it, null, options) }
        }
    }

    private fun BufferedSource.limited(limit: Long): InputStream = object : ForwardingSource(this) {
        private var left = limit
        override fun read(sink: Buffer, byteCount: Long): Long {
            if (left == 0L) return -1L
            val read = super.read(sink, minOf(byteCount, left))
            if (read > 0L) left -= read
            return read
        }
    }.buffer().inputStream()

    /** Il retriever vede solo byte, mai indirizzi, redirect o credenziali. */
    private fun videoFrame(stream: ArchiveVideoStream): Bitmap? {
        val length = stream.open()
        val source = object : MediaDataSource() {
            override fun getSize(): Long = length
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                return stream.readAt(position, size, buffer, offset).takeIf { it > 0 } ?: -1
            }
            override fun close() = stream.cancel()
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            val sync = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(1_000_000L, sync, WIDTH, HEIGHT)
            } else {
                // Android 8.0 non sa estrarre direttamente un frame piccolo.
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                if (w == null || h == null || w.toLong() * h !in 1L..2_073_600L) return null
                val frame = retriever.getFrameAtTime(1_000_000L, sync) ?: return null
                val factor = minOf(1f, WIDTH.toFloat() / frame.width, HEIGHT.toFloat() / frame.height)
                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * factor).roundToInt().coerceAtLeast(1),
                    (frame.height * factor).roundToInt().coerceAtLeast(1),
                    true,
                )
            }
        } finally {
            retriever.release()
        }
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 180
        val slots = Semaphore(2)
    }
}
