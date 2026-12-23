package com.xycs.lingyuereader.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.testing.ComposeUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingWorkOverviewUiTest {
    @get:Rule val compose = createComposeRule()
    private val ui = ComposeUi(compose)

    @Test
    fun primaryRoutesStayVisibleAndSecondaryRoutesRemainReachable() {
        val called = mutableListOf<String>()
        val chapter = WorkChapter("c", "第一章 夜渡", words = 26, status = ChapterStatus.DRAFT)
        val work = Work("w", "长夜", volumes = listOf(Volume("v", "正文", listOf(chapter))))
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    // 作品页上它在列表的一项里，几块从上往下排；这里用一列代替。
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    WritingWorkOverview(
                        work = work,
                        packCount = 2,
                        ledgerCount = 3,
                        pendingChanges = 1,
                        ruleCount = 2,
                        busy = false,
                        review = ReviewOverview("上次读到第一章 62%", listOf(chapter to 2)),
                        actions = WritingWorkOverviewActions(
                            openChapter = { called += "chapter" },
                            newChapter = { called += "new" },
                            openPack = { called += "pack" },
                            openLedger = { called += "ledger" },
                            openAi = { called += "ai" },
                            review = { called += "read" },
                            listen = { called += "listen" },
                            openTodo = { called += "todo ${it?.title}" },
                            openChanges = { called += "changes" },
                            openRules = { called += "rules" },
                        ),
                    )
                    }
                }
            }
        }

        compose.onNodeWithText("继续写").performClick()
        compose.onNodeWithText("设定包").performClick()
        compose.onNodeWithText("故事账本").performClick()
        compose.onNodeWithText("写作 AI").performClick()
        assertEquals(listOf("chapter", "pack", "ledger", "ai"), called)

        // 墨色按钮下面的“待同步设定”能点，打开变更登记；旧的“N 章待整理”去掉了（没收尾的章在章纲上看）。
        compose.onNodeWithText("章待整理", substring = true).assertDoesNotExist()
        compose.onNodeWithText("1 条待同步设定 ›").performClick()
        assertEquals(listOf("chapter", "pack", "ledger", "ai", "changes"), called)

        // 审稿：接着读、接着听；待改的一处一处过，或只过那一章的。
        called.clear()
        compose.onNodeWithText("上次读到第一章 62%").assertExists()
        ui.click("接着读", scroll = true)
        ui.click("接着听", scroll = true)
        ui.click("待改 2 处 ›", scroll = true)
        ui.click("2 处", scroll = true)
        assertEquals(listOf("read", "listen", "todo null", "todo 第一章 夜渡"), called)
        called.clear()

        // “更多功能”在本页展开（读屏念已收起 / 已展开），没有组名“其他写作工具”，也没有单独的“伏笔”“整理没整理的章节”行。
        compose.onNodeWithText("其他写作工具").assertDoesNotExist()
        compose.onNodeWithText("当书预览").assertDoesNotExist()
        compose.onNodeWithText("更多功能").performScrollTo().assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "已收起"))
        compose.onNodeWithText("更多功能").performClick()
        compose.onNodeWithText("更多功能").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "已展开"))
        compose.onNodeWithText("当书预览").assertDoesNotExist()
        compose.onNodeWithText("变更登记").assertExists().performScrollTo().performClick()
        compose.onNodeWithText("检查规则").assertExists().performScrollTo().performClick()
        compose.onNodeWithText("伏笔").assertDoesNotExist()
        compose.onNodeWithText("整理没整理的章节").assertDoesNotExist()
        assertEquals(
            listOf("changes", "rules"),
            called,
        )
    }

    /** 约 3 卷 60 章、状态混着的虚构作品：竖条图和几个入口用。 */
    private fun mixedWork(): Work {
        val statuses = listOf(ChapterStatus.FINAL, ChapterStatus.FINAL, ChapterStatus.REVISION, ChapterStatus.DRAFT, ChapterStatus.OUTLINE)
        val volumes = (1..3).map { v ->
            Volume("v$v", "第${listOf("一", "二", "三")[v - 1]}卷", (1..20).map { i ->
                val n = (v - 1) * 20 + i
                WorkChapter("c$n", "第${n}章 渡口$n", words = if (n % 5 == 0) 0 else 3000 + n * 10, updatedAt = n.toLong(), status = statuses[n % 5])
            })
        }
        return Work("w", "长夜", author = "沈默", volumes = volumes)
    }

    private fun setOverview(work: Work, opened: MutableList<String>, menu: MutableList<String> = mutableListOf()) {
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        WritingWorkOverview(
                            work = work,
                            packCount = 7,
                            ledgerCount = 12,
                            pendingChanges = 0,
                            ruleCount = 0,
                            busy = false,
                            unsyncedIds = setOf("c3", "c4"),
                            promises = PromiseCounts(total = 6, open = 4, due = 0),
                            aiProvider = "DeepSeek",
                            todayWords = 1200,
                            dailyGoal = 3000,
                            actions = WritingWorkOverviewActions(
                                openChapter = { opened += it.id },
                                newChapter = {},
                                openPack = {},
                                openLedger = {},
                                openAi = {},
                                review = {},
                                openChanges = {},
                                openRules = {},
                                openChapterMenu = { menu += it.id },
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun entriesShowWhatMattersAndTheHeadSummarizesTheBook() {
        val work = mixedWork()
        setOverview(work, mutableListOf())
        // 继续写：上次写的章名；设定包：文档数；账本：没收的伏笔数；写作 AI：服务商。
        compose.onNode(hasText("继续写") and hasText("第60章 渡口60")).assertExists()
        compose.onNode(hasText("设定包") and hasText("7 份文档")).assertExists()
        compose.onNode(hasText("故事账本") and hasText("4 条伏笔没收")).assertExists()
        compose.onNode(hasText("写作 AI") and hasText("DeepSeek")).assertExists()
        // 书名旁边：几卷几章多少字、已收尾 24 / 60（读屏带着比例）；有每天的目标时再写今天写了多少。
        compose.onNodeWithText("3 卷 · 60 章 · ${wordsText(work.words)}").assertExists()
        compose.onNodeWithText("已收尾 24 / 共 60 章").assertExists()
        compose.onNodeWithContentDescription("已收尾 24 / 共 60 章", substring = true)
            .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo, androidx.compose.ui.semantics.ProgressBarRangeInfo(24 / 60f, 0f..1f)))
        compose.onNodeWithText("今天写了 1,200 字 · 目标 3,000").assertExists()
    }

    @Test
    fun aiEntrySaysNotSetWithoutAProvider() {
        val chapter = WorkChapter("c", "第一章 夜渡", words = 26, status = ChapterStatus.DRAFT)
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    WritingWorkOverview(
                        work = Work("w", "长夜", volumes = listOf(Volume("v", "正文", listOf(chapter)))),
                        packCount = 0, ledgerCount = 0, pendingChanges = 0,
                        ruleCount = null, busy = false,
                        actions = WritingWorkOverviewActions({}, {}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
        }
        compose.onNode(hasText("写作 AI") and hasText("未设置")).assertExists()
        compose.onNode(hasText("设定包") and hasText("还没有文档")).assertExists()
        compose.onNode(hasText("故事账本") and hasText("还没有记录")).assertExists()
    }

    @Test
    fun tappingABarOpensThatChapterAndLongPressAsksForTheMenu() {
        val opened = mutableListOf<String>()
        val menu = mutableListOf<String>()
        setOverview(mixedWork(), opened, menu)
        val first = compose.onNodeWithContentDescription("第一卷 20 章", substring = true)
        // 一条约 14dp 宽、缝 3dp，一行高 36dp：第 2 条在 25dp 处；点在条上面空着的地方也算它。
        val (x, y) = with(compose.density) { 25.dp.toPx() to 9.dp.toPx() }
        first.performTouchInput { click(Offset(x, y)) }
        assertEquals(listOf("c2"), opened)
        first.performTouchInput { longClick(Offset(x, y)) }
        assertEquals(listOf("c2"), menu)
        // 第二卷的第 1 条是第 21 章。
        compose.onNodeWithContentDescription("第二卷 20 章", substring = true).performTouchInput {
            click(Offset(with(compose.density) { 9.dp.toPx() }, with(compose.density) { 9.dp.toPx() }))
        }
        assertEquals(listOf("c2", "c21"), opened)
    }

    @Test
    fun eachVolumeIsDescribedAndEachChapterCanBeOpenedFromTheAccessibilityActions() {
        val opened = mutableListOf<String>()
        setOverview(mixedWork(), opened)
        // 每卷一段文字说明：状态分布和没收尾的章数。
        compose.onNodeWithContentDescription("第一卷 20 章：已收尾 8、修订 4、草稿 4、细纲 4，2 章没收尾").assertExists()
        compose.onNodeWithContentDescription("第三卷 20 章：已收尾 8、修订 4、草稿 4、细纲 4").assertExists()
        // 逐章：自定义操作，名字里有章名和状态。
        val node = compose.onNodeWithContentDescription("第一卷 20 章", substring = true).fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(20, actions.size)
        val third = actions.single { it.label.startsWith("打开第3章 渡口3") }
        assertEquals("打开第3章 渡口3，草稿，没收尾", third.label)
        third.action()
        assertEquals(listOf("c3"), opened)
        // 图例：四种状态和“没收尾或收尾后改过”的小红点。
        listOf("细纲", "草稿", "修订", "已收尾", "没收尾或收尾后改过").forEach { compose.onNodeWithText(it).assertExists() }
    }

    /** 少于 10 章：只有书名旁边的数字，不画竖条图、不排图例；10 章起才有。 */
    @Test
    fun fewChaptersShowNoMapOrLegend() {
        val nine = Work("w", "长夜", volumes = listOf(Volume("v", "正文", (1..9).map { WorkChapter("c$it", "第${it}章", words = 10, status = ChapterStatus.DRAFT) })))
        var work by androidx.compose.runtime.mutableStateOf(nine)
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        WritingWorkOverview(
                            work = work, packCount = 0, ledgerCount = 0, pendingChanges = 0,
                            ruleCount = null, busy = false, actions = WritingWorkOverviewActions({}, {}, {}, {}, {}, {}, {}, {}),
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("已收尾 0 / 共 9 章 · 草稿 9").assertExists()
        compose.onNodeWithContentDescription("正文 9 章", substring = true).assertDoesNotExist()
        compose.onNodeWithText("已收尾").assertDoesNotExist()
        compose.onNodeWithText("没收尾或收尾后改过").assertDoesNotExist()
        work = Work("w", "长夜", volumes = listOf(Volume("v", "正文", (1..10).map { WorkChapter("c$it", "第${it}章", words = 10, status = ChapterStatus.DRAFT) })))
        compose.onNodeWithContentDescription("正文 10 章", substring = true).assertExists()
        compose.onNodeWithText("已收尾").assertExists()
        assertEquals(10, CHAPTER_MAP_MIN)
    }

    /** 点书名那一块改作品信息；体检有冷了的线时“继续写”下面一枚胶囊打开体检表；故事至今、体检在“更多功能”里。 */
    @Test
    fun titleAreaEditsInfoAndTheReviewToolsLiveInMore() {
        val called = mutableListOf<String>()
        val chapter = WorkChapter("c", "第一章 夜渡", words = 26, status = ChapterStatus.DRAFT)
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        WritingWorkOverview(
                            work = Work("w", "长夜", author = "沈默", volumes = listOf(Volume("v", "正文", listOf(chapter)))),
                            packCount = 1, ledgerCount = 1, pendingChanges = 0,
                            ruleCount = 0, busy = false,
                            story = com.xycs.lingyuereader.data.StoryDigest("林月过了河。\n老周没回来。", "c", 1, edited = true),
                            pulse = "2 条冷了",
                            pulseWarn = true,
                            pulseAlerts = 2,
                            actions = WritingWorkOverviewActions(
                                {}, {}, {}, {}, {}, {}, {}, {},
                                editInfo = { called += "info" },
                                openStory = { called += "story" },
                                openPulse = { called += "pulse" },
                            ),
                        )
                    }
                }
            }
        }
        // 书名、笔名是一整块能点的，读屏念“改作品信息”。
        val info = compose.onNode(hasText("长夜") and hasText("沈默") and hasText("改信息") and androidx.compose.ui.test.hasClickAction())
        assertEquals("改作品信息", info.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        info.performClick()
        compose.onNodeWithText("2 条线索冷了 ›").performClick()
        assertEquals(listOf("info", "pulse"), called)
        compose.onNodeWithText("故事至今").assertDoesNotExist()
        compose.onNodeWithText("更多功能").performScrollTo().performClick()
        compose.onNodeWithText("2 句 · 写到第 1 章 · 你改过的").assertExists()
        compose.onNodeWithText("故事至今").performScrollTo().performClick()
        compose.onNodeWithText("线索与节奏体检").performScrollTo().performClick()
        assertEquals(listOf("info", "pulse", "story", "pulse"), called)
    }
}
