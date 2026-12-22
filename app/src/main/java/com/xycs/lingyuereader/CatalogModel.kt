package com.xycs.lingyuereader

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.RemoteClient
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.InputStream

/** 书源（OPDS、WebDAV）：设了哪些、一页页翻、封面、下载。[importBooks] 把下载的文件当本地导入收进书架（见 [ImportModel.importBooks]）。 */
class CatalogModel(
    private val scope: CoroutineScope,
    /** 解封面用的线程。 */
    private val worker: CoroutineDispatcher,
    private val store: CatalogStore,
    private val registry: TaskRegistry,
    private val importBooks: (List<Library.Picked>, String?) -> Job?,
    private val message: (String?) -> Unit,
) {
    private val _list = MutableStateFlow(store.load())
    val list: StateFlow<List<Catalog>> = _list.asStateFlow()
    private val remote = RemoteClient { _list.value }

    /** 这次打开应用以来看过的页：返回上一层时不用重新加载。 */
    private val pages = object : LinkedHashMap<String, RemotePage>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RemotePage>?) = size > 40
    }
    private val covers = LruCache<String, ImageBitmap>(80)

    /** 正在从书源下载的文件地址。 */
    val downloading: StateFlow<String?> = registry.view { list -> list.firstOrNull { it.kind == TaskKind.DOWNLOAD }?.key }

    fun save(c: Catalog) {
        val list = _list.value
        val next = if (list.any { it.id == c.id }) list.map { if (it.id == c.id) c else it } else list + c
        _list.value = next
        store.save(next)
        synchronized(pages) { pages.keys.removeAll { it.startsWith(c.id + "|") } }
    }

    fun remove(id: String) {
        val next = _list.value.filterNot { it.id == id }
        _list.value = next
        store.save(next)
    }

    /** 打开书源里的一个文件（下载和本地导入走同一条路，见 [Library.remote]）。 */
    fun open(url: String): InputStream = remote.open(url)

    /** “测试连接”：打开首页，回来就说明地址和账号都对。 */
    suspend fun test(c: Catalog): String {
        val probe = RemoteClient { _list.value.filterNot { it.id == c.id } + c }
        val page = probe.page(c, c.url.trim())
        val books = page.items.count { it is RemoteItem.Book }
        val folders = page.items.size - books
        return "连接正常：「${page.title}」里有 " + listOfNotNull(
            folders.takeIf { it > 0 }?.let { "$it 个${if (c.kind == CatalogKind.OPDS) "分类" else "文件夹"}" },
            books.takeIf { it > 0 }?.let { "$it 本书" },
        ).joinToString("、").ifEmpty { "0 项" }
    }

    /** 已经看过的页（没有时为空）。 */
    fun cachedPage(catalogId: String, url: String): RemotePage? = synchronized(pages) { pages["$catalogId|$url"] }

    /** 打开书源的一页；[fresh] 时不用缓存。 */
    suspend fun page(catalog: Catalog, url: String, fresh: Boolean = false): RemotePage {
        val key = "${catalog.id}|$url"
        if (!fresh) cachedPage(catalog.id, url)?.let { return it }
        return remote.page(catalog, url).also { synchronized(pages) { pages[key] = it } }
    }

    /** OPDS 分页：取下一页，接在后面。 */
    suspend fun more(catalog: Catalog, url: String, page: RemotePage): RemotePage {
        val next = page.next ?: return page
        val more = remote.page(catalog, next)
        val seen = page.items.mapTo(HashSet()) { it.key }
        return page.copy(items = page.items + more.items.filter { seen.add(it.key) }, next = more.next).also { synchronized(pages) { pages["${catalog.id}|$url"] = it } }
    }

    suspend fun search(page: RemotePage, query: String): RemotePage = remote.search(page, query)

    /** 封面缩略图；取不到时为空。 */
    suspend fun cover(url: String): ImageBitmap? {
        covers.get(url)?.let { return it }
        val bytes = runCatching { remote.image(url) }.getOrNull() ?: return null
        val bitmap = withContext(worker) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val width = bounds.outWidth
                val height = bounds.outHeight
                if (width <= 0 || height <= 0 || width > 32_768 || height > 32_768 || width.toLong() * height > 128_000_000L) return@runCatching null
                var sample = 1
                while (width / sample > 512 || height / sample > 512) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        } ?: return null
        return bitmap.asImageBitmap().also { covers.put(url, it) }
    }

    /** 下载书源里的一本书，走和本地导入一样的流程加入书架。 */
    fun download(file: RemoteFile, title: String?) {
        registry.blocker(TaskKind.DOWNLOAD)?.let { other ->
            message("正在${other.kind.label}，稍后再下载")
            return
        }
        registry.launch(scope, TaskKind.DOWNLOAD, title ?: file.name, key = file.url) {
            importBooks(listOf(Library.Picked(Uri.parse(file.url), file.name)), title)?.join()
        }
    }
}
