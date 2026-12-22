package com.xycs.lingyuereader.remote.web

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 把取下来的章节拼成一份 EPUB。内容一样时逐字节一样（时间写死），书架“刷新”才看得出有没有新章节。 */
internal object WebEpub {
    fun write(target: File, title: String, author: String?, intro: String, chapters: List<Pair<String, File?>>, uid: String) {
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
                val lines = file?.readLines() ?: listOf("（这一章没有取到正文。过些时候在书架上长按这本书，选“刷新”再试。）")
                // 有的网站在正文开头又写一遍章名：不重复显示。
                val body = if (lines.size > 1 && lines.first().filterNot(Char::isWhitespace) == name.filterNot(Char::isWhitespace)) lines.drop(1) else lines
                add("c$i.xhtml", html(name, "<h1>${esc(name)}</h1>" + body.joinToString("") { "<p>${esc(it)}</p>" }))
            }
        }
        target.delete()
        check(part.renameTo(target)) { "存不下这本书：检查手机剩余空间" }
    }

    private fun html(title: String, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${esc(title)}</title></head><body>$body</body></html>"""

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
