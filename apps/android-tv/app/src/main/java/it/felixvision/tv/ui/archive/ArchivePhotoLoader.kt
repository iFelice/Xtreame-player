package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Movie
import it.felixvision.tv.data.archive.ArchiveCredentials
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveFileResult
import it.felixvision.tv.data.archive.ArchiveFiles
import it.felixvision.tv.data.archive.DavReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Carica le immagini statiche con le **API native di Android** ([BitmapFactory])
 * e usa [Movie] per le GIF animate: nessuna libreria di immagini aggiuntiva.
 *
 * La decodifica legge prima le dimensioni e poi sceglie un campionamento che
 * considera il lato dominante dell'immagine: una panoramica o una foto
 * verticale viene ridotta anche quando l'altro lato è più piccolo dello
 * schermo.
 *
 * Il caricatore mantiene al massimo tre foto (corrente e vicine). Quando una
 * bitmap esce dalla cache ne viene eliminato il riferimento, ma non viene
 * chiamato `recycle()`: Compose può ancora averla in uso per disegnare il frame
 * corrente. Sarà il garbage collector a liberarla quando non esistono più
 * riferimenti. Le richieste vengono serializzate per limitare la memoria
 * temporanea durante la navigazione rapida.
 */
class ArchivePhotoLoader(
    private val dav: DavReader,
    private val targetWidthPx: Int,
    private val targetHeightPx: Int,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val animationDecoder: ArchivePhotoAnimationDecoder = AndroidArchivePhotoAnimationDecoder,
) {

    private data class Loaded(val key: String, val asset: ArchivePhotoAsset)

    private val cacheLock = Any()
    private val cache = ArrayDeque<Loaded>()
    /** Evita richieste simultanee quando le frecce arrivano in rapida sequenza. */
    private val loadMutex = Mutex()
    /** Invalida le richieste avviate prima della chiusura del visualizzatore. */
    private var cacheGeneration = 0L

    /**
     * Carica la foto [entry] decodificata per uno schermo di
     * [targetWidthPx]×[targetHeightPx]. Restituisce `null` quando il file non è
     * scaricabile o non è un'immagine leggibile.
     */
    suspend fun load(entry: ArchiveEntry, credentials: ArchiveCredentials): Bitmap? =
        loadAsset(entry, credentials)?.previewBitmap

    /** Carica l'immagine preservando l'animazione GIF quando presente. */
    suspend fun loadAsset(entry: ArchiveEntry, credentials: ArchiveCredentials): ArchivePhotoAsset? {
        val generation = currentGeneration()
        return withContext(io) {
            loadMutex.withLock {
                cached(entry.url)?.let { return@withLock it }

                val downloaded = when (val result = dav.download(entry.url, credentials)) {
                    is ArchiveFileResult.Success -> result.bytes
                    is ArchiveFileResult.Failure -> return@withLock null
                }
                currentCoroutineContext().ensureActive()

                val asset = try {
                    decodeAsset(entry, downloaded)
                } catch (_: Exception) {
                    null
                } ?: return@withLock null

                // La decodifica è sincrona: una freccia premuta nel frattempo può
                // aver cancellato questa richiesta. Non aggiungere asset obsoleti
                // alla cache in quel caso.
                currentCoroutineContext().ensureActive()
                remember(Loaded(entry.url, asset), generation)
                asset
            }
        }
    }

    /**
     * Precarica le foto vicine. Gli errori di una foto non disturbano quella
     * corrente, ma la cancellazione del visualizzatore deve propagarsi: in
     * particolare non va inghiottita da `runCatching`.
     */
    suspend fun preload(entries: List<ArchiveEntry>, credentials: ArchiveCredentials) {
        for (entry in entries) {
            try {
                load(entry, credentials)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Il precaricamento è best-effort; il caricamento corrente
                // mostrerà il proprio messaggio se non riesce.
            }
        }
    }

    /**
     * Rilascia la cache all'uscita dal visualizzatore. Le richieste più vecchie
     * non potranno ripopolarla quando terminano; le bitmap non vengono riciclate
     * mentre una Image di Compose potrebbe ancora disegnarle.
     */
    fun release() {
        synchronized(cacheLock) {
            cacheGeneration++
            cache.clear()
        }
    }

    private fun currentGeneration(): Long = synchronized(cacheLock) { cacheGeneration }

    /** Ricorda [loaded] se la richiesta appartiene ancora alla sessione attiva. */
    private fun remember(loaded: Loaded, generation: Long) {
        synchronized(cacheLock) {
            if (generation != cacheGeneration) return@synchronized
            cache.removeAll { it.key == loaded.key }
            cache.addLast(loaded)
            while (cache.size > MAX_CACHED) {
                // Eliminare il riferimento è sicuro anche se la UI conserva
                // ancora l'asset; non chiamare Bitmap.recycle() qui.
                cache.removeFirst()
            }
        }
    }

    /** Asset in cache, se presente; l'accesso aggiorna l'ordine LRU. */
    private fun cached(url: String): ArchivePhotoAsset? = synchronized(cacheLock) {
        val loaded = cache.firstOrNull { it.key == url } ?: return@synchronized null
        cache.remove(loaded)
        cache.addLast(loaded)
        loaded.asset
    }

    @Suppress("DEPRECATION")
    private fun decodeAsset(entry: ArchiveEntry, bytes: ByteArray): ArchivePhotoAsset? {
        if (isGif(entry)) {
            val animation = animationDecoder.decode(bytes)
            if (animation != null && animation.width > 0 && animation.height > 0) {
                val width = animation.width
                val height = animation.height
                val sample = sampleSize(width, height)
                val previewWidth = (width / sample).coerceAtLeast(1)
                val previewHeight = (height / sample).coerceAtLeast(1)
                val preview = Bitmap.createBitmap(previewWidth, previewHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(preview)
                canvas.scale(
                    previewWidth.toFloat() / width,
                    previewHeight.toFloat() / height,
                )
                animation.setTime(0)
                animation.draw(canvas, 0f, 0f)
                return ArchivePhotoAsset.Animated(
                    animation = animation,
                    previewBitmap = preview,
                    width = width,
                    height = height,
                    durationMillis = animation.durationMillis.coerceAtLeast(1),
                )
            }
        }
        return decodeDownscaled(bytes)?.let { ArchivePhotoAsset.Still(it) }
    }

    private fun isGif(entry: ArchiveEntry): Boolean =
        ArchiveFiles.extensionOf(entry.name) == "gif" ||
            entry.contentType?.substringBefore(';')?.trim()?.equals("image/gif", ignoreCase = true) == true

    /**
     * Decodifica ridimensionata: prima le dimensioni, poi il fattore di
     * campionamento. Il calcolo di [sampleSize] non richiede che entrambi i lati
     * superino la misura dello schermo, condizione che lasciava enormi le
     * immagini panoramiche e verticali.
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
     * Fattore di campionamento basato sul lato dominante rispetto allo schermo.
     * Si sceglie la potenza di due più vicina al rapporto di riduzione: così
     * anche le panoramiche e le immagini verticali vengono ridotte senza
     * lasciare bitmap molto più grandi del necessario.
     */
    fun sampleSize(width: Int, height: Int): Int =
        archiveSampleSize(width, height, targetWidthPx, targetHeightPx)

    companion object {
        /** Foto tenute in memoria: corrente più le due vicine. */
        const val MAX_CACHED = 3
    }
}

internal fun archiveSampleSize(width: Int, height: Int, targetWidthPx: Int, targetHeightPx: Int): Int {
    if (width <= 0 || height <= 0) return 1
    val targetWidth = targetWidthPx.coerceAtLeast(1)
    val targetHeight = targetHeightPx.coerceAtLeast(1)
    val dominantScale = maxOf(
        width.toDouble() / targetWidth,
        height.toDouble() / targetHeight,
    )
    var sample = 1
    while (sample <= Int.MAX_VALUE / 2 && sample * 2.0 <= dominantScale) {
        sample *= 2
    }
    // InSampleSize lavora meglio con potenze di due. Se siamo già oltre
    // metà del passo successivo, arrotondiamo in alto: un lieve upscaling è
    // preferibile a tenere in cache bitmap quasi quattro volte più grandi.
    if (sample <= Int.MAX_VALUE / 2 && dominantScale / sample >= sqrt(2.0)) {
        sample *= 2
    }
    return sample
}

@Suppress("DEPRECATION")
private object AndroidArchivePhotoAnimationDecoder : ArchivePhotoAnimationDecoder {
    override fun decode(bytes: ByteArray): ArchivePhotoAnimation? =
        Movie.decodeByteArray(bytes, 0, bytes.size)?.let(::AndroidArchivePhotoAnimation)
}

@Suppress("DEPRECATION")
private class AndroidArchivePhotoAnimation(
    private val movie: Movie,
) : ArchivePhotoAnimation {
    override val width: Int get() = movie.width()
    override val height: Int get() = movie.height()
    override val durationMillis: Int get() = movie.duration()

    override fun setTime(timeMillis: Int) {
        movie.setTime(timeMillis)
    }

    override fun draw(canvas: Canvas, x: Float, y: Float) {
        movie.draw(canvas, x, y)
    }
}
