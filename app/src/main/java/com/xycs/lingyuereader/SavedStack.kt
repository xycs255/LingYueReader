package com.xycs.lingyuereader

import org.json.JSONArray
import org.json.JSONObject

/**
 * 返回栈和首页标签的存档：进程被系统杀掉后，回到原来的页面（见 [AppViewModel] 里的 SavedStateHandle）。
 *
 * 只记每页是什么、看的是哪本书哪一章，不存正文，也不存读到哪（那在进度文件里）。打开时顺带做一次的事一律不记：
 * 让 AI 起草、打开就弹精简、打开就查规则、跳到哪一处亮一下——回来时再做一遍，轻则打断人，重则替作者再花一次 AI 的钱。
 * 阅读页因此从存着的进度读起，不回到当初跳去的地方。
 *
 * 带格式号；认不出的页跳过，整份读不懂就当没有，回到首页。
 */
object SavedStack {
    const val VERSION = 1

    /** 最多记几页（首页不算）：再深的从下面开始丢，返回时少几步，好过存档大到系统拒收。 */
    const val MAX_PAGES = 60
    /** 一页里一项文字最长多少（书源的地址、标题）；超过的那一页不记。 */
    const val MAX_TEXT = 2_000
    /** 整份最长多少字：系统给一个应用存状态的总数约 1 MB，这里只用零头。 */
    const val MAX_CHARS = 48_000

    /** 读出来的存档；[pages] 不含首页。 */
    data class Saved(val pages: List<NavPage> = emptyList(), val tab: HomeTab = HomeTab.Shelf)

    /** 存成文字。[screen] 决定一页存成什么：返回空就是这一页不记（内容只在内存里的）。 */
    fun write(pages: List<NavPage>, tab: HomeTab, screen: (Screen) -> Screen? = { it }): String {
        val list = pages.filter { it.screen != Screen.Shelf }
            .mapNotNull { p -> screen(p.screen)?.let(::encode)?.put("id", p.id) }
            .takeLast(MAX_PAGES)
            .toMutableList()
        fun text() = JSONObject().put("v", VERSION).put("tab", tab.name).put("pages", JSONArray(list)).toString()
        var out = text()
        while (out.length > MAX_CHARS && list.isNotEmpty()) {
            list.subList(0, (list.size + 1) / 2).clear()
            out = text()
        }
        return out
    }

    fun read(text: String?): Saved {
        if (text.isNullOrEmpty()) return Saved()
        return try {
            val o = JSONObject(text)
            if (o.getInt("v") != VERSION) return Saved()
            val tab = HomeTab.entries.firstOrNull { it.name == o.optString("tab") } ?: HomeTab.Shelf
            val list = o.getJSONArray("pages")
            Saved((0 until list.length()).mapNotNull { i -> runCatching { list.getJSONObject(i).let { p -> decode(p)?.let { NavPage(p.getLong("id"), it) } } }.getOrNull() }, tab)
        } catch (_: Exception) {
            Saved()
        }
    }

    private class Fields(val type: String, vararg val values: Pair<String, Any?>)

