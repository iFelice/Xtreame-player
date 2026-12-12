@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package it.felixvision.tv.ui.player

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.AppContainer
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveError
import it.felixvision.tv.data.archive.ArchiveKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerArchiveRoutingTest {
    private val archive = Archive("arc", "NAS", "https://dav.esempio.test/video", "demo", "demo")
    private val videos = listOf("uno.mov", "due.mp4", "tre.avi", "quattro.mkv").map {
        ArchiveEntry(it, "${archive.url}/$it", ArchiveKind.VIDEO)
    }
    private val source = PlaybackSource.Archive(archive.id, archive.name, archive.url, videos, startIndex = 1)

    /**
     * Riprova entra nello stesso percorso di avvio senza leggere le preferenze.
     * La coroutine che apre il file viene annullata prima di eseguirla: nessuna
     * connessione o libreria nativa è necessaria per verificare la scelta del player.
     */
    private fun withPlayer(config: Archive?, check: (PlayerEngine) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val session = PlayerSession(1L, "", "", "", emptyList(), source, archive = config)
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val player = PlayerEngine(context, container, session) {}
            try {
                player.retry()
                check(player)
            } finally {
                container.applicationScope.cancel()
                player.releaseOnDispose()
                dispatcher.scheduler.runCurrent()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `tutta la coda usa LibVLC anche dopo stop e riapertura`() = withPlayer(archive) { engine ->
        assertEquals("due.mp4", engine.state.currentTitle)
        assertNotNull(engine.archivePlayer)
        assertNull(engine.exoPlayer)
        engine.previousArchive()
        for ((index, video) in videos.withIndex()) {
            if (index > 0) engine.nextArchive()
            assertEquals(video.name, engine.state.currentTitle)
            assertNotNull(engine.archivePlayer)
            assertNull(engine.exoPlayer)
        }
        val beforeStop = checkNotNull(engine.archivePlayer)
        assertTrue(beforeStop.playWhenReady)
        engine.togglePlayPause()
        engine.onHostStop()
        assertNull(engine.archivePlayer)
        engine.onHostStart()
        val resumed = checkNotNull(engine.archivePlayer)
        assertNotSame(beforeStop, resumed)
        assertFalse(resumed.playWhenReady)
        assertNull(engine.exoPlayer)
    }

    @Test
    fun `la velocita confermata segue la coda ma non una nuova sessione`() {
        withPlayer(archive) { engine ->
            assertFalse(engine.state.archiveIntroVisible) // il file sta caricando
            assertEquals(10, engine.state.speedTenths)
            engine.showControls()
            engine.openSpeedPanel()
            assertEquals(SpeedPanel.PRESETS, engine.state.speedPanel)
            assertTrue(engine.state.hasModalOverlay)
            engine.confirmSpeed(7)
            assertNull(engine.state.speedPanel)
            assertEquals(0.7f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)

            engine.openSpeedPanel()
            engine.customizeSpeed()
            engine.previewSpeed(16)
            assertEquals(1.6f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)
            assertEquals(7, engine.state.speedTenths)
            engine.backFromSpeedPanel()
            assertEquals(SpeedPanel.PRESETS, engine.state.speedPanel)
            assertEquals(0.7f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)
            engine.customizeSpeed()
            engine.confirmSpeed(13)
            assertFalse(engine.state.hasModalOverlay)
            assertTrue(engine.state.controlsVisible)
            engine.nextArchive()
            assertEquals(13, engine.state.speedTenths)
            assertEquals(1.3f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)
            assertFalse(engine.state.archiveIntroVisible)
            assertFalse(engine.state.controlsVisible)
        }
        withPlayer(archive) { engine ->
            assertEquals(1f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)
        }
    }

    @Test
    fun `l anteprima non confermata non si trasferisce a un nuovo player`() = withPlayer(archive) { engine ->
        engine.showControls()
        engine.openSpeedPanel()
        engine.customizeSpeed()
        engine.previewSpeed(21)
        engine.onHostStop()
        engine.onHostStart()
        assertNull(engine.state.speedPanel)
        assertEquals(10, engine.state.speedTenths)
        assertEquals(1f, checkNotNull(engine.archivePlayer).playbackSpeed, 0.001f)
    }

    @Test
    fun `primo Playing per file senza nuovi titoli su pausa o buffering`() {
        val history = ArchiveVideoHistory()
        assertFalse(history.onPlayback(videos[0], playing = false))
        assertNull(history.lastViewed)
        assertTrue(history.onPlayback(videos[0], playing = true))
        assertFalse(history.onPlayback(videos[0], playing = true))
        assertFalse(history.onPlayback(videos[0], playing = false))
        assertFalse(history.onPlayback(videos[0], playing = true))
        history.onFileChange()
        assertFalse(history.onPlayback(videos[1], playing = false))
        assertEquals(videos[0], history.lastViewed)
        assertTrue(history.onPlayback(videos[1], playing = true))
        assertEquals(videos[1], history.lastViewed)
        history.onFileChange()
        assertTrue(history.onPlayback(videos[0], playing = true))
        assertEquals(videos[0], history.lastViewed)
    }

    @Test
    fun `nessun ripiego su Media3 in assenza dell'archivio giusto`() {
        for (config in listOf(null, archive.copy(id = "altro"))) {
            withPlayer(config) { engine ->
                assertEquals(ArchiveError.NOT_ALLOWED.message, engine.state.errorMessage)
                assertNull(engine.archivePlayer)
                assertNull(engine.exoPlayer)
            }
        }
    }
}
