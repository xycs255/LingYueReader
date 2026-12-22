package com.xycs.lingyuereader.ui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    @Test
    fun theShrunkPageLandsOnTheCover() {
        // 1000×2000 的窗口，封面在 (100, 300)–(400, 720)。
        val cover = Rect(100f, 300f, 400f, 720f)
        OpenFrom.set("b", cover, 1000f, 2000f)
        val s = OpenFrom.widthFraction
        assertEquals(0.3f, s, 1e-4f)
        // 绕支点缩到 s 倍后，整页的中心。
        val cx = (OpenFrom.pivotX + s * (0.5f - OpenFrom.pivotX)) * 1000f
        val cy = (OpenFrom.pivotY + s * (0.5f - OpenFrom.pivotY)) * 2000f
        assertEquals(cover.center.x, cx, 0.5f)
        assertEquals(cover.center.y, cy, 0.5f)
    }

    /** 退回书架：刚读的那本排到前面、看不见了才回到顶上；看得见的、没读过书的都停在原处。 */
    @Test
    fun theShelfOnlyGoesBackToTheTopWhenTheBookJustReadHasMovedAbove() {
        val ids = listOf("渡灯", "夜航", "旧书", "废稿")
        OpenFrom.opened = "渡灯"
        assertTrue(OpenFrom.movedAbove(ids, headers = 1, firstVisible = 3))
        assertFalse("只管刚读完回来的这一次", OpenFrom.movedAbove(ids, headers = 1, firstVisible = 3))
        OpenFrom.opened = "旧书"
        assertFalse("还在停着的地方", OpenFrom.movedAbove(ids, headers = 1, firstVisible = 3))
        OpenFrom.opened = "不在这个分组里"
        assertFalse(OpenFrom.movedAbove(ids, headers = 0, firstVisible = 3))
    }

    @After
    fun resetMotion() {
        Effects.reduced = false
        Effects.systemNoMotion = false
    }

    private fun duration(spec: Any?): Int = (spec as TweenSpec<*>).durationMillis

    @Test
    fun exitsTakeSevenTenthsOfTheirEntrance() {
        // 去得快：离场用进场时长的七成、离场缓动。
        assertEquals(196, duration(Motion.exit<Float>(Motion.MEDIUM)))
        assertEquals(Motion.SHORT * 7 / 10, duration(Motion.exit<Float>()))
        assertEquals(Motion.Exit, (Motion.exit<Float>(Motion.MEDIUM) as TweenSpec<*>).easing)
        assertEquals(196, duration(Motion.listItemExit<Float>()))
        assertEquals(Motion.MEDIUM, duration(Motion.listItem<Float>()))
    }

    @Test
    fun nothingBounces() {
        // 不弹：按压、弹出来的小东西都是缓动，不是弹簧。按下 100，松开 180。
        assertEquals(Motion.PRESS, duration(Motion.press<Float>(down = true)))
        assertEquals(Motion.SHORT, duration(Motion.press<Float>(down = false)))
        assertEquals(Motion.SHORT, duration(Motion.pop<Float>()))
    }

    @Test
    fun coloursKeepAShortFadeWhenSystemAnimationsAreOff() {
        assertEquals(Motion.SHORT, duration(Motion.color<Color>()))
        Effects.systemNoMotion = true
        // 其余直接到位，颜色留 100 ms 的淡变免得闪眼。
        assertTrue(Motion.standard<Float>() is SnapSpec)
        assertNull(Motion.listItem<Float>())
        assertEquals(100, duration(Motion.color<Color>()))
        Effects.systemNoMotion = false
        // 墨水屏 / 省电：颜色也直接换，渐变在墨水屏上只会留残影。
        Effects.reduced = true
        assertTrue(Motion.color<Color>() is SnapSpec)
    }

    @Test
    fun theCoverTintIsUsedOnceForThatBook() {
        OpenFrom.set("b", Rect(0f, 0f, 100f, 140f), 1000f, 2000f)
        OpenFrom.coverTint = Color.Red
        assertNull("别的书不铺这本的封面色", OpenFrom.takeCoverTint("other"))
        OpenFrom.coverTint = Color.Red
        assertEquals(Color.Red, OpenFrom.takeCoverTint("b"))
        assertNull("取过一次就清掉，从别处回到阅读页不再铺", OpenFrom.takeCoverTint("b"))
    }
}
