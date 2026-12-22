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
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import com.xycs.lingyuereader.remote.web.LoginCookies
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebSource
import com.xycs.lingyuereader.remote.web.siteOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/** 书架上边看边取的书；[OnlineModel] 给 [CatalogModel] 用的那一面。 */
interface WebShelf {
    /** 来源是 [url] 的那本正边看边取时，取过的章节放在哪；不在书架上、已经是整本的为空。要读盘。 */
    fun keep(url: String): File?

    /** 整本取好了：把书架上那本换成整本的。 */
    suspend fun complete(url: String): Job?
}

/** 书源（OPDS、WebDAV、网页书源）：设了哪些、一页页翻、封面、下载。[importBooks] 把下载的文件当本地导入收进书架（见 [ImportModel.importBooks]）。 */
class CatalogModel(
    private val scope: CoroutineScope,
    /** 解封面用的线程。 */
    private val worker: CoroutineDispatcher,
    private val store: CatalogStore,
    private val web: WebClient,
    private val registry: TaskRegistry,
    private val importBooks: (List<Library.Picked>, String?) -> Job?,
    private val online: WebShelf,
    private val logins: LoginCookies,
    private val now: () -> Long,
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

    /** 正在下载的网页书源的书取好几章、共几章；还没读出目录、或下载的是整份文件时为空。 */
    private val _chapters = MutableStateFlow<Pair<Int, Int>?>(null)
    val chapters: StateFlow<Pair<Int, Int>?> = _chapters.asStateFlow()

    /** 导入网页书源：从一段 JSON 里认出来的，[picked] 是要添加的那些。没有正在导入的为空。 */
    data class WebImport(val found: List<WebSource.Found>, val picked: Set<Int>)

    private val _webImport = MutableStateFlow<WebImport?>(null)
    val webImport: StateFlow<WebImport?> = _webImport.asStateFlow()
    private val _webAgreed = MutableStateFlow(store.webAgreed)
    val webAgreed: StateFlow<Boolean> = _webAgreed.asStateFlow()

    fun agreeWeb(agreed: Boolean) {
        store.webAgreed = agreed
        _webAgreed.value = agreed
    }

    /** 认一段书源 JSON（粘贴的，或文件里的）。只有几个时先都勾上，一大包时一个都不勾，让读者自己挑。 */
    fun readWeb(text: suspend () -> String) {
        scope.launch {
            try {
                val found = withContext(worker) { WebSource.read(text()) }.take(MAX_WEB_FOUND)
                val usable = found.indices.filter { found[it].problem == null }
                _webImport.value = WebImport(found, if (usable.size <= 3) usable.toSet() else emptySet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(e.message ?: "读不出书源")
            }
        }
    }

    fun pickWeb(index: Int) = _webImport.update { it?.copy(picked = if (index in it.picked) it.picked - index else it.picked + index) }

    /** 添加勾上的网页书源，返回加上了没有；同一个网站已经有的换成新的规则。 */
    fun addWeb(): Boolean {
        val import = _webImport.value ?: return false
        if (!_webAgreed.value || import.picked.isEmpty()) return false
        var list = _list.value
        import.picked.sorted().map { import.found[it] }.forEach { f ->
            val old = list.firstOrNull { it.kind == CatalogKind.WEB && it.url == f.url && it.name == f.name }
            list = if (old != null) list.map { if (it.id == old.id) it.copy(rules = f.rules, health = null) else it }
            else list + Catalog(kind = CatalogKind.WEB, name = f.name, url = f.url, rules = f.rules)
        }
        if (list.count { it.kind == CatalogKind.WEB } > MAX_WEB) {
            message("网页书源最多放 $MAX_WEB 个，先删掉不用的")
            return false
        }
        _list.value = list
        store.save(list)
        synchronized(pages) { pages.clear() }
        message("已添加 ${import.picked.size} 个书源")
        _webImport.value = null
        return true
    }

    /** 下载整本时，一个网站同时取几章。 */
    private val _threads = MutableStateFlow(store.threads)
    val threads: StateFlow<Int> = _threads.asStateFlow()

    fun setThreads(count: Int) {
        store.threads = count
        _threads.value = count
    }

    /** 能一起搜的：网页书源，规则里写了怎么搜索。 */
    fun searchable(list: List<Catalog>): List<Catalog> = list.filter { it.kind == CatalogKind.WEB && runCatching { WebSource(JSONObject(it.rules)).canSearch }.getOrDefault(false) }

    /** 在读者导入的书源里一起搜；书源体检。 */
    val searching = SourceSearchModel(scope, web::search)
    val checking = SourceCheckModel(scope, web::check, keep = { found -> change(found.keys) { it.copy(health = found[it.id]) } }, message)

    /** 一起搜时搜不搜这几个书源。 */
    fun skip(ids: Set<String>, skipped: Boolean) = change(ids) { it.copy(skipped = skipped) }

    private fun change(ids: Set<String>, change: (Catalog) -> Catalog) {
        _list.value = _list.value.map { if (it.id in ids) change(it) else it }
        store.save(_list.value)
    }

    /** 从哪一页登录这个网页书源的网站。 */
    fun loginPage(catalog: Catalog): String = runCatching { WebSource(JSONObject(catalog.rules)).loginPage }.getOrDefault(catalog.url)

    /** 读者在网页上登录好了：记下是哪家网站，以后这个书源的请求带上登录状态。返回记上了没有。 */
    fun loggedIn(id: String): Boolean {
        val catalog = _list.value.firstOrNull { it.id == id } ?: return false
        val url = catalog.url.toHttpUrlOrNull()
        if (url == null || listOf(url.toString(), loginPage(catalog)).all { logins.read(it).isEmpty() }) {
            message("还没有登录状态：先在网页里登录，再点“完成”")
            return false
        }
        save(catalog.copy(loginSite = siteOf(url), loginAt = now() / 1_000 * 1_000)) // 有的手机文件时间只记到秒
        message("登录状态已记下")
        return true
    }

    fun logout(id: String) {
        val catalog = _list.value.firstOrNull { it.id == id } ?: return
        save(catalog.copy(loginSite = "", loginAt = 0L))
        forgetLogin(catalog)
        message("已退出登录")
    }

    /** 登录到一半离开：网页留下的东西不留着。 */
    fun loginAbandoned() {
        if (_list.value.none { it.loginSite.isNotEmpty() }) logins.clear()
    }

    /** [catalog] 不再用它的登录状态了；同一家网站还有别的书源登录着就留着。 */
    private fun forgetLogin(catalog: Catalog) {
        val left = _list.value.filter { it.loginSite.isNotEmpty() }
        if (left.isEmpty()) logins.clear()
        else if (left.none { it.loginSite == catalog.loginSite }) listOf(catalog.url, loginPage(catalog)).distinct().forEach(logins::forget)
    }

    fun save(c: Catalog) {
        val list = _list.value
        val next = if (list.any { it.id == c.id }) list.map { if (it.id == c.id) c else it } else list + c
        _list.value = next
        store.save(next)
        synchronized(pages) { pages.keys.removeAll { it.startsWith(c.id + "|") } }
    }

    fun remove(id: String) {
        if (_list.value.any { it.id == id && it.kind == CatalogKind.WEB }) scope.launch { withContext(worker) { web.forget(id) } }
        val gone = _list.value.firstOrNull { it.id == id }
        val next = _list.value.filterNot { it.id == id }
        _list.value = next
        store.save(next)
        if (gone?.loginSite?.isNotEmpty() == true) forgetLogin(gone)
    }

    /** 打开书源里的一个文件（下载和本地导入走同一条路，见 [Library.remote]）。 */
    fun open(url: String): InputStream = if (url.startsWith("${WebClient.SCHEME}://")) web.open(url, _list.value, online.keep(url) != null) else remote.open(url)

    /** 一本书（来源地址是 [url]）的网页书源；删掉了的为空。 */
    fun webSource(url: String): Catalog? = url.removePrefix("${WebClient.SCHEME}://").substringBefore('/').let { id -> _list.value.firstOrNull { it.id == id } }

    /** “测试连接”：打开首页，回来就说明地址和账号都对。网页书源的见 [checking]。 */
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
        return fetch(catalog, url).also { synchronized(pages) { pages[key] = it } }
    }

    private suspend fun fetch(catalog: Catalog, url: String): RemotePage = if (catalog.kind == CatalogKind.WEB) web.page(catalog, url) else remote.page(catalog, url)

    /** OPDS 分页：取下一页，接在后面。 */
    suspend fun more(catalog: Catalog, url: String, page: RemotePage): RemotePage {
        val next = page.next ?: return page
        val more = fetch(catalog, next)
        val seen = page.items.mapTo(HashSet()) { it.key }
        return page.copy(items = page.items + more.items.filter { seen.add(it.key) }, next = more.next).also { synchronized(pages) { pages["${catalog.id}|$url"] = it } }
    }

    suspend fun search(catalog: Catalog, page: RemotePage, query: String): RemotePage =
        if (catalog.kind == CatalogKind.WEB) web.search(catalog, query) else remote.search(page, query)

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
            // 网页书源的书先把各章取齐（长的要几分钟，不占着书架），再当一份文件收进书架；正边看边取的那本换成整本。
            val taken = if (file.url.startsWith("${WebClient.SCHEME}://")) takeWeb(file) ?: return@launch else null
            (if (taken != null && withContext(worker) { online.keep(file.url) } != null) online.complete(file.url)
            else importBooks(listOf(Library.Picked(Uri.parse(file.url), file.name)), title))?.join()
            if (taken != null && (taken.missing > 0 || taken.paid > 0)) {
                message(listOfNotNull(
                    taken.missing.takeIf { it > 0 }?.let { "有 $it 章没取到正文，过些时候在这本书的详情里选“从原文件刷新”再试" },
                    taken.paid.takeIf { it > 0 }?.let { "跳过了 $it 章付费的" },
                ).joinToString("；"))
            }
        }
    }

    /** 取一本网页书源的书；出错时说明原因，给空。 */
    private suspend fun takeWeb(file: RemoteFile): WebClient.Taken? = try {
        val catalog = webSource(file.url) ?: throw RemoteException("这本书的书源已经删除")
        val keep = withContext(worker) { online.keep(file.url) }
        web.take(catalog, file.url, keep) { done, all -> _chapters.value = done to all }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        message(e.message ?: "下载失败")
        null
    } finally {
        _chapters.value = null
    }

    /** 停止正在下载的一本；网页书源取过的章节留着，再点下载会接着取。 */
    fun stopDownload() = registry.cancel(TaskKind.DOWNLOAD)

    private companion object {
        const val MAX_WEB = 100
        const val MAX_WEB_FOUND = 2_000
    }
}
