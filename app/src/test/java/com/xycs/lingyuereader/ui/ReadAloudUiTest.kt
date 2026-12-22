package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ReaderTheme
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.tts.ReadAloudEngine
import com.xycs.lingyuereader.tts.ReadAloudState
import com.xycs.lingyuereader.tts.SleepTimer
import com.xycs.lingyuereader.tts.VoiceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReadAloudUiTest {
    @get:Rule val compose = createComposeRule()

    private val palette = ReaderTheme.PAPER.palette()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun state() = ReadAloudState(
        bookId = "book",
        bookTitle = "测试书",
        chapterIndex = 0,
        chapterTitle = "第一章",
        current = null,
        playing = false,
        rate = 1f,
        timer = SleepTimer.Off,
        voices = listOf(VoiceOption("voice-a", "语音甲"), VoiceOption("voice-b", "语音乙")),
    )

    private fun minTouchHeightPx() = context.resources.displayMetrics.density * 48f - 1f

    /** 听书面板只留播放控制、语速、定时；选声音、换引擎去“听书声音”页，面板上只有一行跳过去。 */
    @Test
    fun timerChoicesAreReadableRadioTargetsAndVoicesLiveOnTheVoicePage() {
        val state = mutableStateOf(state())
        var openings = 0
        compose.setContent {
            LingYueTheme {
                ReadAloudSheet(
                    state = state.value,
                    palette = palette,
                    onRate = {},
                    onTimer = { minutes ->
                        state.value = state.value.copy(timer = if (minutes == null) SleepTimer.Off else SleepTimer.At(Long.MAX_VALUE, minutes))
                    },
                    onVoiceSettings = { openings++ },
                )
            }
        }

        for (label in listOf("不定时", "15 分钟", "30 分钟", "60 分钟", "本章结束")) {
            val node = compose.onNodeWithText(label).fetchSemanticsNode()
            assertTrue("$label 触控区至少 48 dp", node.boundsInRoot.height >= minTouchHeightPx())
            assertEquals(Role.RadioButton, node.config[SemanticsProperties.Role])
        }
        assertTrue(compose.onNodeWithText("不定时").fetchSemanticsNode().config[SemanticsProperties.Selected])
        // 声音、引擎不在面板上重复。
        for (gone in listOf("默认", "语音甲", "语音乙", "朗读引擎")) {
            assertTrue("$gone 不该在听书面板上", compose.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        }

        compose.onNodeWithText("15 分钟").performClick()
        assertEquals(15, (state.value.timer as SleepTimer.At).minutes)
        assertTrue(compose.onNodeWithText("15 分钟").fetchSemanticsNode().config[SemanticsProperties.Selected])
        compose.onNodeWithText("系统语音").assertExists()
        ComposeUi(compose).click("听书声音", scroll = true)
        assertEquals(1, openings)
    }

    @Test
    fun controlBarDetailsOpenSettingsFromFullHeightTarget() {
        var openings = 0
        compose.setContent { LingYueTheme { ReadAloudBar(state(), palette) { openings++ } } }
        val details = compose.onNodeWithContentDescription("打开听书设置").fetchSemanticsNode()
        assertTrue(details.boundsInRoot.height >= minTouchHeightPx())
        assertEquals(Role.Button, details.config[SemanticsProperties.Role])
        compose.onNodeWithContentDescription("打开听书设置").performClick()
        assertEquals(1, openings)
    }

    @Test
    fun pausedJumpOffersReturnInTimerSlotAndKeepsSettingsAvailable() {
        val barState = mutableStateOf(state())
        val returnChapter = mutableStateOf<String?>(null)
        var returns = 0
        var openings = 0
        compose.setContent {
            LingYueTheme {
                ReadAloudBar(
                    barState.value,
                    palette,
                    returnChapter = returnChapter.value,
                    onReturn = { returns++ },
                    onSettings = { openings++ },
                )
            }
        }
        compose.onNodeWithContentDescription("语速与定时").fetchSemanticsNode()

        compose.runOnUiThread { returnChapter.value = "第一章" }
        compose.waitForIdle()
        val returnLabel = "回到刚才 · 第一章"
        val target = compose.onNodeWithContentDescription(returnLabel).fetchSemanticsNode()
        assertTrue(target.boundsInRoot.height >= minTouchHeightPx())
        assertTrue(compose.onAllNodesWithContentDescription("语速与定时").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithContentDescription("打开听书设置").performClick()
        compose.onNodeWithContentDescription(returnLabel).performClick()
        assertEquals(1, openings)
        assertEquals(1, returns)

        compose.runOnUiThread { barState.value = barState.value.copy(playing = true) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithContentDescription(returnLabel).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithContentDescription("语速与定时").fetchSemanticsNode()
    }

    /** 听书声音页最上面一组：能用的引擎单选，组下面写选中的那种怎么样。 */
    @Test
    fun voicePageEngineChoicesSwitch() {
        val picked = mutableListOf<ReadAloudEngine>()
        val engine = mutableStateOf(ReadAloudEngine.SYSTEM)
        val choices = listOf(ReadAloudEngine.SYSTEM to "系统语音", ReadAloudEngine.OFFLINE to "离线语音 · Kokoro 中英")
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    VoiceEngineSection(choices, engine.value, aiLabel = "硅基流动 CosyVoice", hint = null, onPick = { picked += it; engine.value = it })
                }
            }
        }
        val ui = ComposeUi(compose)
        assertTrue(compose.onNodeWithText("系统语音").fetchSemanticsNode().config[SemanticsProperties.Selected])
        // 点已经选着的不算换。
        ui.click("系统语音")
        ui.click("离线语音 · Kokoro 中英")
        assertEquals(listOf(ReadAloudEngine.OFFLINE), picked)
        compose.waitForIdle()
        assertTrue(compose.onNodeWithText("离线语音 · Kokoro 中英").fetchSemanticsNode().config[SemanticsProperties.Selected])
        compose.onNodeWithText("不联网", substring = true).assertExists()
    }
}
