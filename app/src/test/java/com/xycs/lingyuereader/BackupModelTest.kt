package com.xycs.lingyuereader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.AutoBackup
import com.xycs.lingyuereader.data.BackupService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class BackupModelTest {
    private val bench = ModelBench()
    private val steps = mutableListOf<String>()
    private var failRestored = false
    private val backups = BackupModel(
        bench.app, bench.scope, bench.io, bench.registry, AutoBackup(bench.app),
        service = {
            BackupService(
                bench.library.backupRoom, bench.library.archive, emptyList(),
                settings = bench.prefs::exportJson, applySettings = { steps += "写设置"; bench.prefs.importJson(it) }, now = bench.clock::now,
            )
        },
        object : RestoreSteps {
            override fun starting() { steps += "开始" }
            override suspend fun restored() {
                steps += "重读"
                if (failRestored) error("设置读不出")
            }
            override suspend fun finish() { steps += "收尾"; bench.shelf.load() }
        },
        bench.message,
    )
    private val zip = File(bench.app.cacheDir, "bench.zip").apply { delete() }

    private fun backedUpThenRemoved() {
        val a = bench.add("甲.txt", "第一章 起\n　　甲书正文。\n")
        backups.backup(Uri.fromFile(zip))
        assertEquals(listOf("已备份 1 本书"), bench.said)
        bench.library.remove(a.id)
    }

    @Test
    fun aBackupComesBackAndTheOthersFollowInOrder() {
        backedUpThenRemoved()
        backups.restore(Uri.fromFile(zip))
        assertEquals(listOf("开始", "写设置", "重读", "收尾"), steps)
        assertEquals("已恢复 1 本书", bench.said.last())
        assertEquals(listOf("甲"), bench.shelf.books.value.map { it.title })
        assertFalse(bench.registry.busy.value)
    }

    @Test
    fun aFileThatIsNoBackupChangesNothingButStillTidiesUp() {
        val a = bench.add("甲.txt", "第一章 起\n　　甲书正文。\n")
        backups.restore(bench.file("不是备份.zip", "随便写的"))
        assertEquals(listOf("开始", "收尾"), steps)
        assertTrue(bench.said.single(), bench.said.single().startsWith("恢复失败："))
        assertEquals(listOf(a.id), bench.shelf.books.value.map { it.id })
    }

    @Test
    fun aFailureAfterTheBooksAreBackSaysTheBooksMadeIt() {
        backedUpThenRemoved()
        failRestored = true
        backups.restore(Uri.fromFile(zip))
        assertEquals("已恢复 1 本书，但附加数据恢复失败：设置读不出", bench.said.last())
        assertEquals(listOf("甲"), bench.shelf.books.value.map { it.title })
    }

    @Test
    fun automaticBackupStaysQuietUntilAFolderIsChosen() {
        backups.maybeAuto()
        assertEquals(emptyList<String>(), bench.said)
        assertEquals(null, backups.auto.value.folder)
    }
}
