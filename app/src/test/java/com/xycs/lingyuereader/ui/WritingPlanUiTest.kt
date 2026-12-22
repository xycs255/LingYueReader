package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ChangeKind
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.ComposeUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingPlanUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""

    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear().commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            store.saveText(w.id, w.chapters[0].id, "他推开门。")
            workId = w.id
            chapterId = w.chapters[0].id
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui = ComposeUi(compose)

    /**
     * 定稿锁去掉了（第 7 步之四）：已收尾的章照样能打字、存盘；改回修订时写的原因、“涉及设定”照旧记进变更登记，
     * 待同步的那条能标为已同步。
     */
    @Test
    fun aWrappedChapterStaysEditableAndAReopeningWithAReasonCanBeMarkedSynced() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        store.setStatus(workId, chapterId, ChapterStatus.FINAL)
        // 应用一启动就读过作品列表：直接在盘上改的状态要重读一次才看得见。
        compose.runOnUiThread { vm.writing.reload() }
        ui.waitFor(what = "重读出已收尾") { vm.writing.work(workId)?.chapter(chapterId)?.status == ChapterStatus.FINAL }
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.waitForText("已收尾 · 5 字")
        assertTrue(compose.onAllNodesWithText("已锁定", substring = true).fetchSemanticsNodes().isEmpty())
        // 打字照样进得去、存得下。
        compose.onNodeWithContentDescription("正文").performTextInput("又加一句。")
        ui.pauseTyping()
        ui.waitFor(what = "已收尾的章存下新打的字") { "又加一句。" in store.text(workId, chapterId) }
        assertEquals(ChapterStatus.FINAL, store.get(workId)!!.chapter(chapterId)!!.status)

        // 改回修订、写了原因、涉及设定：变更登记里待同步，能标为已同步。
        store.setStatus(workId, chapterId, ChapterStatus.REVISION, "老周改为第九章战死", canon = true)
        val reopen = store.changes(workId).first()
        assertEquals(ChangeKind.UNLOCK to "老周改为第九章战死", reopen.kind to reopen.reason)
        assertTrue(reopen.pending)
        compose.runOnUiThread { vm.open(Screen.WorkChanges(workId)) }
        ui.waitForText("待同步设定")
        ui.click("改回修订 · 第1章", substring = true, index = 0)
        ui.waitForText("标为已同步")
        ui.click("标为已同步")
        ui.waitFor(what = "标为已同步") { !store.changes(workId).first().pending }
    }
}
