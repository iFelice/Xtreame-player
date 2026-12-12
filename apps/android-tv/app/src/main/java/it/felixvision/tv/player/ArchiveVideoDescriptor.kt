package it.felixvision.tv.player

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import it.felixvision.tv.data.archive.ArchiveVideoStream
import java.io.IOException
import kotlin.concurrent.thread

/**
 * LibVLC riceve un file virtuale privato e in sola lettura, non un URL WebDAV.
 * Android traduce letture e seek in richieste al nostro client. L'apertura
 * avviene su IO; le callback non devono girare sul thread che apre il file.
 */
internal fun ArchiveVideoStream.openDescriptor(
    context: Context,
    onReadError: (IOException) -> Unit,
): ParcelFileDescriptor {
    val length = open()
    val storage = context.getSystemService(StorageManager::class.java)
    if (length < 0L || storage == null) return openPipe(onReadError)

    val worker = HandlerThread("WebDAV-video").apply { start() }
    val callback = object : ProxyFileDescriptorCallback() {
        override fun onGetSize(): Long = length

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
            readAt(offset, size, data)
        } catch (error: IOException) {
            onReadError(error)
            throw ErrnoException("read", OsConstants.EIO)
        }

        override fun onRelease() {
            worker.quitSafely()
            close()
        }
    }
    return try {
        storage.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            callback,
            Handler(worker.looper),
        )
    } catch (error: Exception) {
        worker.quitSafely()
        // Alcuni firmware TV non forniscono il servizio dei file virtuali.
        if (error !is IOException && error !is UnsupportedOperationException) throw error
        openPipe(onReadError)
    }
}

/** Senza dimensione nota si può ancora riprodurre in sequenza, ma non fare seek. */
private fun ArchiveVideoStream.openPipe(onReadError: (IOException) -> Unit): ParcelFileDescriptor {
    val (reader, writer) = ParcelFileDescriptor.createPipe()
    thread(name = "WebDAV-video-pipe") {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(writer).use { output ->
                val buffer = ByteArray(64 * 1024)
                var offset = 0L
                while (true) {
                    val count = readAt(offset, buffer.size, buffer)
                    if (count == 0) break
                    output.write(buffer, 0, count)
                    offset += count
                }
            }
        } catch (error: IOException) {
            onReadError(error)
        } finally {
            close()
        }
    }
    return reader
}
