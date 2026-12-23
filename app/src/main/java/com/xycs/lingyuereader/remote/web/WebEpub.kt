package com.xycs.lingyuereader.remote.web

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 把取下来的章节拼成一份 EPUB。内容一样时逐字节一样（时间写死），书架“刷新”才看得出有没有新章节。
 * 边看边取的只有目录（带着 [WebOutline]），每章一句说明，正文另外放（见 [OnlineBook]）。
 * 前 clean 章是从书架上那本抄来的，一个字也不再动。
 */
internal object WebEpub {
    fun write(target: File, title: String, author: String?, intro: String, chapters: List<Pair<String, File?>>, uid: String, outline: WebOutline? = null, clean: Int = 0) {
        val part = File(target.path + ".part")
        ZipOutputStream(part.outputStream().buffered()).use { zip ->
            fun add(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name).apply { time = 315_619_200_000L })
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            val ids = chapters.indices
            add("mimetype", "application/epub+zip")
            add("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            add(
                "book.opf",
                """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">$uid</dc:identifier><dc:title>${esc(title)}</dc:title><dc:language>zh-CN</dc:language>""" +
                    author?.let { "<dc:creator>${esc(it)}</dc:creator>" }.orEmpty() +
                    (if (intro.isEmpty()) "" else "<dc:description>${esc(intro)}</dc:description>") +
                    """</metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" +
                    ids.joinToString("") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" } +
                    "</manifest><spine>" + ids.joinToString("") { """<itemref idref="c$it"/>""" } + "</spine></package>",
            )
            add("nav.xhtml", html("目录", """<nav xmlns:epub="http://www.idpf.org/2007/ops" epub:type="toc"><ol>""" + chapters.withIndex().joinToString("") { (i, c) -> """<li><a href="c$i.xhtml">${esc(c.first)}</a></li>""" } + "</ol></nav>"))
            chapters.forEachIndexed { i, (name, file) ->
                val lines = file?.readLines()?.let { if (i < clean) it else body(name, it) } ?: listOf(if (outline != null) PENDING else MISSING)
                add("c$i.xhtml", html(name, "<h1>${esc(name)}</h1>" + lines.joinToString("") { "<p>${esc(it)}</p>" }))
            }
            if (outline != null) add(WebOutline.ENTRY, outline.toJson())
        }
        target.delete()
        check(part.renameTo(target)) { "存不下这本书：检查手机剩余空间" }
    }

    /** [write] 写的整本书里各章的章名，按次序。 */
    fun names(epub: File): List<String> = ZipFile(epub).use { zip -> names(zip) }

    private fun names(zip: ZipFile): List<String> =
        text(zip, "nav.xhtml")?.let { nav -> NAV_ITEM.findAll(nav).map { unesc(it.groupValues[1]) }.toList() }.orEmpty()

    /** [write] 写的整本书里各章的章名和正文；那时没取到的为空。 */
    fun chapters(epub: File): List<Pair<String, List<String>?>> = ZipFile(epub).use { zip ->
        names(zip).mapIndexed { i, name ->
            name to text(zip, "c$i.xhtml")?.let { page -> LINE.findAll(page).map { unesc(it.groupValues[1]) }.toList() }?.takeIf { it.isNotEmpty() && it != listOf(MISSING) }
        }
    }

    private fun text(zip: ZipFile, name: String): String? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes().decodeToString() } }

    private val NAV_ITEM = Regex("""<li><a href="c\d+\.xhtml">(.*?)</a></li>""", RegexOption.DOT_MATCHES_ALL)
    private val LINE = Regex("<p>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)

    /** 平常看不到：打开时没取来的章换成更短的一句（[OnlineBook.over]）；从备份恢复的书没有来源，才读到这里。 */
    private const val PENDING = "这一章还没取来。从备份恢复的书，请到原来的书源里找到它，再点一次“开始读”，进度和批注都还在。"
    private const val MISSING = "（这一章没有取到正文。过些时候在书架上长按这本书，在详情里选“从原文件刷新”再试。）"

    /** 有的网站在正文开头又写一遍章名：不重复显示。 */
    fun body(name: String, lines: List<String>): List<String> =
        if (lines.size > 1 && lines.first().filterNot(Char::isWhitespace) == name.filterNot(Char::isWhitespace)) lines.drop(1) else lines

    private fun html(title: String, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${esc(title)}</title></head><body>$body</body></html>"""

    private fun unesc(s: String) = s.replace("&quot;", "\"").replace("&gt;", ">").replace("&lt;", "<").replace("&amp;", "&")

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
