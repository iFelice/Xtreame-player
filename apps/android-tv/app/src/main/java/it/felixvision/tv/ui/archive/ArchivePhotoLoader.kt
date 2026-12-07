package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import it.felixvision.tv.data.archive.ArchiveCredentials
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveFileResult
import it.felixvision.tv.data.archive.DavReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Carica e decodifica le foto dell'archivio con le **API native di Android**
 * ([BitmapFactory]): nessuna libreria di immagini e mai un caricamento a piena
 * risoluzione.
 *
 * La decodifica avviene in due passi: prima si leggono solo le dimensioni
 * (`inJustDecodeBounds`), poi si calcola il fattore [inSampleSize] che porta
 * l'immagine entro la dimensione dello schermo e solo a quel punto si
 * decodifica. Una foto da 6000×4000 occupa così circa un quarto della memoria
 * che occuperebbe a piena risoluzione.
 *
 * Il caricatore tiene in memoria solo tre foto — quella corrente e le due
 * vicine, per il precaricamento — e ricicla le altre: la memoria torna libera
 * appena si cambia foto.
 */
class ArchivePhotoLoader(
    private val dav: DavReader,
    private val targetWidthPx: Int,
    private val targetHeightPx: Int,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private data class Loaded(val key: String, val bitmap: Bitmap)

    /** Al massimo tre foto: corrente, precedente, successiva. */
    private val cache = ArrayDeque<Loaded>()

    /**
     * Carica la foto [entry] decodificata per uno schermo di
     * [targetWidthPx]×[targetHeightPx]. Restituisce `null` quando il file non è
     * scaricabile o non è un'immagine leggibile: il visualizzatore mostra un
     * avviso non bloccante e passa alla successiva, senza crash.
     */
    suspend fun load(entry: ArchiveEntry, credentials: ArchiveCredentials): Bitmap? =
        withContext(io) {
            cached(entry.url)?.let { return@withContext it }
            val downloaded = when (val result = dav.download(entry.url, credentials)) {
                is ArchiveFileResult.Success -> result.bytes
                is ArchiveFileResult.Failure -> return@withContext null
            }
            val bitmap = runCatching { decodeDownscaled(downloaded) }.getOrNull()
                ?: return@withContext null
            remember(Loaded(entry.url, bitmap))
            bitmap
        }

    /**
     * Precarica le foto vicine: chiamata per la successiva e per la precedente
     * non appena la corrente è a schermo. Gli errori si ignorano: il
     * precaricamento non deve mai disturbare quello che si sta guardando.
     */
    suspend fun preload(entries: List<ArchiveEntry>, credentials: ArchiveCredentials) {
        entries.forEach { entry ->
            runCatching { load(entry, credentials) }
        }
    }

    /** Libera la memoria di tutte le foto caricate (uscita dal visualizzatore). */
    fun release() {
        cache.forEach { loaded -> if (!loaded.bitmap.isRecycled) loaded.bitmap.recycle() }
        cache.clear()
    }

    /** Ricorda [loaded] e libera quella che esce dalle tre più recenti. */
    private fun remember(loaded: Loaded) {
        cache.removeAll { it.key == loaded.key }
        cache.addLast(loaded)
        while (cache.size > MAX_CACHED) {
            val removed = cache.removeFirst()
            if (!removed.bitmap.isRecycled) removed.bitmap.recycle()
        }
    }

    /** Bitmap in cache, se c'è e non è stata riciclata. */
    fun cached(url: String): Bitmap? =
        cache.firstOrNull { it.key == url }?.bitmap?.takeIf { !it.isRecycled }

    /**
     * Decodifica ridimensionata: prima le dimensioni, poi il fattore di
     * campionamento. Nessuna chiamata a piena risoluzione.
     */
    fun decodeDownscaled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /**
     * Fattore di campionamento (potenza di due) che porta l'immagine entro la
     * dimensione dello schermo; 1 se è già abbastanza piccola.
     */
    fun sampleSize(width: Int, height: Int): Int {
        val target = targetWidthPx.coerceAtLeast(1)
        val targetHeight = targetHeightPx.coerceAtLeast(1)
        var sample = 1
        var currentWidth = width
        var currentHeight = height
        while (currentWidth / 2 >= target && currentHeight / 2 >= targetHeight) {
            currentWidth /= 2
            currentHeight /= 2
            sample *= 2
        }
        return sample
    }

    companion object {
        /** Foto tenute in memoria: corrente più le due vicine. */
        const val MAX_CACHED = 3
    }
}
