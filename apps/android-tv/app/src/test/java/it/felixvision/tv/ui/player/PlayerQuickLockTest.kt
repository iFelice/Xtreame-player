@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package it.felixvision.tv.ui.player

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.AppContainer
import it.felixvision.tv.data.catalog.LiveStream
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.playback.SeriesPlayback
import it.felixvision.tv.data.protection.HiddenCategory
import it.felixvision.tv.data.protection.HiddenItem
import it.felixvision.tv.data.protection.ProtectedContentData
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PlayerQuickLockTest {
    private val data = ProtectedContentData(
        hiddenItems = listOf(HiddenItem("vod", "x", null, "X")),
        hiddenCategories = listOf(HiddenCategory("live", "p", "P"), HiddenCategory("series", "p", "P")),
    )

    // La sessione viene controllata prima di aprire Media3: nessuna richiesta di rete.
    private fun withPlayer(source: PlaybackSource, test: (PlayerEngine) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val player = PlayerEngine(context, container, PlayerSession(1L, "", "", "", emptyList(), source)) {}
        try {
            test(player)
        } finally {
            container.applicationScope.cancel()
            player.releaseOnDispose()
        }
    }

    @Test
    fun `il film consentito continua senza i vicini protetti nella coda`() {
        val queue = listOf("x", "y", "z").map { VodStream(streamId = it, name = it) }
        val source = PlaybackSource.Movie(queue[1], null, "y", queue = queue, startIndex = 1)
        withPlayer(source) {
            assertTrue(it.restrictPlayback(data, null))
            assertEquals(2, it.movieQueueSize)
            assertEquals(0, it.movieQueueIndex)
            assertEquals("y", it.state.currentTitle)
        }
        withPlayer(source.copy(startIndex = 0)) { assertFalse(it.restrictPlayback(data, null)) }
    }

    @Test
    fun `controllo della categoria secondaria live e della serie`() {
        val hidden = LiveStream(streamId = "1", name = "X", categoryIds = listOf("p"))
        val visible = LiveStream(streamId = "2", name = "Y")
        val live = PlaybackSource.Live(listOf(hidden, visible), 1, null, null)
        withPlayer(live) {
            assertTrue(it.restrictPlayback(data, null))
            assertEquals(listOf(visible), it.state.liveChannels)
            assertEquals(visible, it.onAirChannel)
        }
        withPlayer(live.copy(startIndex = 0)) { assertFalse(it.restrictPlayback(data, null)) }
        withPlayer(PlaybackSource.Series(SeriesPlayback("s", "S", "p", emptyList(), 0))) {
            assertFalse(it.restrictPlayback(data, null))
        }
    }
}
