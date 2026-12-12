package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.archive.ArchiveCredentials
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveError
import it.felixvision.tv.data.archive.ArchiveFileResult
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.DavProbeResult
import it.felixvision.tv.data.archive.DavReader
import it.felixvision.tv.data.archive.DavResult
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Visualizzatore delle foto: una alla volta, nome e posizione, frecce che si
 * fermano ai bordi, presentazione automatica con il tempo simulato
 * ([androidx.compose.ui.test.junit4.ComposeTestRule.mainClock]) e Indietro che
 * torna all'elenco ricordando la foto vista.
 *
 * La maggior parte dei test usa un [FakeDav] che risponde "non trovato" per
 * verificare l'avviso e la navigazione; il test di pressione rapida usa invece
 * immagini PNG valide per esercitare caricamento e cache.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class ArchivePhotoViewerTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val root = "https://dav.esempio.test/dav"

    private val photos = listOf(
        ArchiveEntry(name = "01.jpg", url = "$root/01.jpg", kind = ArchiveKind.PHOTO),
        ArchiveEntry(name = "02.jpg", url = "$root/02.jpg", kind = ArchiveKind.PHOTO),
        ArchiveEntry(name = "03.jpg", url = "$root/03.jpg", kind = ArchiveKind.PHOTO),
    )

    private class FakeDav(
        private val imageResult: ArchiveFileResult = ArchiveFileResult.Failure(ArchiveError.NOT_FOUND),
    ) : DavReader {
        override suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult =
            DavResult.Success(emptyList())

        override suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult =
            DavProbeResult.Ok

        override suspend fun download(
            url: String,
            credentials: ArchiveCredentials,
            rangeStart: Long?,
        ): ArchiveFileResult = imageResult
    }

    private fun loader(dav: DavReader = FakeDav()) = ArchivePhotoLoader(
        dav = dav,
        targetWidthPx = 1920,
        targetHeightPx = 1080,
    )

    @Test
    fun `mostra nome e posizione della foto aperta`() {
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).assertIsDisplayed()
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertTextEquals("01.jpg")
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("1/3")
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 5 s")
        rule.onNodeWithTag(ARCHIVE_VIEWER_SLIDESHOW_TAG).assertTextEquals("Presentazione ferma")
    }

    @Test
    fun `destra e sinistra cambiano foto e si fermano ai bordi`() {
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertTextEquals("02.jpg")
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("2/3")

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("1/3")

        // A sinistra della prima non si va oltre.
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("1/3")
    }

    @Test
    fun `frecce destra ripetute con immagini caricate mantengono stabile il visualizzatore`() {
        val manyPhotos = (1..12).map { number ->
            ArchiveEntry(
                name = "$number.png",
                url = "$root/$number.png",
                kind = ArchiveKind.PHOTO,
            )
        }
        val imageLoader = loader(FakeDav(ArchiveFileResult.Success(pngBytes())))
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = manyPhotos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = imageLoader,
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithTag(ARCHIVE_VIEWER_IMAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }

        repeat(10) {
            rule.onNodeWithTag(ARCHIVE_VIEWER_TAG)
                .performKeyInput { pressKey(Key.DirectionRight) }
        }
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithTag(ARCHIVE_VIEWER_IMAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }

        // Dopo una raffica il banner può essere già scaduto: l'identità
        // verificata è quella dell'immagine stessa, non della didascalia.
        rule.onNodeWithContentDescription("11.png").assertIsDisplayed()
        rule.onNodeWithTag(ARCHIVE_VIEWER_IMAGE_TAG).assertIsDisplayed()
    }

    @Test
    fun `zoom rotazione e frecce funzionano sulla foto ingrandita`() {
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(FakeDav(ArchiveFileResult.Success(pngBytes()))),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithTag(ARCHIVE_VIEWER_IMAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Plus) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.R) }
        rule.waitForIdle()
        val viewer = rule.onNodeWithTag(ARCHIVE_VIEWER_TAG)
        viewer.performKeyInput { pressKey(Key.DirectionRight) }
        viewer.performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertDoesNotExist()

        // OK ripristina ma non riapre i banner. Su li richiama sulla stessa foto.
        viewer.performKeyInput { pressKey(Key.DirectionCenter) }
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertDoesNotExist()
        viewer.performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("1/3")
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 5 s")
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertIsDisplayed()
    }

    @Test
    fun `tre secondi per entrambi i banner poi solo Su o Giu anche in presentazione`() {
        val imageLoader = loader(FakeDav(ArchiveFileResult.Success(pngBytes())))
        val intervals = mutableListOf<Int>()
        var viewed: ArchiveEntry? = null
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials.EMPTY,
                    loader = imageLoader,
                    slideshowSeconds = 3,
                    scale = scale,
                    onSlideshowSecondsChange = { intervals += it },
                    onFocusReturn = { viewed = it },
                )
            }
        }
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithTag(ARCHIVE_VIEWER_IMAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        val viewer = rule.onNodeWithTag(ARCHIVE_VIEWER_TAG)
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(3_100L)
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertDoesNotExist()
        viewer.performKeyInput { pressKey(Key.DirectionRight) }
        rule.mainClock.advanceTimeBy(100L)
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertDoesNotExist()
        viewer.performKeyInput { pressKey(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(100L)
        rule.onNodeWithTag(ARCHIVE_VIEWER_SLIDESHOW_TAG).assertDoesNotExist()
        rule.mainClock.advanceTimeBy(3_100L)
        rule.mainClock.autoAdvance = true
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithTag(ARCHIVE_VIEWER_IMAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertDoesNotExist()
        viewer.performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("3/3")
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 3 s")
        assertEquals(emptyList<Int>(), intervals)
        viewer.performKeyInput { pressKey(Key.DirectionUp) }
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 5 s")
        assertEquals(listOf(5), intervals)
        rule.mainClock.advanceTimeBy(3_100L)
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_VIEWER_NAME_TAG).assertDoesNotExist()
        viewer.performKeyInput { pressKey(Key.Back) }
        rule.runOnIdle { assertEquals(photos.last(), viewed) }
    }

    @Test
    fun `OK avvia e ferma la presentazione`() {
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_SLIDESHOW_TAG).assertTextEquals("Presentazione in corso")

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_SLIDESHOW_TAG).assertTextEquals("Presentazione ferma")
    }

    @Test
    fun `la presentazione avanza con il tempo simulato e si salva l'intervallo`() {
        var saved: Int? = null
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(),
                    slideshowSeconds = 3,
                    scale = scale,
                    onSlideshowSecondsChange = { seconds -> saved = seconds },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 3 s")

        // Su porta a 5 secondi (le scelte sono 3, 5, 10, 30) e la scelta si salva.
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.DirectionUp) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_INTERVAL_TAG).assertTextEquals("Ogni 5 s")
        assertEquals(5, saved)

        // Con l'orologio fermo la presentazione non avanza da sola.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Enter) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag(ARCHIVE_VIEWER_POSITION_TAG).assertTextEquals("1/3")
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test
    fun `Indietro torna all'elenco con l'indice della foto vista`() {
        var backIndex: Int? = null
        rule.setContent {
            FvpTheme {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = 0,
                    credentials = ArchiveCredentials("demo", "demo-password"),
                    loader = loader(),
                    slideshowSeconds = 5,
                    scale = scale,
                    onBack = { index -> backIndex = index },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Back) }
        rule.waitForIdle()

        assertEquals(1, backIndex)
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            bitmap.recycle()
            output.toByteArray()
        }
    }
}