    /** 一页存成什么；空的不写。首页不用存，返回空。 */
    private fun encode(s: Screen): JSONObject? {
        val f = when (s) {
            Screen.Shelf, Screen.NewBook -> return null
            is Screen.Reader -> Fields("reader", "book" to s.bookId)
            is Screen.Search -> Fields("search", "book" to s.bookId, "query" to s.query.ifEmpty { null }, "wide" to s.wide.takeIf { it })
            is Screen.Detail -> Fields("detail", "book" to s.bookId)
            Screen.Dictionaries -> Fields("dictionaries")
            is Screen.DictSource -> Fields("dictSource", "source" to s.source)
            is Screen.Zdic -> Fields("zdic", "word" to s.word, "part" to s.part.ifEmpty { null })
            Screen.Ai -> Fields("ai")
            Screen.ReadAloudVoice -> Fields("voice")
            Screen.Catalogs -> Fields("catalogs")
            Screen.SourceSearch -> Fields("sourceSearch")
            Screen.SourceCheck -> Fields("sourceCheck")
            Screen.Bookstore -> Fields("bookstore")
            Screen.SourceImport -> Fields("sourceImport")
            is Screen.CatalogEdit -> Fields("catalogEdit", "catalog" to s.catalogId)
            is Screen.CatalogLogin -> Fields("catalogLogin", "catalog" to s.catalogId)
            is Screen.CatalogBrowse -> Fields("catalog", "catalog" to s.catalogId, "url" to s.url.ifEmpty { null }, "title" to s.title.ifEmpty { null })
            Screen.Theme -> Fields("theme")
            is Screen.BookRules -> Fields("bookRules", "book" to s.bookId)
            is Screen.Work -> Fields("work", "work" to s.workId)
            is Screen.Editor -> Fields("editor", "work" to s.workId, "chapter" to s.chapterId)
            is Screen.Review -> Fields("review", "work" to s.workId, "chapter" to s.chapterId)
            is Screen.WorkHistory -> Fields("history", "work" to s.workId, "chapter" to s.chapterId, "doc" to s.docId)
            is Screen.WorkAi -> Fields("workAi", "work" to s.workId)
            is Screen.WorkCraft -> Fields("craft", "work" to s.workId)
            is Screen.WorkPack -> Fields("pack", "work" to s.workId)
            is Screen.WorkLedger -> Fields("ledger", "work" to s.workId, "chapter" to s.chapterId, "promises" to s.promises.takeIf { it }, "tab" to s.tab)
            is Screen.PackDoc -> Fields("doc", "work" to s.workId, "doc" to s.docId)
            is Screen.WorkChanges -> Fields("changes", "work" to s.workId)
            is Screen.WorkRules -> Fields("rules", "work" to s.workId)
            is Screen.WorkAiLog -> Fields("aiLog", "work" to s.workId)
            is Screen.AiUsage -> Fields("usage", "work" to s.workId)
            is Screen.WorkStyleSamples -> Fields("samples", "work" to s.workId)
            is Screen.WorkFormatSettings -> Fields("formatSettings", "work" to s.workId)
            is Screen.WorkBanned -> Fields("banned", "work" to s.workId)
            is Screen.WorkLearned -> Fields("learned", "work" to s.workId)
            is Screen.WorkFormat -> Fields("format", "work" to s.workId)
            Screen.CrashLog -> Fields("crashLog")
        }
        if (f.values.any { (_, v) -> v is String && v.length > MAX_TEXT }) return null
        return JSONObject().put("type", f.type).also { o -> f.values.forEach { (k, v) -> if (v != null) o.put(k, v) } }
    }

    /** 认不出、缺了要紧的一项（哪本书、哪部作品）返回空。 */
    private fun decode(o: JSONObject): Screen? {
        fun text(key: String) = if (o.has(key)) o.getString(key) else null
        fun book() = o.getString("book")
        fun work() = o.getString("work")
        return when (o.getString("type")) {
            "reader" -> Screen.Reader(book())
            "search" -> Screen.Search(text("book"), text("query").orEmpty(), o.optBoolean("wide"))
            "detail" -> Screen.Detail(book())
            "dictionaries" -> Screen.Dictionaries
            "dictSource" -> Screen.DictSource(o.getString("source"))
            "zdic" -> Screen.Zdic(o.getString("word"), text("part").orEmpty())
            "ai" -> Screen.Ai
            "voice" -> Screen.ReadAloudVoice
            "catalogs" -> Screen.Catalogs
            "sourceSearch" -> Screen.SourceSearch
            "sourceCheck" -> Screen.SourceCheck
            "bookstore" -> Screen.Bookstore
            "sourceImport" -> Screen.SourceImport
            "catalogEdit" -> Screen.CatalogEdit(text("catalog"))
            "catalogLogin" -> Screen.CatalogLogin(o.getString("catalog"))
            "catalog" -> Screen.CatalogBrowse(o.getString("catalog"), text("url").orEmpty(), text("title").orEmpty())
            "theme" -> Screen.Theme
            "bookRules" -> Screen.BookRules(book())
            "work" -> Screen.Work(work())
            "editor" -> Screen.Editor(work(), o.getString("chapter"))
            "review" -> Screen.Review(work(), text("chapter"))
            "history" -> Screen.WorkHistory(work(), o.getString("chapter"), text("doc"))
            "workAi" -> Screen.WorkAi(work())
            "craft" -> Screen.WorkCraft(work())
            "pack" -> Screen.WorkPack(work())
            "ledger" -> Screen.WorkLedger(work(), text("chapter"), o.optBoolean("promises"), text("tab"))
            "doc" -> Screen.PackDoc(work(), o.getString("doc"))
            "changes" -> Screen.WorkChanges(work())
            "rules" -> Screen.WorkRules(work())
            "aiLog" -> Screen.WorkAiLog(work())
            "usage" -> Screen.AiUsage(text("work"))
            "samples" -> Screen.WorkStyleSamples(work())
            "formatSettings" -> Screen.WorkFormatSettings(work())
            "banned" -> Screen.WorkBanned(work())
            "learned" -> Screen.WorkLearned(work())
            "format" -> Screen.WorkFormat(work())
            "crashLog" -> Screen.CrashLog
            else -> null
        }
    }
}
