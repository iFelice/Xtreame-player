package it.felixvision.tv.data.archive

import java.io.Closeable
import java.io.IOException
import okhttp3.Call
import okhttp3.Response

/** Errore mostrabile senza includere URL, percorso o credenziali. */
internal class ArchiveVideoException(val error: ArchiveError) : IOException(error.message)

/**
 * Lettura a posizione di un solo file WebDAV. Le letture consecutive usano
 * lo stesso GET; un salto (anche all'indice in fondo a un MOV/MP4) lo riapre
 * con Range. Non si conserva il video né in memoria né su disco.
 *
 * Un solo lettore alla volta. Solo [cancel] è chiamato anche dal thread UI,
 * per interrompere subito una richiesta quando si esce o si cambia file.
 */
internal class ArchiveVideoStream(
    private val client: WebDavClient,
    private val archive: Archive,
    private val video: ArchiveEntry,
    private val preview: Boolean = false,
) : Closeable {
    // Solo il fotogramma della griglia ha un budget, anche se il NAS ignora Range.
    private var previewRequestsLeft = 12
    private var previewBytesLeft = 2 * 1024 * 1024
    @Volatile private var cancelled = false
    @Volatile private var call: Call? = null
    private var response: Response? = null
    private var position = 0L
    private var size = -1L
    private var rangeEnd = -1L

    /** Restituisce la dimensione reale, oppure -1 per un flusso senza lunghezza. */
    fun open(): Long {
        openAt(0L)
        return size
    }

    private fun openAt(offset: Long) {
        response?.close()
        response = null
        if (cancelled) throw IOException("Lettura interrotta")
        val onCall: (Call) -> Unit = {
            call = it
            if (cancelled) it.cancel()
        }
        val next = if (preview) {
            if (previewRequestsLeft-- <= 0 || previewBytesLeft <= 0) throw IOException("Limite anteprima")
            client.openPreview(archive, video, offset, onCall)
        } else {
            client.openVideo(archive, video, offset, onCall)
        }
        response = next
        rangeEnd = -1L
        val length = when (next.code) {
            200 -> next.body.contentLength()
            206 -> {
                val range = CONTENT_RANGE.matchEntire(next.header("Content-Range").orEmpty())
                    ?: invalidResponse()
                val first = range.groupValues[1].toLongOrNull() ?: invalidResponse()
                val last = range.groupValues[2].toLongOrNull() ?: invalidResponse()
                val total = when (val value = range.groupValues[3]) {
                    "*" -> size
                    else -> value.toLongOrNull() ?: invalidResponse()
                }
                val received = next.body.contentLength()
                if (first != offset || last < first || last == Long.MAX_VALUE ||
                    (total >= 0L && last >= total) || (received >= 0L && received != last - first + 1L)
                ) invalidResponse()
                rangeEnd = last
                total
            }
            else -> invalidResponse()
        }
        if (length == 0L || (size > 0L && length > 0L && length != size)) invalidResponse()
        if (size < 0L) size = length.takeIf { it > 0L } ?: video.sizeBytes?.takeIf { it > 0L } ?: -1L
        // Alcuni NAS ignorano Range e restituiscono 200 dall'inizio. Non dare
        // al decoder i byte iniziali al posto di quelli richiesti.
        if (next.code == 200 && offset > 0L) {
            // Mai scorrere un intero film solo per ricavarne l'icona.
            if (preview) invalidResponse()
            next.body.source().skip(offset)
        }
        position = offset
    }

    /** Il descrittore Android richiede il blocco completo, tranne a fine file. */
    fun readAt(offset: Long, count: Int, target: ByteArray, targetOffset: Int = 0): Int {
        if (cancelled) throw IOException("Lettura interrotta")
        if (size >= 0L && offset >= size) return 0
        if (offset != position) openAt(offset)
        var copied = 0
        while (copied < count && (size < 0L || position < size)) {
            // Un server può rispondere con una porzione più corta di bytes=N-.
            if (rangeEnd >= 0L && position > rangeEnd) openAt(position)
            var wanted = (count - copied).toLong()
            if (size >= 0L) wanted = minOf(wanted, size - position)
            if (rangeEnd >= 0L) wanted = minOf(wanted, rangeEnd + 1L - position)
            if (preview && wanted > previewBytesLeft) throw IOException("Limite anteprima")
            val body = response?.body ?: invalidResponse()
            val read = body.source().read(target, targetOffset + copied, wanted.toInt())
            if (read < 0) {
                if (position < size || position <= rangeEnd) invalidResponse()
                break
            }
            copied += read
            if (preview) previewBytesLeft -= read
            position += read
        }
        return copied
    }

    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    override fun close() {
        cancelled = true
        response?.close()
        response = null
        call = null
    }

    private fun invalidResponse(): Nothing = throw ArchiveVideoException(ArchiveError.INVALID_RESPONSE)

    private companion object {
        val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
    }
}
