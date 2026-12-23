package com.xycs.lingyuereader.dict

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.testing.PackFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 一本导入的词典读坏了，只跳过它：内置词典和别的词典照常给出结果。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DictionaryLookupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun oneBrokenImportedDictionaryDoesNotEmptyTheWholeLookup() {
        File(context.filesDir, "dicts").deleteRecursively()
        val dicts = Dictionaries(context)
        val picked = listOf("v2_zlib_utf8.mdx", "v1_lzo_utf8.mdx").map { name ->
            val f = File(context.cacheDir, name)
            File("src/test/resources/mdict/$name").copyTo(f, overwrite = true)
            Library.Picked(Uri.fromFile(f), name)
        }
        picked.forEach { p -> assertEquals(1, dicts.import(listOf(p)) { File(it.uri.path!!).inputStream() }.added.size) }
        val before = dicts.lookup("银行")
        assertEquals(2, before.imported.size)
        assertTrue(before.words.isNotEmpty())

        // 第一本的正文文件没了（读出错）：查词不能整个失败。
        val broken = dicts.settings().dicts.first()
        assertTrue(File(File(context.filesDir, "dicts/${broken.id}"), broken.mdx).delete())
        val after = dicts.lookup("银行")
        assertTrue("内置词典的结果还在", after.words.isNotEmpty())
        assertEquals(listOf(dicts.settings().dicts[1].id), after.imported.map { it.first.id })
        assertTrue(dicts.isWord("银行"))
    }

    private fun fresh(): Dictionaries {
        listOf("dicts", "dict-packs").forEach { File(context.filesDir, it).deleteRecursively() }
        PackFixture.installBoth(File(context.filesDir, "dict-packs"))
        return Dictionaries(context)
    }

    private fun Dictionaries.importFixture() {
        val f = File(context.cacheDir, "v2_zlib_utf8.mdx")
        File("src/test/resources/mdict/v2_zlib_utf8.mdx").copyTo(f, overwrite = true)
        assertEquals(1, import(listOf(Library.Picked(Uri.fromFile(f), f.name))) { File(it.uri.path!!).inputStream() }.added.size)
    }

    @Test
    fun downloadedAndImportedDictionariesShareOneOrder() {
        val dicts = fresh()
        dicts.importFixture()
        val mine = dicts.settings().dicts.single().id
        fun order() = dicts.settings().ordered(dicts.installedPacks())
        assertEquals("下载的在前", listOf("wikt", "moe", mine), order())
        dicts.move(mine, up = true)
        dicts.move(mine, up = true)
        dicts.move("moe", up = true)
        assertEquals(listOf(mine, "moe", "wikt"), order())

        assertEquals(listOf("moe", "wikt"), dicts.lookup("踌躇").found.map { (it as Found.Pack).pack.id })
        assertEquals("chóu chú", dicts.lookup("踌躇").pinyin)
        dicts.setEnabled("moe", false)
        assertEquals(listOf("wikt"), dicts.lookup("踌躇").found.map { (it as Found.Pack).pack.id })
        assertTrue("关了就没有", dicts.lookup("颔首").found.isEmpty())
        dicts.setEnabled("moe", true)

        // 删了再装：回到原来排的位置；没排过的新的一本接在下载的后面。
        dicts.remove("moe")
        assertEquals(listOf(mine, "wikt"), order())
        PackFixture.install(File(context.filesDir, "dict-packs"), DictPacks.MOE, PackFixture.MOE)
        assertEquals(listOf(mine, "moe", "wikt"), order())
        assertEquals(listOf("a", "b", "wikt", "moe"), DictSettings(order = listOf("a", "b", "wikt"), dicts = listOf("a", "b").map { DictInfo(it, it, "", emptyList(), emptyList(), 0, true) }).ordered(listOf("wikt", "moe")))
    }

    @Test
    fun turningEnglishOffStillPicksWordsAndReadings() {
        val dicts = fresh()
        dicts.setEnglish(false)
        val r = dicts.lookup("银行")
        assertTrue(r.words.isEmpty())
        assertEquals("yín háng", r.pinyin)
        assertTrue(dicts.isWord("银行"))
        assertTrue(r.chars.isNotEmpty())
        dicts.setChars(false)
        assertTrue(dicts.lookup("银行").chars.isEmpty())
        val made = dicts.lookup("元婴")
        assertTrue(made.missing)
        dicts.setChars(true)
        assertEquals("词典里没有的，按字拼", "yuán yīng", dicts.lookup("元婴").pinyin)
    }

    @Test
    fun settingsSurviveSavingAndOldOnesAreRead() {
        val s = DictSettings(chars = false, english = true, packsOff = setOf("moe"), order = listOf("moe", "wikt"), follow = FollowSettings(true, setOf("ai")), offer = false)
        assertEquals(s, Dictionaries.decode(Dictionaries.encode(s).decodeToString()))
        val old = Dictionaries.decode("""{"builtin":false,"dicts":[]}""")
        assertEquals(false to false, old.chars to old.english)
        assertEquals("旧设置里没有的：不自动问", FollowSettings(), old.follow)
        // 恢复旧备份：里面没有的几项保持本机现在的。
        val kept = Dictionaries.decode("""{"builtin":true,"dicts":[]}""", missing = s)
        assertEquals(Triple(s.packsOff, s.follow, s.offer), Triple(kept.packsOff, kept.follow, kept.offer))
    }

    /** 恢复一份没排过先后的备份：本机排好的先后、关掉的词典留着。 */
    @Test
    fun restoringAnOldBackupKeepsTheOrderOnThisPhone() {
        val dicts = fresh()
        dicts.importFixture()
        val mine = dicts.settings().dicts.single().id
        repeat(2) { dicts.move(mine, up = true) }
        dicts.setEnabled("wikt", false)
        val old = Dictionaries.decode("""{"builtin":true,"dicts":[]}""", missing = dicts.settings())
        dicts.install(old) { error("没有要装的") }
        assertEquals(listOf(mine, "wikt", "moe"), dicts.settings().ordered(dicts.installedPacks()))
        assertEquals(setOf("wikt"), dicts.settings().packsOff)

        // 备份里带着这本导入的、没排过先后：也不能把它顶到本机排好的下载词典上面。
        dicts.move(mine, up = false)
        val now = dicts.settings().ordered(dicts.installedPacks())
        assertEquals(listOf("wikt", mine, "moe"), now)
        val same = dicts.settings().dicts.single()
        val dir = java.io.File(context.cacheDir, "old-backup").apply { deleteRecursively(); mkdirs() }
        (listOf(same.mdx) + same.mdds + same.loose).forEach { dicts.file(same, it).copyTo(java.io.File(dir, it)) }
        dicts.install(old.copy(dicts = listOf(same))) { dir }
        assertEquals(now, dicts.settings().ordered(dicts.installedPacks()))
    }
}
