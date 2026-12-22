package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ChapterLedgerOps
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.HandoffOrigin
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.SyncMark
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
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * 真作品页上的章纲目录管理（第 7 步之四从规划树、旧“整理”搬过来的）：长按章——撤回这一章的收尾（账本倒回、状态改回修订）、
 * 删除时问这一章记进账本的条目、移到别卷（松手有撤销）、看改交接卡。文字自造、人名虚构。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingOutlineWorkUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private val text = "渡口起了雾。\n杜娘把茶碗推给林月，说老周昨夜里走了。\n顾长风在门外喊她“月丫头”。\n林月这才知道沈默是朝廷的卧底。"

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
            val w = store.create("渡灯")
            store.renameChapter(w.id, w.chapters[0].id, "第十二章 渡口")
            store.saveText(w.id, w.chapters[0].id, text, count = false)
            workId = w.id
            chapterId = w.chapters[0].id
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui = ComposeUi(compose)

    private fun chapterRowMatcher(title: String = "第十二章 渡口") = hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)

    /** 滚到章纲上那一行（作品页的“继续写”卡片上也有章名）。 */
    private fun seeChapterRow(title: String = "第十二章 渡口"): Boolean {
        val row = chapterRowMatcher(title)
        runCatching { compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(row) }
        ShadowLooper.idleMainLooper()
        return compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openWork(): WorkStore {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        // 应用一启动就读过作品列表：测试里直接往盘上加的卷、章要重读一次才看得见。
        compose.runOnUiThread { vm.writing.reload(); vm.open(Screen.Work(workId)) }
        val disk = WorkStore(writingDir).get(workId)!!
        ui.waitFor(what = "重读出盘上的卷和章") { vm.writing.work(workId)?.let { w -> w.volumes.size == disk.volumes.size && w.chapters.size == disk.chapters.size } == true }
        ui.waitFor(what = "章纲上有这一章") { seeChapterRow() }
        return WorkStore(writingDir)
    }

    private fun longPress(title: String = "第十二章 渡口") {
        ui.waitFor(what = "章纲上有《$title》") { seeChapterRow(title) }
        compose.onNode(chapterRowMatcher(title)).performTouchInput { longClick() }
    }

    @Test
    fun theChapterMenuRevertsItsWrapAndDeletingAsksAboutItsLedgerEntries() {
        val store = WorkStore(writingDir)
        store.addChapter(workId, store.get(workId)!!.volumes[0].id, "第十三章 茶馆")
        // 收过尾：账本里记了一条，章已收尾。
        val event = LedgerEntry(kind = LedgerKind.EVENT, text = "老周昨夜死了", from = 12, quote = "说老周昨夜里走了", chapterId = chapterId, origin = LedgerOrigin.SYNC)
        store.applyLedgerByChapter(workId, listOf(ChapterLedgerOps(chapterId, 12, "收尾第 12 章", listOf(LedgerOp.Add(event)))), "收尾第 12 章")
        store.updateAssist(workId) { it.copy(synced = it.synced + (chapterId to SyncMark(ChapterSyncs.hash(text), 1L))) }
        store.setStatus(workId, chapterId, ChapterStatus.FINAL)
        openWork()
        ui.waitForDescription("第1章「第十二章 渡口」，已收尾", substring = true)
        longPress()
        ui.click("撤回这一章的收尾")
        ui.inDialog { waitForText("倒回收尾前的样子") }
        ui.inDialog { click("撤回") }
        ui.waitFor(what = "账本倒回、状态改回修订") { store.ledger(workId).isEmpty() && store.get(workId)!!.chapter(chapterId)!!.status == ChapterStatus.REVISION }
        ui.waitForText("已撤回“第十二章 渡口”的收尾")
        assertTrue(chapterId !in store.assist(workId).synced)

        // 删章：这一章记进账本的有 1 条，问一起撤掉还是留着标待复核。
        store.applyLedger(workId, listOf(LedgerOp.Add(event)), "手动")
        ui.letMessageGo("已撤回")
        longPress()
        ui.click("删除")
        ui.inDialog { waitForText("这一章记进故事账本的 1 条：") }
        ui.inDialog { click("留着标待复核") }
        ui.inDialog { click("删除") }
        ui.waitFor(what = "这一章删掉") { store.get(workId)!!.chapter(chapterId) == null }
        assertTrue(store.ledger(workId).single().recheck)
    }

    @Test
    fun aChapterMovesToAnotherVolumeAndTheMoveCanBeUndone() {
        val store = WorkStore(writingDir)
        val second = store.addVolume(workId, "第二卷 夜航")!!.volumes.last().id
        store.addChapter(workId, second, "第十三章 茶馆")
        openWork()
        longPress()
        ui.click("移到别卷")
        ui.inDialog { click("第二卷 夜航") }
        ui.waitFor(what = "移到第二卷末尾") { store.get(workId)!!.volumeOf(chapterId)?.id == second }
        assertEquals(listOf("第十三章 茶馆", "第十二章 渡口"), store.get(workId)!!.volumes.last().chapters.map { it.title })
        ui.click("撤销")
        ui.waitFor(what = "撤销移动") { store.get(workId)!!.volumeOf(chapterId)?.id == store.get(workId)!!.volumes.first().id }
        ui.waitForText("已撤销移动")
    }

    @Test
    fun theHandoffCardOpensFromTheMenuAndIsSavedAsTheAuthors() {
        val store = openWork()
        longPress()
        ui.click("交接卡")
        // 还没存过：先是本机从结尾抽的那份，改了存下就是作者的。
        ui.inDialog { waitForText("还没存过") }
        ui.inDialog { waitForText("交接卡 · 第十二章 渡口") }
        val hook = compose.onNode(hasSetTextAction() and hasText("章末钩子"))
        hook.performTextReplacement("门外有人喊“月丫头”")
        ui.inDialog { click("存下") }
        ui.waitFor(what = "交接卡存成作者改过的") { store.handoff(workId, chapterId)?.origin == HandoffOrigin.AUTHOR }
        assertEquals("门外有人喊“月丫头”", store.handoff(workId, chapterId)!!.hook)
        ui.waitForText("交接卡存好了")
        // 再打开：是存下的那份，能换回自动抽的。
        longPress()
        ui.click("交接卡")
        ui.inDialog { waitForText("你改过的那份", substring = true) }
        ui.inDialog { click("换回自动抽的") }
        ui.waitFor(what = "交接卡删掉") { store.handoff(workId, chapterId) == null }
        ui.waitForText("交接卡换回自动抽的")
    }
}
