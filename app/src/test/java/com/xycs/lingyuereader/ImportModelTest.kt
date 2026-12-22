package com.xycs.lingyuereader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ImportModelTest {
    private val bench = ModelBench()
    private val imports = ImportModel(
        bench.app, bench.scope, bench.io, bench.clock, bench.library, bench.registry, bench.shelf, bench.jumps, bench.message,
    )

    private fun book(name: String, body: String = "$name 的正文。"): Uri = bench.file(name, "第一章 起\n　　$body\n")

    @Test
    fun oneFileIsImportedRightAwayAndSeveralAskFirst() {
        imports.pick(listOf(book("甲.txt"), Uri.fromFile(java.io.File("/tmp/封面.psd"))))
        assertEquals(listOf("甲"), bench.shelf.books.value.map { it.title })
        // 不支持的文件先说一声，做完的那句里再带上，免得被盖掉。
        assertEquals(listOf("暂不支持：封面.psd", "已加入 1 本书；暂不支持：封面.psd"), bench.said)

        imports.pick(listOf(book("乙.txt"), book("丙.txt")))
        assertEquals(2, imports.pending.value!!.size)
        assertEquals(1, bench.shelf.books.value.size)
        imports.importBooks(imports.pending.value!!, merge = true, title = "合集")
        assertNull(imports.pending.value)
        assertEquals(setOf("甲", "合集"), bench.shelf.books.value.map { it.title }.toSet())
    }

    @Test
    fun filesChosenWhileSomethingElseRunsAreNamedNotSilentlyDropped() {
        val backup = CompletableDeferred<Unit>()
        bench.registry.launch(bench.scope, TaskKind.BACKUP) { backup.await() }
        assertNull(imports.importBooks(bench.library.describe(listOf(book("甲.txt"))), merge = false, title = null))
        assertEquals(listOf("正在备份，完成后请再导入：甲.txt"), bench.said)
        backup.complete(Unit)
        imports.importBooks(bench.library.describe(listOf(book("甲.txt"))), merge = false, title = null)
        assertEquals("已加入 1 本书", bench.said.last())
    }

    @Test
    fun openingAFileFromAnotherAppReusesTheBookAlreadyOnTheShelf() {
        val uri = book("甲.txt")
        imports.openExternal(listOf(uri))
        val first = bench.shelf.books.value.single()
        assertEquals(listOf("回到首页再打开 书 ${first.id}"), bench.jumps.went)
        assertEquals(emptyList<String>(), bench.said)

        // 原文件后来改过：还是打开书架上那本，说一声怎么更新。
        book("甲.txt", "作者改了正文。")
        imports.openExternal(listOf(uri))
        assertEquals(first.id, bench.shelf.books.value.single().id)
        assertEquals(2, bench.jumps.went.size)
        assertEquals("原文件有改动，打开的是书架上的版本；要更新可在书籍详情里选“从原文件刷新”", bench.said.single())
    }

    @Test
    fun aReaderWhoWentElsewhereIsNotPulledIntoTheBook() {
        val from = bench.jumps.here
        bench.jumps.leave()
        imports.openExternal(listOf(book("甲.txt")), from)
        assertEquals(emptyList<String>(), bench.jumps.went)
        assertEquals(listOf("《甲》已在书架上"), bench.said)

        // 一次来了几个：不切页，对话框等他回书架再看。
        imports.openExternal(listOf(book("乙.txt"), book("丙.txt")), from)
        assertEquals(emptyList<String>(), bench.jumps.went)
        assertEquals(2, imports.pending.value!!.size)
        assertEquals("收到 2 个文件：回到书架，选怎么导入", bench.said.last())
    }

    @Test
    fun sharedTextBecomesABookOnlyWhenLongEnough() {
        imports.openSharedText("只有一句话。", null)
        assertEquals(listOf("灵阅只能打开书的文件；这段文字太短，没有存成书"), bench.said)
        assertEquals(0, bench.shelf.books.value.size)

        imports.openSharedText("第一行当标题\n" + "沈默撑着船，船头挂着一盏灯。\n".repeat(30), "渡灯/上：夜航")
        assertEquals("主题里不能进文件名的字换成空格", "渡灯 上：夜航", bench.shelf.books.value.single().title)
        assertEquals(1, bench.jumps.went.size)
    }
}
