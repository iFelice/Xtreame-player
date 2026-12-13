package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.archive.Archive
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Archivio nella schermata principale: elenco della radice, apertura di una
 * cartella, Indietro che risale e poi esce, pulsante "Cambia archivio" solo con
 * più archivi, video che chiama il player con la coda della cartella.
 *
 * La rete è finta ([FakeDav]): risposte già pronte, nessun server vero. I nomi
 * sono dimostrativi (`https://dav.esempio.test`).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class ArchiveBrowserTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scale = UiScale(1f)

    private val root = "https://dav.esempio.test/dav"

    private val credentials = ArchiveCredentials(username = "demo", password = "demo-password")

    private fun archive(id: String = "arc1", name: String = "NAS di casa") = Archive(
        id = id,
        name = name,
        url = root,
        username = "demo",
        password = "demo-password",
    )

    private fun folder(url: String, name: String) =
        ArchiveEntry(name = name, url = url, kind = ArchiveKind.FOLDER)

    private fun video(url: String, name: String) =
        ArchiveEntry(name = name, url = url, kind = ArchiveKind.VIDEO)

    /** Archivio finto: risposte pronte per cartella, nessuna rete. */
    private class FakeDav(
        private val folders: Map<String, List<ArchiveEntry>>,
        private val photoResult: ArchiveFileResult = ArchiveFileResult.Failure(ArchiveError.NOT_FOUND),
    ) : DavReader {
        val listings = mutableListOf<String>()

        override suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult {
            listings += folderUrl
            val entries = folders[folderUrl]
                ?: return DavResult.Failure(ArchiveError.NOT_FOUND)
            return DavResult.Success(entries)
        }

        override suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult =
            DavProbeResult.Ok

        override suspend fun download(
            url: String,
            credentials: ArchiveCredentials,
            rangeStart: Long?,
        ): ArchiveFileResult = photoResult
    }

    private fun rootFolders() = mapOf(
        root to listOf(
            folder("$root/Film/", "Film"),
            video("$root/clip 1.mp4", "clip 1.mp4"),
        ),
        "$root/Film/" to listOf(
            video("$root/Film/mare.mp4", "mare.mp4"),
            video("$root/Film/monti.mkv", "monti.mkv"),
        ),
    )

    @Test
    fun `la radice mostra cartelle e video e il conteggio`() {
        val dav = FakeDav(rootFolders())
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = dav,
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_BREADCRUMB_TAG).assertTextEquals("NAS di casa")
        rule.onNodeWithTag(ARCHIVE_COUNT_TAG).assertTextEquals("2 elementi")
        rule.onNodeWithTag(archiveRowTag("Film")).assertIsDisplayed()
        rule.onNodeWithTag(archiveRowTag("clip 1.mp4")).assertIsDisplayed()
        assertEquals(listOf(root), dav.listings)
    }

    @Test
    fun `entrando nel visualizzatore il focus entra e torna alla foto aperta`() {
        val photo = ArchiveEntry(
            name = "paesaggio.jpg",
            url = "$root/paesaggio.jpg",
            kind = ArchiveKind.PHOTO,
        )
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = FakeDav(mapOf(root to listOf(photo))),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        val photoRow = rule.onNodeWithTag(archiveRowTag(photo.name))
        photoRow.requestFocus()
        photoRow.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG)
            .assert(hasAnyAncestor(isDialog()))
            .assertIsFocused()

        rule.onNodeWithTag(ARCHIVE_VIEWER_TAG).performKeyInput { pressKey(Key.Back) }
        rule.waitForIdle()
        photoRow.assertIsFocused()
    }

    @Test
    fun `OK apre la cartella e Indietro risale`() {
        val dav = FakeDav(rootFolders())
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = dav,
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(archiveRowTag("Film")).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_BREADCRUMB_TAG).assertTextEquals("NAS di casa › Film")
        rule.onNodeWithTag(archiveRowTag("mare.mp4")).assertIsDisplayed()
        assertEquals(listOf(root, "$root/Film/"), dav.listings)

        // Indietro risale alla radice (l'azione scatta al rilascio del tasto).
        pressBackOnRow("mare.mp4")
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_BREADCRUMB_TAG).assertTextEquals("NAS di casa")
        rule.onNodeWithTag(archiveRowTag("Film")).assertIsDisplayed()
        assertEquals(listOf(root, "$root/Film/", root), dav.listings)
    }

    /**
     * Indietro come dal telecomando: con il focus su una riga dell'elenco. Il
     * gestore sta sulla radice della sezione, ma in Compose il tasto parte dal
     * nodo focalizzato e risale ai suoi antenati.
     */
    private fun pressBackOnRow(rowName: String) {
        rule.onNodeWithTag(archiveRowTag(rowName)).requestFocus()
        rule.waitForIdle()
        rule.onNodeWithTag(archiveRowTag(rowName)).performKeyInput { pressKey(Key.Back) }
    }

    @Test
    fun `dalla radice Indietro esce dalla sezione`() {
        var exited = 0
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = FakeDav(rootFolders()),
                    slideshowSeconds = 5,
                    scale = scale,
                    onExit = { exited += 1 },
                )
            }
        }
        rule.waitForIdle()

        pressBackOnRow("Film")
        rule.waitForIdle()

        assertEquals(1, exited)
    }

    @Test
    fun `il pulsante Cambia archivio c'è solo con più archivi`() {
        // Due archivi abilitati: il pulsante c'è e apre la scelta.
        val two = listOf(archive("arc1", "Casa"), archive("arc2", "Ufficio"))
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = two.first(),
                    credentials = credentials,
                    archives = two,
                    dav = FakeDav(rootFolders()),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_SWITCH_BUTTON_TAG).assertIsDisplayed()
        rule.onNodeWithTag(ARCHIVE_SWITCH_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_SWITCH_DIALOG_TAG).assertIsDisplayed()
        rule.onNodeWithTag(archiveChoiceTag("arc1")).assertIsDisplayed()
        rule.onNodeWithTag(archiveChoiceTag("arc2")).assertIsDisplayed()
    }

    @Test
    fun `con un solo archivio il pulsante non esiste`() {
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = FakeDav(rootFolders()),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(ARCHIVE_SWITCH_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    fun `OK su un video apre il player con la coda della cartella`() {
        var playedFolder: String? = null
        var playedNames: List<String> = emptyList()
        var playedIndex = -1
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = FakeDav(rootFolders()),
                    slideshowSeconds = 5,
                    scale = scale,
                    onPlayVideo = { folderUrl, videos, index ->
                        playedFolder = folderUrl
                        playedNames = videos.map { it.name }
                        playedIndex = index
                    },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(archiveRowTag("clip 1.mp4")).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertEquals(root, playedFolder)
        assertEquals(listOf("clip 1.mp4"), playedNames)
        assertEquals(0, playedIndex)
    }

    @Test
    fun `la lista non scarica anteprime e la griglia ne mostra cinque per riga senza perdere la selezione`() {
        val entries = listOf(folder("$root/Foto/", "Foto")) + (1..80).map {
            video("$root/$it.mp4", "$it.mp4")
        }
        val dav = FakeDav(mapOf(root to entries))
        val requested = mutableListOf<ArchiveEntry>()
        val views = mutableListOf<Boolean>()
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = dav,
                    slideshowSeconds = 5,
                    scale = scale,
                    onGridViewChange = { views.add(it) },
                    loadThumbnail = { requested.add(it); bitmap },
                )
            }
        }
        rule.onNodeWithTag(ARCHIVE_LIST_BUTTON_TAG).assertIsSelected()
        rule.mainClock.advanceTimeBy(200L)
        assertTrue(requested.isEmpty())
        val selected = rule.onNodeWithTag(archiveRowTag("2.mp4"))
        selected.requestFocus()
        selected.performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag(ARCHIVE_LIST_BUTTON_TAG).assertIsFocused()
        rule.onNodeWithTag(ARCHIVE_GRID_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag(ARCHIVE_GRID_BUTTON_TAG).assertIsSelected()
        selected.assertIsFocused()
        rule.mainClock.advanceTimeBy(200L)
        rule.waitForIdle()
        assertTrue(requested.isNotEmpty() && requested.size < entries.size - 1)
        assertTrue(requested.none { it.isFolder })
        fun top(index: Int) = rule.onNodeWithTag(archiveRowTag(entries[index].name))
            .fetchSemanticsNode().boundsInRoot.top
        assertEquals(top(0), top(4), 1f)
        assertTrue(top(5) > top(4))
        rule.onNodeWithTag(ARCHIVE_LIST_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        selected.assertIsFocused()
        assertEquals(listOf(true, false), views)
        assertEquals(listOf(root), dav.listings)
    }

    @Test
    fun `sfogliando le foto il focus in griglia salta i video intermedi e scorre fino all ultima foto vista`() {
        val first = ArchiveEntry("a.png", "$root/a.png", ArchiveKind.PHOTO)
        val last = ArchiveEntry("z.png", "$root/z.png", ArchiveKind.PHOTO)
        val entries = listOf(first) + (1..60).map { video("$root/$it.mov", "$it.mov") } + last
        val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { output ->
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        }
        val dav = FakeDav(mapOf(root to entries), ArchiveFileResult.Success(bytes))
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = dav,
                    slideshowSeconds = 5,
                    scale = scale,
                    initialGridView = true,
                )
            }
        }
        rule.onNodeWithTag(archiveRowTag(first.name)).performSemanticsAction(SemanticsActions.OnClick)
        val viewer = rule.onNodeWithTag(ARCHIVE_VIEWER_TAG)
        viewer.assertIsFocused()
        viewer.performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitUntil(timeoutMillis = 5_000L) {
            rule.onAllNodesWithContentDescription(last.name).fetchSemanticsNodes().isNotEmpty()
        }
        viewer.performKeyInput { pressKey(Key.Back) }
        rule.onNodeWithTag(archiveRowTag(last.name)).assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun `il ritorno del video cerca per URL anche fuori vista nella cartella mista in entrambe le viste`() {
        val entries = listOf(folder("$root/Foto/", "Foto")) + (1..100).map { index ->
            if (index % 2 == 0) video("$root/$index.mp4", "$index.mp4")
            else ArchiveEntry("$index.jpg", "$root/$index.jpg", ArchiveKind.PHOTO)
        }
        val dav = FakeDav(mapOf(root to entries))
        var tick by mutableIntStateOf(0)
        var returned by mutableStateOf<ArchiveEntry?>(null)
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = dav,
                    slideshowSeconds = 5,
                    scale = scale,
                    initialGridView = true,
                    refocusTick = tick,
                    returnedVideo = returned,
                )
            }
        }
        rule.onNodeWithTag(ARCHIVE_GRID_TAG).assertIsDisplayed()
        rule.runOnIdle {
            returned = ArchiveListing.videos(entries).last()
            tick++
        }
        val last = rule.onNodeWithTag(archiveRowTag("100.mp4"))
        last.assertIsDisplayed().assertIsFocused()
        rule.onNodeWithTag(ARCHIVE_LIST_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        last.assertIsDisplayed().assertIsFocused()
        rule.runOnIdle {
            returned = ArchiveListing.videos(entries).first()
            tick++
        }
        rule.onNodeWithTag(archiveRowTag("2.mp4")).assertIsDisplayed().assertIsFocused()
        assertEquals(listOf(root), dav.listings)
    }

    @Test
    fun `un errore del server mostra il messaggio con Riprova`() {
        rule.setContent {
            FvpTheme {
                ArchiveBrowser(
                    archive = archive(),
                    credentials = credentials,
                    archives = listOf(archive()),
                    dav = FakeDav(emptyMap()),
                    slideshowSeconds = 5,
                    scale = scale,
                )
            }
        }
        rule.waitForIdle()

        // Nessun indirizzo nel messaggio: solo la frase per lo schermo.
        rule.onNodeWithTag(ARCHIVE_BROWSER_TAG).assertIsDisplayed()
        rule.onNodeWithTag(ARCHIVE_LIST_TAG).assertDoesNotExist()
    }
}
