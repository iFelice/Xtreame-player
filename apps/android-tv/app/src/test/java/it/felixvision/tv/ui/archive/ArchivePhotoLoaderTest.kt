package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.archive.ArchiveCredentials
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveFileResult
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.DavProbeResult
import it.felixvision.tv.data.archive.DavReader
import it.felixvision.tv.data.archive.DavResult
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ArchivePhotoLoaderTest {

    private val root = "https://dav.esempio.test/dav"
    private val credentials = ArchiveCredentials("demo", "demo-password")

    private class ImageDav(private val imageBytes: ByteArray) : DavReader {
        override suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult =
            DavResult.Success(emptyList())

        override suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult =
            DavProbeResult.Ok

        override suspend fun download(
            url: String,
            credentials: ArchiveCredentials,
            rangeStart: Long?,
        ): ArchiveFileResult = ArchiveFileResult.Success(imageBytes)
    }

    private class BlockingImageDav(private val imageBytes: ByteArray) : DavReader {
        private val downloadCalls = AtomicInteger()
        val firstDownloadStarted = CompletableDeferred<Unit>()
        val finishFirstDownload = CompletableDeferred<Unit>()
        val downloadCount: Int get() = downloadCalls.get()

        override suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult =
            DavResult.Success(emptyList())

        override suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult =
            DavProbeResult.Ok

        override suspend fun download(
            url: String,
            credentials: ArchiveCredentials,
            rangeStart: Long?,
        ): ArchiveFileResult {
            if (downloadCalls.incrementAndGet() == 1) {
                firstDownloadStarted.complete(Unit)
                finishFirstDownload.await()
            }
            return ArchiveFileResult.Success(imageBytes)
        }
    }

    private class FakeArchivePhotoAnimation : ArchivePhotoAnimation {
        override val width = 4
        override val height = 4
        override val durationMillis = 160

        override fun setTime(timeMillis: Int) = Unit

        override fun draw(canvas: Canvas, x: Float, y: Float) = Unit
    }

    @Test
    fun `il campionamento considera il lato dominante di panoramiche e verticali`() {
        val loader = ArchivePhotoLoader(
            dav = ImageDav(pngBytes()),
            targetWidthPx = 1920,
            targetHeightPx = 1080,
        )

        assertEquals(4, loader.sampleSize(width = 10_000, height = 2_000))
        assertEquals(8, loader.sampleSize(width = 2_000, height = 10_000))
        assertEquals(2, loader.sampleSize(width = 3_000, height = 2_000))
        assertEquals(1, loader.sampleSize(width = 1920, height = 1080))
        assertEquals(1, loader.sampleSize(width = 0, height = 0))
    }

    @Test
    fun `una GIF viene mantenuta come immagine animata`() = runBlocking {
        val animationDecoderCalls = AtomicInteger()
        val loader = ArchivePhotoLoader(
            dav = ImageDav(animatedGifBytes()),
            targetWidthPx = 1920,
            targetHeightPx = 1080,
            animationDecoder = ArchivePhotoAnimationDecoder { bytes ->
                assertTrue(bytes.isNotEmpty())
                animationDecoderCalls.incrementAndGet()
                FakeArchivePhotoAnimation()
            },
        )
        val gif = ArchiveEntry(
            name = "animazione.gif",
            url = "$root/animazione.gif",
            kind = ArchiveKind.PHOTO,
            contentType = "image/gif",
        )

        val animated = checkNotNull(loader.loadAsset(gif, credentials) as? ArchivePhotoAsset.Animated)

        assertEquals(4, animated.width)
        assertEquals(4, animated.height)
        assertEquals(160, animated.durationMillis)
        assertEquals(1, animationDecoderCalls.get())
    }

    @Test
    fun `il rilascio impedisce a una richiesta in corso di ripopolare la cache`() = runBlocking {
        val dav = BlockingImageDav(pngBytes())
        val loader = ArchivePhotoLoader(
            dav = dav,
            targetWidthPx = 1920,
            targetHeightPx = 1080,
        )
        val entry = ArchiveEntry(name = "photo.png", url = "$root/photo.png", kind = ArchiveKind.PHOTO)
        val inFlight = async { loader.load(entry, credentials) }

        withTimeout(5_000L) { dav.firstDownloadStarted.await() }
        loader.release()
        dav.finishFirstDownload.complete(Unit)

        assertNotNull(inFlight.await())
        assertNotNull(loader.load(entry, credentials))
        assertEquals(2, dav.downloadCount)
    }

    @Test
    fun `la bitmap espulsa dalla cache non viene riciclata mentre puo essere usata dalla UI`() = runBlocking {
        val imageBytes = pngBytes()
        val loader = ArchivePhotoLoader(
            dav = ImageDav(imageBytes),
            targetWidthPx = 1920,
            targetHeightPx = 1080,
        )
        val entries = (0..ArchivePhotoLoader.MAX_CACHED).map { index ->
            ArchiveEntry(
                name = "$index.png",
                url = "$root/$index.png",
                kind = ArchiveKind.PHOTO,
            )
        }

        val heldByViewer = checkNotNull(loader.load(entries.first(), credentials))
        entries.drop(1).forEach { entry ->
            assertNotNull(loader.load(entry, credentials))
        }

        // La prima bitmap è stata espulsa dalla cache, ma il visualizzatore può
        // ancora averla nel proprio stato finché Compose non completa il frame.
        assertFalse(heldByViewer.isRecycled)
        loader.release()
        assertFalse(heldByViewer.isRecycled)
    }

    private fun animatedGifBytes(): ByteArray = Base64.getDecoder().decode(
        "R0lGODlhBAAEAIEAAAAAAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQICgAAACwAAAAABAAEAAAICQABCBxIsCCAgAAh+QQICgAAACwAAAAABAAEAIH///8AAAAAAAAAAAAICQABCBxIsCCAgAA7",
    )

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            bitmap.recycle()
            output.toByteArray()
        }
    }
}
