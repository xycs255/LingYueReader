package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.AuthorSample
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.Digests
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.StoryDigest
import com.xycs.lingyuereader.data.VolumeDigest
import com.xycs.lingyuereader.data.WorkStore
import java.io.File

/**
 * 写作模式 v2 上下文组装测试用的一部虚构作品《渡灯记》：两卷六章，人物林月、沈默、老周、杜娘、顾长风。
 * 设定包里有人物档案（每人一节）、硬性设定（渡口一节短的，京城、盐税两节长的）、不变量、总纲（含结局一节）、
 * 一份对 AI 隐藏到第 4 章的“灯主之谜”、写作规范，和不发 AI 的卷纲细纲、伏笔表；账本里有现状、秘密、伏笔、后面才成立的事。
 */
class DuDengBook(root: File) {
    val store = WorkStore(root)
    val workId: String
    val volume1: String
    val volume2: String
    /** 第 1 到第 6 章的 id（[ch] 第 0 项是第 1 章）。 */
    val ch = mutableListOf<String>()
    val mysteryDoc: String

    init {
        val w = store.create("渡灯记")
        workId = w.id
        volume1 = w.volumes[0].id
        store.renameVolume(workId, volume1, "第一卷")
        ch += w.chapters[0].id
        ch += store.addChapter(workId, volume1)!!.second.id
        volume2 = store.addVolume(workId, "第二卷")!!.volumes.last().id
        repeat(4) { ch += store.addChapter(workId, volume2)!!.second.id }
        ch.forEachIndexed { i, id -> store.renameChapter(workId, id, "第${i + 1}章") }
        store.saveText(workId, ch[0], "林月在渡口茶馆擦桌子。\n沈默进门要了一壶茶。", count = false)
        store.saveText(workId, ch[1], "夜里下起了雨。\n老周把门闩插上，说今晚不会有船了。", count = false)
        store.saveText(workId, ch[2], "林月站在渡口。\n雨还没停。", count = false)
        store.saveText(workId, ch[4], "杜娘在染坊门口晾布，一匹一匹往竹竿上搭。\n".repeat(60).trim(), count = false)

        store.addPackDoc(workId, PackKind.CHARACTER, "人物档案", "# 人物档案\n" + listOf(
            "林月" to "渡口茶馆的伙计，说话快，右手有旧伤。",
            "沈默" to "常来喝茶的客人，话少，左手总揣在袖子里。",
            "老周" to "茶馆掌柜，胆小，记账一丝不差。",
            "杜娘" to "对岸染坊的老板娘，嗓门大。",
            "顾长风" to "京城来的捕头，追一桩旧案。",
        ).joinToString("\n") { (n, t) -> "## $n\n$t" })
        store.addPackDoc(workId, PackKind.CANON, "硬性设定", "# 硬性设定\n" +
            "## 渡口\n渡口在城南，入夜就没有船。\n" +
            "## 京城\n" + "城墙很高，街上热闹，衙门前天天排着长队。".repeat(150) + "\n" +
            "## 盐税\n" + "盐税每年加一成，私贩越抓越多。".repeat(150))
        store.addPackDoc(workId, PackKind.INVARIANT, "不变量", "灯一旦熄灭就不能再点。")
        store.addPackDoc(workId, PackKind.OUTLINE, "总纲", "# 总纲\n## 主线\n林月追查渡口那盏灯的来历。\n## 结局\n最后灯熄了，渡口再没有夜船。")
        mysteryDoc = store.addPackDoc(workId, PackKind.OUTLINE, "灯主之谜", "灯主是沈默的师父，二十年前死在渡口。").id
        store.updatePackDoc(workId, mysteryDoc) { it.copy(hideUntil = ch[3]) }
        store.addPackDoc(workId, PackKind.STYLE, "写作规范", "对白要短，一句不超过二十字。")
        store.addPackDoc(workId, PackKind.VOLUME, "卷纲细纲", "第3章：林月等船。")
        store.addPackDoc(workId, PackKind.FORESHADOW, "伏笔表", "| 伏笔 | 埋 |\n|---|---|\n| 玉佩 | 第1章 |")

        store.updateAssist(workId) {
            it.copy(banned = listOf("冷笑一声"), learned = listOf("对白后面少写神态"), flavor = "冷峻的江湖悬疑",
                samples = listOf(AuthorSample("s1", "雨落在渡口的木板上，一声比一声密。林月把灯往里挪了挪。")))
        }

        store.applyLedger(workId, listOf(
            LedgerEntry(kind = LedgerKind.STATE, subject = "林月", aspect = "身体", text = "右臂受伤", from = 2),
            LedgerEntry(kind = LedgerKind.STATE, subject = "顾长风", aspect = "位置", text = "在京城衙门", from = 1),
            LedgerEntry(kind = LedgerKind.KNOW, subject = "林月", text = "沈默就是灯主的徒弟", from = 1, until = 4, secret = true),
            LedgerEntry(kind = LedgerKind.PROMISE, text = "玉佩的来历", from = 1, payoff = 3),
            LedgerEntry(kind = LedgerKind.PROMISE, text = "杜娘是灯主的女儿", from = 2, payoff = 5, secret = true),
            LedgerEntry(kind = LedgerKind.KNOW, subject = "老周", text = "老周知道渡口下面有暗道", from = 5),
            LedgerEntry(kind = LedgerKind.EVENT, subject = "林月", text = "渡口的灯被人点亮了", from = 1),
            // 章号说第 2 章就揭开，章 id 说第 5 章：按章 id 算。
            LedgerEntry(kind = LedgerKind.EVENT, subject = "沈默", text = "沈默暗中投靠了盐帮", from = 1, until = 2, untilId = ch[4], secret = true),
            LedgerEntry(kind = LedgerKind.EVENT, text = "沈默埋下的那封信写着三个名字", from = 1, secret = true),
        ).map { LedgerOp.Add(it) }, "测试")

        store.saveCard(workId, ch[2], ChapterCard(pov = "林月", points = listOf(
            ChapterPoint("p1", "林月在渡口等船，遇见沈默"),
            ChapterPoint("p2", "两人谈起玉佩的来历"),
            ChapterPoint("p3", "门外有人敲门"),
        )))
        store.saveCard(workId, ch[5], ChapterCard(pov = "林月", points = listOf(ChapterPoint("q1", "林月过河去染坊找杜娘"), ChapterPoint("q2", "渡口的灯又亮了"))))
        listOf(2, 3, 4).forEach { i -> store.updateCard(workId, ch[i]) { it.copy(summary = "第${i + 1}章的摘要：林月和沈默在渡口说了一夜的话。") } }
        store.updateDigests(workId) {
            Digests(
                story = StoryDigest("林月在渡口茶馆做伙计，夜里看见渡口的灯亮了。", throughId = ch[1], throughNo = 2),
                volumes = mapOf(volume1 to VolumeDigest("第一卷：林月发现渡口的灯。", listOf(ch[0], ch[1]))),
            )
        }
    }

    val config = AiConfig(
        enabled = true, preset = AiPresets.DEEPSEEK, protocol = AiProtocol.OPENAI, baseUrl = "https://api.deepseek.com",
        model = AiPresets.DEEPSEEK_V4_PRO, keys = mapOf(AiPresets.DEEPSEEK to "sk-test"),
    )

    fun source(index: Int, text: String? = null): ContextSource = WritingContext.gather(store, workId, ch[index], text)

    /** 发给 AI 的全部文字（系统消息加用户消息）。 */
    fun sent(r: ContextRecord) = r.system + "\n" + r.user
}
