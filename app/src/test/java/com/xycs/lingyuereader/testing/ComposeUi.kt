package com.xycs.lingyuereader.testing

import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.xycs.lingyuereader.ui.glass.DIALOG_TEST_TAG
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * 界面测试的共用动作：等、按语义点。
 *
 * - [waitFor] 每次检查前先处理主线程消息（编辑框光标一直闪，界面不“空闲”，不手动处理协程走不下去）；
 *   超时时打出现场（见 [TestDump]）再原样抛出。
 * - [click] 不按坐标点：等节点唯一、可点、露在屏幕里、连着两次位置不变再点。
 *   滚过去时按当时的位置算滚多远，上方晚一步读完的内容长高会把它挤走；对话框刚弹出时也还在往上滑。按旧位置点下去会点空。
 * - [inDialog] 只在对话框（和底部面板）里找，避开页面上同名的字。
 *
 * [timeout] 是这个类里各种等待的默认上限；老测试原来等 10 秒的传 [Timeouts.SHORT]，保持原样。
 */
class ComposeUi(
    private val compose: ComposeTestRule,
    private val timeout: Long = Timeouts.UI,
    private val scope: SemanticsMatcher? = null,
) {
    /** 只在对话框里找、点。 */
    val dialog: ComposeUi get() = ComposeUi(compose, timeout, inDialogMatcher)

    fun <T> inDialog(block: ComposeUi.() -> T): T = dialog.block()

    private fun scoped(matcher: SemanticsMatcher) = scope?.let { matcher and it } ?: matcher

    /** 等 [condition] 成立；超时打出现场，[what] 写进现场标题。 */
    fun waitFor(timeout: Long = this.timeout, what: String = "条件成立", condition: () -> Boolean) =
        waitFor(timeout, what, { "" }, condition)

    /** [detail] 是超时那一刻补在标题后面的说明（比如最后一次为什么没点）。 */
    private fun waitFor(timeout: Long, what: String, detail: () -> String, condition: () -> Boolean) {
        try {
            compose.waitUntil(what, timeout) {
                shadowOf(Looper.getMainLooper()).idle()
                condition()
            }
        } catch (e: ComposeTimeoutException) {
            throw TestDump.attach(e, what + detail(), compose)
        }
    }

    /**
     * 过 [millis] 毫秒：把界面的测试时钟和主线程的钟一起拨过去，不真等。
     * “停笔 0.8 秒自动保存”“提示条过 4 秒收起”这类停一下数的是测试时钟，[waitFor] 每走一帧（16 毫秒）要真睡 10 毫秒，
     * 干等差不多是按真时间等。拨过去只让该开始的事开始，后面写盘还在后台：照旧接一个 [waitFor] 等结果。
     */
    fun passTime(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    /** 停笔：编辑器、设定文档、口味这些边打边存的都到了该存的时候。 */
    fun pauseTyping() = passTime(TYPING_PAUSE)

    /** 提示条显示够了、自己收起。 */
    fun letMessageGo(text: String) {
        waitForText(text)
        passTime(MESSAGE_SHOWN)
        waitForGone(text)
    }

    fun exists(matcher: SemanticsMatcher): Boolean = compose.onAllNodes(scoped(matcher)).fetchSemanticsNodes().isNotEmpty()

    fun waitFor(matcher: SemanticsMatcher, timeout: Long = this.timeout) = waitFor(timeout, "出现 ${matcher.description}") { exists(matcher) }

    fun waitForGone(matcher: SemanticsMatcher, timeout: Long = this.timeout) = waitFor(timeout, "${matcher.description} 消失") { !exists(matcher) }

    /** 默认按子串找，和各测试类原来抄的 waitForText 一样。 */
    fun waitForText(text: String, substring: Boolean = true, timeout: Long = this.timeout) = waitFor(hasText(text, substring), timeout)

    fun waitForGone(text: String, substring: Boolean = true, timeout: Long = this.timeout) = waitForGone(hasText(text, substring), timeout)

    fun waitForDescription(description: String, substring: Boolean = false, timeout: Long = this.timeout) =
        waitFor(hasContentDescription(description, substring), timeout)

    /** 按钮可能先显示、等数据读好才可点：等它可点。 */
    fun waitForEnabled(text: String, timeout: Long = this.timeout) = waitFor(hasText(text) and isEnabled(), timeout)

    /** 点文字为 [text] 的节点（默认整串相等，同 onNodeWithText）。[scroll] 先滚过去。 */
    fun click(
        text: String, substring: Boolean = false, scroll: Boolean = false, index: Int? = null,
        timeout: Long = this.timeout, onMissing: (() -> Unit)? = null,
    ) = click(hasText(text, substring), scroll, index, timeout, onMissing)

    /** 点内容描述为 [description] 的节点（读屏念的名字，图标按钮都有）。 */
    fun clickDescription(
        description: String, substring: Boolean = false, scroll: Boolean = false, index: Int? = null,
        timeout: Long = this.timeout, onMissing: (() -> Unit)? = null,
    ) = click(hasContentDescription(description, substring), scroll, index, timeout, onMissing)

    /**
     * 点 [matcher] 找到的节点：唯一（给了 [index] 就取那一个）、可点、露在屏幕里，且连着两次检查位置不变，再点。
     * [scroll] 每次检查前先滚过去（节点得在可滚动的列表里）。
     * [onMissing]：找不到时做一下（比如点正文叫出菜单栏）。菜单可能正在收起：先看见、再消失，下次检查找不到就再叫一次，
     * 不会像“先看在不在、再点”那样看见时还在、点时已经没了。
     */
    fun click(
        matcher: SemanticsMatcher, scroll: Boolean = false, index: Int? = null,
        timeout: Long = this.timeout, onMissing: (() -> Unit)? = null,
    ) {
        val target = scoped(matcher)
        var last: Rect? = null
        var why = "还没找到"
        waitFor(timeout, "点 ${target.description}", { "（最后一次没点：$why）" }) {
            val nodes = compose.onAllNodes(target).fetchSemanticsNodes()
            val found = if (index == null) nodes.singleOrNull() else nodes.getOrNull(index)
            if (found == null) {
                why = if (index == null) "找到 ${nodes.size} 个，要正好 1 个" else "只找到 ${nodes.size} 个，没有第 ${index + 1} 个"
                last = null
                if (nodes.isEmpty()) onMissing?.invoke()
                return@waitFor false
            }
            // 刚找到的节点可能马上被换掉（比如按钮由不可点变可点，重组出一个新节点）：按旧 id 找不到就下次重新找。
            val node = try {
                if (scroll) byId(found.id).performScrollTo()
                byId(found.id).fetchSemanticsNode()
            } catch (e: AssertionError) {
                why = "节点刚换掉：${e.message.orEmpty().lineSequence().firstOrNull().orEmpty()}"
                last = null
                return@waitFor false
            }
            val now = node.boundsInRoot
            val steady = now == last
            last = now
            why = when {
                SemanticsProperties.Disabled in node.config -> "还不可点"
                !shown(node) -> "不在屏幕里：$now，屏幕 ${rootOf(node).boundsInRoot}"
                !steady -> "位置还在变：$now"
                else -> return@waitFor true
            }
            false
        }
        (if (index == null) compose.onNode(target) else compose.onAllNodes(target)[index]).performClick()
    }

    private fun byId(id: Int): SemanticsNodeInteraction = compose.onNode(SemanticsMatcher("id=$id") { it.id == id })

    private fun rootOf(node: SemanticsNode): SemanticsNode = generateSequence(node) { it.parent }.last()

    /**
     * 露在屏幕里：可见部分（裁掉列表视口外的）在窗口内，且够点——小节点要整个露出来，
     * 比 [CLICKABLE_DP] 大的（一整段正文）露出一块够大的就行，点的是可见部分的中心。
     */
    private fun shown(node: SemanticsNode): Boolean {
        val visible = node.boundsInRoot
        val screen = rootOf(node).boundsInRoot
        if (visible.width <= 0f || visible.height <= 0f) return false
        if (visible.left < screen.left || visible.top < screen.top || visible.right > screen.right || visible.bottom > screen.bottom) return false
        val full = node.size
        val enough = CLICKABLE_DP * node.layoutInfo.density.density
        return visible.width >= minOf(full.width.toFloat(), enough) - 1f && visible.height >= minOf(full.height.toFloat(), enough) - 1f
    }

    companion object {
        /** 露出这么大一块（dp）就算能点中。 */
        private const val CLICKABLE_DP = 24f

        /** 边打边存的几处最长停 800 毫秒。 */
        private const val TYPING_PAUSE = 1_000L

        /** 短提示显示 4 秒，再加收起的动画。 */
        private const val MESSAGE_SHOWN = 5_000L

        /** 对话框、底部面板里的节点（GlassDialog / GlassSheet 带着这个测试标签）。 */
        val inDialogMatcher: SemanticsMatcher = hasAnyAncestor(hasTestTag(DIALOG_TEST_TAG))
    }
}
