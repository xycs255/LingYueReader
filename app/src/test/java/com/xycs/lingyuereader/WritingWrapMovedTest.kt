package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiRequest
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LearnKind
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.Timeouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 第 7 步之四从旧“这章写完了”搬进写作台收尾的几样（不起界面，假的 AI 服务，文字自造、人名虚构）：
 * 新人物、新设定勾了的写进设定包；“学我的改法”开着才学、关着什么都不学；收好以后更新故事至今，卷写完了汇总卷摘要；
 * 导入的长书批量补摘要（跳过收过尾的章，能停、再点接着补）；学到的规则不进摘要。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class WritingWrapMovedTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val dir get() = File(app.filesDir, "writing")
    private lateinit var store: WorkStore
    private var workId = ""
    private val ids = mutableListOf<String>()

    private val texts = listOf(
        "林月在渡口茶馆擦桌子。\n沈默进门要了一壶茶。",
        "夜里下起了雨。\n老周把门闩插上。",
        "林月站在渡口。\n雨还没停。",
        "沈默把灯笼挂上船头。\n船没有来。",
        "林月数着铜钱。\n天快亮了。",
        "杜娘在染坊门口晾布，一匹一匹往竹竿上搭。\n林月隔着河喊她，她没听见。",
        "沈默把灯放在船头。\n天亮以前，船到了对岸。",
    )

    @Volatile private var wrapAnswer = ""
    @Volatile private var learnAnswer = """{"rules":[]}"""
    @Volatile private var digestAnswer = """{"story":["林月在渡口等船。","杜娘在对岸染坊晾布。"],"volume":"第一卷里林月在渡口等了七天船。"}"""
    /** 不为空时第 [holdAt] 次摘要请求先等着它（让批量补摘要停在半路）。 */
    @Volatile private var summaryGate: CountDownLatch? = null
    private val holdAt = 2
    private val summaryCount = AtomicInteger()

    private fun isLearn(r: AiRequest) = "请归纳作者反复的改法" in r.body
    private fun isDigest(r: AiRequest) = "整理前情" in r.body
    private fun isSummary(r: AiRequest) = "只输出摘要本身" in r.body

    private val fake = FakeAiTransport(answer = { r ->
        when {
            isSummary(r) -> {
                if (summaryCount.incrementAndGet() == holdAt) summaryGate?.await(Timeouts.UI, TimeUnit.MILLISECONDS)
                "这一章林月在渡口等船。"
            }
            r.feature == AiFeature.REVIEW -> "{}"
            isLearn(r) -> learnAnswer
            isDigest(r) -> digestAnswer
            "收尾提议" in r.body -> wrapAnswer
            else -> error("没给「${r.feature?.label}」准备回答")
        }
    })

    @Before
    fun setUp() {
        dir.deleteRecursively()
        app.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
            .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
            .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
        (app as LingYueApp).container = AppContainer(aiTransport = fake)
        // 《渡灯》一卷七章：前五章收过尾（有摘要、已收尾），第 6、7 章写好了还没收尾。人物档案里只有林月、沈默。
        store = WorkStore(dir)
        val w = store.create("渡灯")
        workId = w.id
        val v = w.volumes[0].id
        store.renameVolume(workId, v, "第一卷")
        ids.clear()
        ids += w.chapters[0].id
        repeat(6) { ids += store.addChapter(workId, v)!!.second.id }
        ids.forEachIndexed { i, id ->
            store.renameChapter(workId, id, "第${i + 1}章")
            store.saveText(workId, id, texts[i], count = false)
        }
        ids.take(5).forEachIndexed { i, id ->
            store.saveCard(workId, id, ChapterCard(summary = "第${i + 1}章里林月在渡口等船。"))
            store.setStatus(workId, id, ChapterStatus.FINAL)
        }
        store.addPackDoc(workId, PackKind.CHARACTER, "人物档案", "# 人物档案\n## 林月\n渡口茶馆的伙计。\n## 沈默\n常来喝茶的客人。")
        store.addPackDoc(workId, PackKind.CANON, "硬性设定", "# 硬性设定\n## 渡口\n渡口在城南，入夜就没有船。")
    }

    /** 处理主线程消息直到 [condition] 成立。 */
    private fun settle(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Timeouts.UI)
        while (!condition() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("等待超时：$what", condition())
    }

    private fun proposal(summary: String, settings: String = "[]") =
        """{"summary":"$summary","updates":[],"next":["林月过河去找杜娘"],"settings":$settings}"""

    private fun packText(title: String) = store.pack(workId).single { it.title == title }.let { store.packText(workId, it.id) }

    /** 打开收尾、等提议（和“学我的改法”）读完，[edit] 改一改，收好，返回写进了什么。 */
    private fun wrapAndCommit(vm: AppViewModel, chapterId: String, edit: (DeskWrap) -> DeskWrap = { it }): WrapSaved {
        val key = WritingDesk.key(workId, chapterId)
        val text = store.text(workId, chapterId)
        vm.deskWrap.wrap(workId, chapterId, text)
        settle("收尾提议读完") { vm.deskWrap.wraps.value[key]?.let { !it.loading && it.learn?.loading != true } == true }
        vm.deskWrap.edit(workId, chapterId, edit)
        var saved: WrapSaved? = null
        vm.deskWrap.commit(workId, chapterId, text) { saved = it }
        settle("收好") { saved != null }
        return saved!!
    }

    @Test
    fun tickedNewPeopleAndSettingsGoIntoThePackAndTheStorySoFarFollows() {
        wrapAnswer = proposal("杜娘在对岸染坊晾布，林月隔河喊她。", """[
            {"kind":"人物","name":"杜娘","text":"对岸染坊的老板娘","quote":"杜娘在染坊门口晾布"},
            {"kind":"设定","name":"染坊","text":"对岸的一间染坊，布晾在竹竿上","quote":"一匹一匹往竹竿上搭"},
            {"kind":"人物","name":"林月","text":"渡口茶馆的伙计","quote":"林月隔着河喊她"}]""")
        val vm = AppViewModel(app)
        val key = WritingDesk.key(workId, ids[5])
        vm.deskWrap.wrap(workId, ids[5], texts[5])
        settle("收尾提议读完") { vm.deskWrap.wraps.value[key]?.loading == false }
        val wrap = vm.deskWrap.wraps.value.getValue(key)
        // 设定包里已经有的（林月）不列；新的两条默认勾上，写明写进哪份文档。
        assertEquals(listOf("杜娘", "染坊"), wrap.settings.map { it.note.name })
        assertTrue(wrap.settings.all { it.chosen })
        assertTrue(wrap.settings[0].where, "人物档案" in wrap.settings[0].where)

        // 作者只勾杜娘，把那一句改了一下。
        vm.deskWrap.edit(workId, ids[5]) { w ->
            w.copy(settings = w.settings.map { s -> if (s.note.name == "染坊") s.copy(chosen = false) else s.copy(text = "对岸染坊的老板娘，嗓门大") })
        }
        var saved: WrapSaved? = null
        vm.deskWrap.commit(workId, ids[5], texts[5]) { saved = it }
        settle("收好") { saved != null }
        assertEquals(mapOf("人物档案" to 1), saved!!.pack)
        assertNull(saved!!.packError)
        assertTrue(packText("人物档案"), "杜娘" in packText("人物档案") && "嗓门大" in packText("人物档案"))
        assertFalse("染坊" in packText("硬性设定"))
        // 收好就算已收尾：状态记成 FINAL，显示“已收尾”，记下正文指纹。
        val chapter = store.get(workId)!!.chapter(ids[5])!!
        assertEquals(ChapterStatus.FINAL, chapter.status)
        assertEquals("已收尾", chapter.status.label)
        assertTrue(ChapterSyncs.isSynced(store.assist(workId).synced.getValue(ids[5]), texts[5]))

        // 故事至今跟着更新到这一章；这一卷还差一章没收尾，不汇总卷摘要。
        settle("故事至今更新") { store.digests(workId).story != null }
        val story = store.digests(workId).story!!
        assertEquals("林月在渡口等船。\n杜娘在对岸染坊晾布。", story.text)
        assertEquals(ids[5], story.throughId)
        assertTrue(store.digests(workId).volumes.isEmpty())
        val asked = fake.requests.single { isDigest(it) }.body
        assertTrue("杜娘在对岸染坊晾布，林月隔河喊她。" in asked)

        // 收最后一章：卷写完了，汇总卷摘要；故事至今接着往后写。
        wrapAnswer = proposal("沈默把灯放在船头，天亮前船到了对岸。")
        digestAnswer = """{"story":["林月在渡口等船。","船到了对岸。"],"volume":"第一卷里林月在渡口等了七天船。"}"""
        wrapAndCommit(vm, ids[6]) { it.copy(saveNext = false) }
        settle("卷摘要汇总好") { store.digests(workId).volumes.isNotEmpty() }
        val volume = store.digests(workId).volumes.getValue(store.get(workId)!!.volumes[0].id)
        assertEquals("第一卷里林月在渡口等了七天船。", volume.text)
        assertEquals(ids, volume.chapters)
        settle("故事至今写到第 7 章") { store.digests(workId).story?.throughId == ids[6] }
    }

    /** 前情没整理成不拦收尾；作者改过的故事至今不盖掉，卷摘要照样汇总。 */
    @Test
    fun aBadDigestAnswerDoesNotStopTheWrapAndAnEditedStoryIsKept() {
        wrapAnswer = proposal("杜娘在对岸染坊晾布。")
        digestAnswer = "前情我整理好了，就是林月等船。"
        val vm = AppViewModel(app)
        wrapAndCommit(vm, ids[5]) { it.copy(saveNext = false) }
        assertEquals(ChapterStatus.FINAL, store.get(workId)!!.chapter(ids[5])!!.status)
        settle("问过前情") { fake.requests.any { isDigest(it) } }
        Thread.sleep(50)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertNull(store.digests(workId).story)

        // 作者自己写了故事至今：收最后一章只汇总卷摘要，故事至今不动。
        vm.writing.saveStory(workId, "林月自己记的前情。")
        settle("故事至今存成你改过的") { store.digests(workId).story?.edited == true }
        digestAnswer = """{"story":["不该写进去的一句。"],"volume":"第一卷里林月在渡口等了七天船。"}"""
        wrapAnswer = proposal("沈默把灯放在船头。")
        wrapAndCommit(vm, ids[6]) { it.copy(saveNext = false) }
        settle("卷摘要汇总好") { store.digests(workId).volumes.isNotEmpty() }
        assertEquals("林月自己记的前情。", store.digests(workId).story!!.text)
    }

    private val ban = "眼中闪过一丝慌乱"

    /** AI 原稿里 [n] 句都带着 [ban]，作者全删了。 */
    private fun cutChapter(id: String, n: Int) {
        val ai = (List(n) { i -> "林月${ban}，把第${i + 1}盏灯笼挂上船头。" } + "老周在岸上喊了一声，杜娘没应。").joinToString("\n")
        val fin = (List(n) { i -> "林月把第${i + 1}盏灯笼挂上船头。" } + "老周在岸上喊了一声，杜娘没应。").joinToString("\n")
        store.saveText(workId, id, ai, count = false)
        store.recordAiText(workId, id, ai)
        store.saveText(workId, id, fin, count = false)
    }

    @Test
    fun learningFromTheAuthorsEditsFollowsTheSwitch() {
        wrapAnswer = proposal("林月挂好了灯笼。")
        cutChapter(ids[5], 2)
        cutChapter(ids[6], 1)
        val vm = AppViewModel(app)
        // 前一章删过两处：收尾时本机比对、累积。
        learnAnswer = """{"rules":[]}"""
        wrapAndCommit(vm, ids[5]) { it.copy(saveNext = false) }
        // 这一章又删一处：跨了章，提黑名单词，默认勾上；AI 归纳的那条默认不勾。
        learnAnswer = """{"rules":[{"kind":"rule","text":"动作写在对白前面，别补解释","p":1}]}"""
        val key = WritingDesk.key(workId, ids[6])
        vm.deskWrap.wrap(workId, ids[6], store.text(workId, ids[6]))
        settle("学我的改法读完") { vm.deskWrap.wraps.value[key]?.let { !it.loading && it.learn?.loading == false } == true }
        val learn = vm.deskWrap.wraps.value.getValue(key).learn!!
        val local = learn.candidates.single { it.kind == LearnKind.BAN }
        assertEquals(ban, local.text)
        val fromAi = learn.candidates.single { it.source == EditLearning.FROM_AI }
        assertEquals("动作写在对白前面，别补解释", fromAi.text)
        assertTrue(local.key in learn.picked)
        assertFalse(fromAi.key in learn.picked)
        assertTrue(fake.requests.last { isLearn(it) }.body.contains("林月$ban"))
        // 作者把 AI 那条取消了勾（明确不要）：收好时黑名单词进黑名单，AI 那条记进“不再提”。
        vm.deskWrap.edit(workId, ids[6]) { w -> w.copy(learn = w.learn!!.toggle(fromAi.key, false)) }
        var saved: WrapSaved? = null
        vm.deskWrap.commit(workId, ids[6], store.text(workId, ids[6])) { saved = it }
        settle("收好") { saved != null }
        assertEquals(1, saved!!.learned)
        assertTrue(ban in store.assist(workId).banned)
        assertTrue(store.assist(workId).learned.isEmpty())
        assertTrue(fromAi.key in store.learning(workId).dismissed)
    }

    @Test
    fun withTheSwitchOffNothingIsLearned() {
        wrapAnswer = proposal("林月挂好了灯笼。")
        cutChapter(ids[5], 2)
        cutChapter(ids[6], 1)
        store.updateAssist(workId) { it.copy(learnEdits = false) }
        val before = store.learning(workId)
        val vm = AppViewModel(app)
        listOf(ids[5], ids[6]).forEach { id ->
            val saved = wrapAndCommit(vm, id) { w ->
                // 关着“学我的改法”：收尾页上没有这一组。
                assertNull(w.learn)
                w.copy(saveNext = false)
            }
            assertEquals(0, saved.learned)
        }
        // 不比对、不累积、不问 AI，黑名单和学到的都没多。
        assertTrue(fake.requests.none { isLearn(it) })
        assertEquals(before.tallies, store.learning(workId).tallies)
        assertTrue(store.assist(workId).banned.isEmpty())
        assertTrue(store.assist(workId).learned.isEmpty())
    }

    @Test
    fun batchSummariesSkipWrappedChaptersAndCanBeStoppedAndResumed() {
        // 导入的长书：前五章的摘要清掉（像刚导入），第 3 章收过尾（摘要由收尾写，这里不碰）。
        ids.take(5).forEach { id -> store.saveCard(workId, id, ChapterCard()) }
        store.updateAssist(workId) { it.copy(synced = it.synced + (ids[2] to SyncMark(ChapterSyncs.hash(texts[2]), 1L))) }
        val vm = AppViewModel(app)
        val rows = ids.mapIndexed { i, id ->
            OutlineRow(id, "第${i + 1}章", "第一卷", i + 1, emptyList(), saved = false,
                status = if (id == ids[2]) OutlineStatus.WRAPPED else OutlineStatus.WRITING, summarized = store.card(workId, id).summary.isNotBlank(),
                marked = id == ids[2])
        }
        // 章纲上“补摘要”算的是同一批：有正文、没摘要，正文也不是收尾时记下的那份。
        assertEquals(ids - ids[2], OutlinePlan.needSummary(rows).map { it.chapterId })

        // 第一章写好、第二章还在等 AI 时停下：写好的存着，没写成的不写。
        val gate = CountDownLatch(1)
        summaryGate = gate
        vm.writingAi.summarizeAll(workId)
        settle("第一章写好、第二章在问") { store.card(workId, ids[0]).summary.isNotBlank() && summaryCount.get() >= holdAt }
        assertEquals(1, vm.writingAi.summaries.value?.done)
        vm.writingAi.stopSummaries()
        gate.countDown()
        settle("停下") { vm.writingAi.summaries.value == null }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals("这一章林月在渡口等船。", store.card(workId, ids[0]).summary)
        assertEquals("", store.card(workId, ids[1]).summary)

        // 再点一次接着补：写好的跳过，收过尾的那章始终不碰。
        summaryGate = null
        val before = fake.requests.count { isSummary(it) }
        vm.writingAi.summarizeAll(workId)
        settle("补完") { (ids - ids[2]).all { store.card(workId, it).summary.isNotBlank() } && vm.writingAi.summaries.value == null }
        assertEquals("", store.card(workId, ids[2]).summary)
        val again = fake.requests.filter { isSummary(it) }.drop(before)
        assertEquals("接着补剩下的五章", 5, again.size)
        fun asks(i: Int, r: AiRequest) = texts[i].lines().first() in r.body
        assertTrue(again.none { asks(0, it) || asks(2, it) })
        assertTrue(fake.requests.none { isSummary(it) && asks(2, it) })
    }

    /** 学到的规则不进摘要。写作台写正文带上学到的规则见 [com.xycs.lingyuereader.ai.LearnEditsTest]。 */
    @Test
    fun learnedRulesStayOutOfSummaries() {
        store.updateAssist(workId) { it.copy(learned = listOf("对白说完就收住。")) }
        val vm = AppViewModel(app)
        var done = false
        CoroutineScope(Dispatchers.IO).launch { vm.writingAi.summarize(workId, ids[5]); done = true }
        settle("写好摘要") { done }
        val asked = fake.requests.filter { isSummary(it) }
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.none { "对白说完就收住" in it.body })
    }
}
