package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.testing.Inline
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 单独测 AppViewModel 里的一块（[ShelfModel]、[ImportModel] 这些）用的台子：真的书库，协程就地跑完（[Inline]），
 * 提示和“别处要跟着做的事”都记下来。
 */
class ModelBench(val io: CoroutineDispatcher = Inline) {
    val app: Application = ApplicationProvider.getApplicationContext()
    init {
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
    }

    val scope = CoroutineScope(SupervisorJob() + Inline)
    val library = Library(app)
    val prefs = Prefs(app)
    val registry = TaskRegistry()
    val clock = AppClock()

    /** 提示过的话，按先后。 */
    val said: MutableList<String> = CopyOnWriteArrayList()
    val message: (String?) -> Unit = { text -> if (text != null) said += text }

    /** 书变了以后别处要做的事，按先后。 */
    val changes = mutableListOf<String>()
    private val bookChanges = object : BookChanges {
        override fun contentChanged(id: String) { changes += "正文变了 $id" }
        override fun removing(id: String) { changes += "要移除 $id" }
        override fun removed(id: String) { changes += "移除了 $id" }
    }

    val writes = WriteQueue(scope, io, message)
    val shelf by lazy { ShelfModel(scope, io, library, prefs, registry, writes, bookChanges, message) }
    val jumps = Jumps()

    fun file(name: String, text: String): Uri =
        Uri.fromFile(File(app.cacheDir, "bench/$name").apply { parentFile!!.mkdirs(); writeText(text) })

    fun add(name: String, text: String): BookEntry = library.add(library.describe(listOf(file(name, text))), null)

    /** 只有栈底和它上面一页的导航；[leave] 表示读者去了别的页。 */
    class Jumps(override var top: Screen = Screen.Shelf) : PageJumps {
        override var here = 1L
        val went = mutableListOf<String>()

        fun leave() {
            here++
        }

        override fun isHere(page: Long?) = page == null || page == here

        private fun name(screen: Screen) = if (screen is Screen.Reader) "书 ${screen.bookId}" else screen.toString()

        private fun go(page: Long?, what: String): Boolean = isHere(page).also { if (it) went += what }

        override fun openFrom(page: Long?, screen: Screen, otherwise: String?) = go(page, "打开 ${name(screen)}")
        override fun backFrom(page: Long?, otherwise: String?) = go(page, "返回")
        override fun restartFrom(page: Long?, screen: Screen?) = go(page, "回到首页" + if (screen == null) "" else "再打开 ${name(screen)}")
        override fun selectTab(tab: HomeTab) { went += "首页 $tab" }
    }
}
