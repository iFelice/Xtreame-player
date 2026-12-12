package it.felixvision.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
class PlayerSpeedPanelTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var panel by mutableStateOf<SpeedPanel?>(SpeedPanel.PRESETS)
    private val previews = mutableListOf<Int>()
    private val confirmed = mutableListOf<Int>()

    private fun show() {
        rule.setContent {
            FvpTheme {
                panel?.let {
                    PlayerSpeedPanel(
                        panel = it,
                        current = PlaybackSpeed.NORMAL,
                        scale = UiScale(0.9f),
                        onCustomize = { panel = SpeedPanel.CUSTOM },
                        onPreview = { value -> previews.add(value) },
                        onConfirm = { value ->
                            confirmed += value
                            panel = null
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `il preset applica subito e chiude`() {
        show()
        PlaybackSpeed.presets.forEach { rule.onNodeWithTag("player_speed_$it").assertExists() }
        rule.onNodeWithTag("player_speed_10").assertIsFocused()
        rule.onNodeWithTag("player_speed_5").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("player_speed_panel").assertDoesNotExist()
        assertEquals(listOf(5), confirmed)
        assertTrue(previews.isEmpty())
    }

    @Test
    fun `Personalizza attende dopo l ultima variazione e OK conferma anche prima del ritardo`() {
        show()
        rule.onNodeWithTag("player_speed_custom").performSemanticsAction(SemanticsActions.OnClick)
        val stepper = rule.onNodeWithTag("player_speed_stepper")
        stepper.assertIsFocused()
        rule.onNodeWithTag("player_speed_value").assertTextEquals("1×")
        rule.mainClock.autoAdvance = false
        stepper.performKeyInput { pressKey(Key.DirectionRight) }
        rule.mainClock.advanceTimeBy(400L)
        stepper.performKeyInput { pressKey(Key.DirectionRight) }
        rule.mainClock.advanceTimeBy(500L)
        stepper.performKeyInput { pressKey(Key.DirectionRight) }
        rule.mainClock.advanceTimeBy(1_400L)
        rule.onNodeWithTag("player_speed_value").assertTextEquals("1,3×")
        assertTrue(previews.isEmpty())
        rule.mainClock.advanceTimeBy(200L)
        assertEquals(listOf(13), previews)
        assertTrue(confirmed.isEmpty())
        stepper.performKeyInput { pressKey(Key.DirectionLeft) }
        rule.mainClock.advanceTimeBy(100L)
        stepper.performKeyInput { pressKey(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(2_000L)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("player_speed_panel").assertDoesNotExist()
        assertEquals(listOf(13), previews)
        assertEquals(listOf(12), confirmed)
    }
}
