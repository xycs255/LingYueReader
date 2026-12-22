package com.xycs.lingyuereader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 界面只用自己的公用组件（docs/ui.md）：库里的按钮、进度条、小标题和字号不是纸本的样子，界面代码里不许再出现。
 * 要按钮用 [OutlineButton]、[PrimaryButton]、[PillButton]、[TextAction]，进度用 [BusyLine]、[FillBar]，字号用 [TypeScale]。
 */
class UiPartsRatchetTest {
    private val banned = Regex("""\bmiuix\.kmp\.basic\.(?:TextButton|Button|LinearProgressIndicator|SmallTitle)\b|\bMiuixTheme\.textStyles\b""")

    @Test
    fun uiCodeUsesItsOwnParts() {
        val cwd = File(requireNotNull(System.getProperty("user.dir")))
        val root = File(if (cwd.name == "app") cwd else File(cwd, "app"), "src/main/java/com/xycs/lingyuereader/ui")
        val files = root.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("找不到界面源码：$root", files.size > 50)
        val hits = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (banned.containsMatchIn(line)) "${f.name}:${i + 1} ${line.trim()}" else null }
        }
        assertEquals("换成公用组件", emptyList<String>(), hits)
    }
}
