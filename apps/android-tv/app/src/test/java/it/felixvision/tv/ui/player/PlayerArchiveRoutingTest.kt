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
