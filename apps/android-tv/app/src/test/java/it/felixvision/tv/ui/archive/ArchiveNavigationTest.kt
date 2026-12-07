package it.felixvision.tv.ui.archive

import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.ArchiveSlideshow
import it.felixvision.tv.data.archive.NaturalOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regole pure dell'archivio: percorso e breadcrumb, elenco per tipo, passi della
 * presentazione e posizione delle foto. Nessuna schermata composta: qui si prova
 * cosa risponde la navigazione, i composable hanno i loro test.
 */
class ArchiveNavigationTest {

    private val root = "https://dav.esempio.test/dav"

    private fun video(name: String) =
        ArchiveEntry(name = name, url = "$root/$name", kind = ArchiveKind.VIDEO)

    private fun photo(name: String) =
        ArchiveEntry(name = name, url = "$root/$name", kind = ArchiveKind.PHOTO)

    private fun folder(name: String) =
        ArchiveEntry(name = name, url = "$root/$name/", kind = ArchiveKind.FOLDER)

    @Test
    fun `la navigazione parte dalla radice e risale`() {
        val path = ArchivePath.root(root)

        assertTrue(path.atRoot)
        assertEquals(root, path.currentUrl)

        val opened = path.open("$root/Film/")
        assertFalse(opened.atRoot)
        assertEquals("$root/Film/", opened.currentUrl)

        val deeper = opened.open("$root/Film/2019/")
        assertEquals(listOf("$root/Film/", "$root/Film/2019/"), deeper.levels)

        assertEquals(opened, deeper.up())
        assertEquals(path, opened.up())
        // Sulla radice Indietro non fa nulla: esce la schermata.
        assertEquals(path, path.up())
    }

    @Test
    fun `il breadcrumb porta i nomi delle cartelle, mai l'indirizzo`() {
        val path = ArchivePath.root(root)
            .open("$root/Film/")
            .open("$root/Film/Vacanze%202026/")

        assertEquals("NAS di casa › Film › Vacanze 2026", path.breadcrumb("NAS di casa"))
        assertEquals(listOf("NAS di casa", "Film", "Vacanze 2026"), path.crumbs("NAS di casa"))
        assertFalse(path.breadcrumb("NAS di casa").contains("dav.esempio.test"))
    }

    @Test
    fun `la riga di conteggio è al singolare con un elemento`() {
        assertEquals("0 elementi", ArchivePath.countLabel(0))
        assertEquals("1 elemento", ArchivePath.countLabel(1))
        assertEquals("27 elementi", ArchivePath.countLabel(27))
    }

    @Test
    fun `la posizione della foto parte da uno`() {
        assertEquals("1/27", ArchivePath.positionLabel(0, 27))
        assertEquals("27/27", ArchivePath.positionLabel(26, 27))
        // Indici fuori scala restano dentro i bordi.
        assertEquals("1/3", ArchivePath.positionLabel(-4, 3))
        assertEquals("3/3", ArchivePath.positionLabel(99, 3))
        assertEquals("0/0", ArchivePath.positionLabel(0, 0))
    }

    @Test
    fun `video e foto si separano per la coda e per il visualizzatore`() {
        val entries = listOf(folder("Film"), video("a.mp4"), photo("b.jpg"), video("c.mkv"))

        assertEquals(listOf("a.mp4", "c.mkv"), ArchiveListing.videos(entries).map { it.name })
        assertEquals(listOf("b.jpg"), ArchiveListing.photos(entries).map { it.name })
        assertEquals("Cartella", ArchiveListing.kindLabel(ArchiveKind.FOLDER))
        assertEquals("Video", ArchiveListing.kindLabel(ArchiveKind.VIDEO))
        assertEquals("Foto", ArchiveListing.kindLabel(ArchiveKind.PHOTO))
    }

    @Test
    fun `la presentazione parte ferma e si ferma sull'ultima foto`() {
        val stopped = SlideshowState()

        assertFalse(stopped.running)
        assertEquals(5, stopped.intervalSeconds)

        val running = stopped.toggle()
        assertTrue(running.running)
        assertFalse(running.stopped().running)
        assertFalse(running.toggle().running)
    }

    @Test
    fun `l'intervallo accetta solo 3 5 10 30`() {
        val state = SlideshowState()

        assertEquals(10, state.withInterval(10).intervalSeconds)
        assertEquals(ArchiveSlideshow.DEFAULT_SECONDS, state.withInterval(7).intervalSeconds)
        assertEquals(listOf(3, 5, 10, 30), SlideshowState.CHOICES)
        assertEquals(10_000L, SlideshowState.intervalMillis(10))
    }

    @Test
    fun `il passo della presentazione si ferma a fine cartella`() {
        assertEquals(1, SlideshowStep.next(0, 3))
        assertEquals(2, SlideshowStep.next(1, 3))
        // Sull'ultima non si ricomincia da capo: null ferma la presentazione.
        assertNull(SlideshowStep.next(2, 3))
        assertNull(SlideshowStep.next(0, 0))
    }

    @Test
    fun `le frecce non girano in tondo`() {
        assertEquals(1, PhotoStep.next(0, 3))
        assertEquals(2, PhotoStep.next(2, 3))
        assertEquals(0, PhotoStep.previous(0, 3))
        assertEquals(1, PhotoStep.previous(2, 3))
        assertEquals(0, PhotoStep.next(0, 0))
    }

    @Test
    fun `l'ordine naturale mette 2 prima di 10 e ignora le maiuscole`() {
        assertTrue(NaturalOrder.compare("clip 2.mp4", "clip 10.mp4") < 0)
        // Maiuscole e minuscole non contano: "alfa" e "Alfa" sono pari merito.
        assertEquals(0, NaturalOrder.compare("alfa", "Alfa"))
        assertEquals(0, NaturalOrder.compare("VACANZE", "vacanze"))
        assertTrue(NaturalOrder.compare("Vacanze", "vacanze 2") < 0)
    }
}
