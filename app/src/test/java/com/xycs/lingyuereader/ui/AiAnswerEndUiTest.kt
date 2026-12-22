package com.xycs.lingyuereader.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiEnd
import com.xycs.lingyuereader.ai.AiSession
import com.xycs.lingyuereader.ai.AiTask
import com.xycs.lingyuereader.ai.AiTurn
import com.xycs.lingyuereader.data.ReaderTheme
import com.xycs.lingyuereader.testing.ComposeUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** AI 面板：没说完的回答在回答外面说一行；复制、存批注拿到的只有回答本身。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class AiAnswerEndUiTest {
    @get:Rule
    val rule = createComposeRule()
    private val ui get() = ComposeUi(rule)

    @Test
    fun theNoteIsShownOutsideTheAnswer() {
        val answer = "林月把灯挂上船头，"
        var saved = ""
        val palette = ReaderTheme.PAPER.palette()
        val session = AiSession(AiTask.Selection("灯", "船头挂着一盏灯。", "第一章 起"), listOf(AiTurn("谁挂的？", answer, loading = false, end = AiEnd.TRUNCATED)))
        rule.setContent {
            AiSheet(session, AiConfig(enabled = true), palette, palette.accent, AiActions(ask = {}, askKind = {}, retry = {}, regenerate = {}, jump = { _, _ -> }, saveNote = { saved = it }))
        }
        rule.onNodeWithText(answer).assertIsDisplayed()
        rule.onNodeWithText("回答太长，后面被截断了。").assertIsDisplayed()

        ui.click("复制")
        val clipboard = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)
        assertEquals(answer, clipboard.primaryClip!!.getItemAt(0).text.toString())
        ui.click("存为批注")
        assertEquals(answer, saved)
    }
}
