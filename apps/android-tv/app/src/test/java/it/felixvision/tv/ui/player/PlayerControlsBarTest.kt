package it.felixvision.tv.ui.player

import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.ui.archive.ARCHIVE_LEGEND_TAG
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class PlayerControlsBarTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun `fullscreen Media3 usa la SurfaceView predefinita senza controller`() {
        rule.runOnUiThread {
            val view = media3PlayerView(rule.activity)
            assertTrue(view.videoSurfaceView is SurfaceView)
            assertTrue(!view.useController)
        }
    }

    @Test
    fun `progress toggles seeks and navigates to audio and play state`() {
        var toggleCalls = 0
        var speedCalls = 0
        var resetCalls = 0
        val seekCalls = mutableListOf<Int>()
        var positionMillis by mutableStateOf(0L)
        var isReplay by mutableStateOf(false)
        var archive by mutableStateOf(false)
        var width by mutableStateOf(960)
        var scale by mutableStateOf(UiScale(1f))

        rule.setContent {
            val progressFocus = remember { FocusRequester() }
            val audioFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                progressFocus.requestFocus()
            }
            FvpTheme {
                PlayerControlsBar(
                    state = PlayerUiState(
                        currentTitle = "clip.mp4",
                        speedTenths = 29,
                        volumeLevel = 15,
                        isPlaying = true,
                        isReplay = isReplay,
                        positionMillis = positionMillis,
                        durationMillis = 120_000L,
                    ),
                    scale = scale,
                    audioFocusRequester = audioFocus,
                    progressFocusRequester = progressFocus,
                    onTogglePlay = { toggleCalls++ },
                    onSeek = { seekCalls += it },
                    onAudio = {},
                    onSubtitles = {},
                    onVolume = {},
                    onFormat = {},
                    modifier = Modifier.width(width.dp),
                    videoTransform = if (archive) PlayerVideoTransform(zoom = 1.25f) else null,
                    onPlaybackSpeed = { speedCalls++ },
                    onResetVideoTransform = { resetCalls++ },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("player_command_guide").assertDoesNotExist()
        rule.onNodeWithText("Rosso/verde", substring = true).assertDoesNotExist()
        rule.onNodeWithText("clip.mp4").assertExists()
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertDoesNotExist()
        rule.onNodeWithTag("player_format_button").assertExists()
        rule.onNodeWithTag("player_speed_button").assertDoesNotExist()
        rule.onNodeWithTag("player_video_transform_reset").assertDoesNotExist()

        // L'ora sta in basso a destra, non accanto al titolo: così non si
        // confonde con il minutaggio della riproduzione.
        val bar = rule.onNodeWithTag("player_controls_bar").fetchSemanticsNode().boundsInRoot
        val clock = rule.onNodeWithTag("player_controls_clock").fetchSemanticsNode().boundsInRoot
        assertTrue("l'ora deve stare a destra", clock.left > bar.left + bar.width / 2f)
        assertTrue("l'ora deve stare in basso", clock.top > bar.top + bar.height / 2f)

        val progress = rule.onNodeWithTag("player_progress")
        progress.assertIsFocused()
        rule.onNodeWithTag("player_progress_knob").assertExists()
        rule.onNodeWithTag("player_play_state").assertTextEquals("▶")

        // Qualifier mdpi: 1 px = 1 dp. Il pallino resta centrato in altezza e
        // non esce dalla barra all'inizio, a metà e alla fine della riproduzione.
        fun trackBounds() = rule.onNodeWithTag("player_progress_track").fetchSemanticsNode().boundsInRoot
        fun knobBounds() = rule.onNodeWithTag("player_progress_knob").fetchSemanticsNode().boundsInRoot
        var track = trackBounds()
        var knob = knobBounds()
        assertEquals(8f, track.height, 0.5f)
        assertEquals(14f, knob.width, 0.5f)
        assertEquals(14f, knob.height, 0.5f)
        assertEquals(track.center.y, knob.center.y, 0.5f)
        assertEquals(track.left, knob.left, 0.5f)

        rule.runOnIdle { positionMillis = 60_000L }
        track = trackBounds()
        knob = knobBounds()
        assertEquals(track.center.x, knob.center.x, 1f)
        rule.runOnIdle { positionMillis = 120_000L }
        track = trackBounds()
        knob = knobBounds()
        assertEquals(track.right, knob.right, 0.5f)

        progress.performKeyInput { pressKey(Key.DirectionCenter) }
        progress.performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals(1, toggleCalls)
        assertEquals(listOf(1), seekCalls)

        progress.performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        val audio = rule.onNodeWithTag("player_audio_button")
        audio.assertIsFocused()
        rule.onNodeWithTag("player_progress_knob").assertDoesNotExist()
        assertEquals(4f, trackBounds().height, 0.5f)
        audio.performKeyInput { pressKey(Key.DirectionUp) }
        rule.waitForIdle()
        progress.assertIsFocused()
        rule.onNodeWithTag("player_progress_knob").assertExists()

        rule.runOnIdle { archive = true }
        rule.onNodeWithText("clip.mp4").assertDoesNotExist()
        rule.onNodeWithTag("player_speed_button").assertTextEquals("Velocità 2,9×")
        rule.onNodeWithTag("player_video_transform_reset").assertExists()
        // Verifica la riga più affollata (percentuali e soglia testi reali),
        // non solo lo spazio extra disponibile sull'emulatore da 1920 dp.
        for ((screenWidth, design) in listOf(960 to 1f, 960 to 0.9f, 800 to 0.8f)) {
            for (factor in listOf(1f, 0.85f, 0.7f)) {
                rule.runOnIdle {
                    width = screenWidth
                    scale = UiScale(design * factor, design)
                }
                fun bounds(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                val speed = bounds("player_speed_button")
                val guide = bounds(ARCHIVE_LEGEND_TAG)
                val reset = bounds("player_video_transform_reset")
                assertTrue(guide.left >= speed.right && guide.right <= reset.left)
                assertTrue(reset.width > 50f && reset.right <= bounds("player_controls_bar").right)
                assertTrue(bounds("player_controls_clock").bottom <= speed.top)
            }
        }
        rule.onNodeWithTag("player_speed_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertEquals(1, speedCalls) }
        rule.onNodeWithTag("player_video_transform_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertEquals(1, resetCalls) }

        rule.runOnIdle {
            archive = false
            isReplay = true
        }
        rule.onNodeWithTag("player_format_button").assertExists()
        rule.onNodeWithTag("player_command_guide").assertDoesNotExist()
        rule.onNodeWithTag(ARCHIVE_LEGEND_TAG).assertDoesNotExist()
        rule.onNodeWithTag("player_speed_button").assertDoesNotExist()
        rule.onNodeWithTag("player_video_transform_reset").assertDoesNotExist()
    }
}
