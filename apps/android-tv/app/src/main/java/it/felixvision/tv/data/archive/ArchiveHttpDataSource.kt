@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package it.felixvision.tv.data.archive

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.DefaultHttpDataSource
import it.felixvision.tv.core.AppLog

/**
 * Sorgente dati del player per i video dell'archivio.
 *
 * Estende [DefaultHttpDataSource] (che gestisce già `Range` per il seek, le
 * richieste parziali e la ripresa dopo un'interruzione) e aggiunge una regola
 * sola: l'intestazione `Authorization: Basic …` viene messa **soltanto** se la
 * richiesta finisce sull'host dell'archivio ([ArchiveAddresses.sameOrigin]).
 *
 * Perché serve: `DefaultHttpDataSource` riapplica le proprietà predefinite a
 * ogni richiesta, redirect compresi. Con un archivio dietro un reverse proxy
 * che rimanda altrove, le credenziali arriverebbero a un host diverso da
 * quello configurato. Qui no: prima di ogni [open] si guarda l'origine e, se
 * non è quella dell'archivio, l'intestazione non viene messa e la richiesta si
 * ferma.
 *
 * Nei log non compare mai l'indirizzo completo: solo [WebDavClient.logTarget],
 * perché il percorso può contenere nomi di file personali.
 */
class ArchiveHttpDataSource(
    private val archiveOrigin: String,
    private val credentials: ArchiveCredentials,
) : BaseDataSource(/* isNetwork= */ true) {

    /**
     * Sorgente vera: [DefaultHttpDataSource] gestisce già `Range`, le richieste
     * parziali, i redirect in-protocollo e la ripresa dopo un'interruzione.
     */
    private var current: DefaultHttpDataSource? = null
    private var open = false

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        if (ArchiveAddresses.originOf(url) != archiveOrigin) {
            // Host diverso da quello dell'archivio: nessuna credenziale e
            // nessuna richiesta. Il player lo vede come errore di lettura.
            throw ArchiveHostMismatchException()
        }
        transferInitializing(dataSpec)
        // L'intestazione si aggiunge **qui**, per la singola richiesta: le
        // proprietà predefinite non vengono usate, così valgono solo per
        // l'origine controllata poco sopra.
        val spec = dataSpec.withAdditionalHeaders(
            mapOf("Authorization" to credentials.basicHeader()),
        )
        val source = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(false)
            .createDataSource()
        source.addTransferListener(
            object : TransferListener {
                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
                    transferInitializing(dataSpec)

                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
                    transferStarted(dataSpec)

                override fun onBytesTransferred(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                    bytesTransferred: Int,
                ) = bytesTransferred(bytesTransferred)

                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) =
                    transferEnded()
            },
        )
        current = source
        val length = try {
            source.open(spec)
        } catch (error: Exception) {
            AppLog.warn("Archivio: apertura non riuscita su ${WebDavClient.logTarget(url)}")
            throw error
        }
        open = true
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        current?.read(buffer, offset, length) ?: 0

    override fun getUri(): Uri? = current?.uri

    override fun close() {
        if (open) {
            open = false
            transferEnded()
        }
        current?.close()
        current = null
    }

    companion object {

        /**
         * Fabbrica per il player: una sorgente nuova per ogni richiesta, con
         * l'origine dell'archivio fissata all'apertura del video.
         */
        fun factory(archive: Archive): DataSource.Factory {
            val origin = ArchiveAddresses.originOf(archive.url).orEmpty()
            val credentials = archive.credentials
            return DataSource.Factory { ArchiveHttpDataSource(origin, credentials) }
        }

        /** Come [factory], con origine e credenziali esplicite (usata dai test). */
        fun factoryFor(origin: String, credentials: ArchiveCredentials): DataSource.Factory =
            DataSource.Factory { ArchiveHttpDataSource(origin, credentials) }
    }
}

/**
 * La richiesta sarebbe finita su un host diverso da quello dell'archivio: è il
 * caso in cui la sorgente si ferma invece di mandare le credenziali altrove.
 */
class ArchiveHostMismatchException :
    java.io.IOException("La richiesta uscirebbe dall'host dell'archivio")
