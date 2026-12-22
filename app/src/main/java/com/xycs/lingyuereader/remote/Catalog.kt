package com.xycs.lingyuereader.remote

import android.content.Context
import androidx.core.content.edit
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 书源的种类：电子书目录的开放标准 OPDS，放着书的 WebDAV 文件夹，或读者导入的“阅读”格式网页书源。[short] 用在并排选的地方。 */
enum class CatalogKind(val label: String, val short: String) {
    OPDS("OPDS 书目", "OPDS"),
    WEBDAV("WebDAV 文件夹", "WebDAV"),
    WEB("阅读书源", "阅读书源"),
}

/** 一个书源：地址，需要时带用户名和密码（HTTP Basic 认证）。 */
data class Catalog(
    val id: String = UUID.randomUUID().toString(),
    val kind: CatalogKind,
    val name: String,
    val url: String,
    val username: String = "",
    val password: String = "",
    /**
     * 网页书源的规则（“阅读”格式的 JSON），见 [com.xycs.lingyuereader.remote.web.WebSource]。只在添加、修改时带着：
     * 书源可能有上千个，存好以后这里为空，要用时从 [CatalogStore.rules] 读。
     */
    val rules: String = "",
    /** 网页书源：读者登录过的是哪家网站（见 [com.xycs.lingyuereader.remote.web.siteOf]），登录状态只发给它；没登录时为空。 */
    val loginSite: String = "",
    /** 什么时候登录的：在这以前取的章节可能只有试读的那几段，读到时再取一次。 */
    val loginAt: Long = 0L,
    /** 网页书源：读者在书源自带的登录页里填的，和登录脚本留下的（见 [com.xycs.lingyuereader.remote.web.WebAccount]）；没填过时为空。 */
    val account: String = "",
    /** 网页书源：读者停用了，搜索和书城都不用它。书架上靠它取的书照样能读。 */
    val skipped: Boolean = false,
    /** 网页书源上次体检的结果；没检过、换了规则以后为空。 */
    val health: Health? = null,
    /** 网页书源的分组。 */
    val groups: List<String> = emptyList(),
    /** 规则里写了怎么搜索、有没有分类。 */
    val canSearch: Boolean = false,
    val canExplore: Boolean = false,
    /** 书源原来写的地址（见 [com.xycs.lingyuereader.remote.web.WebSource.origin]），和它的作者什么时候改的。 */
    val origin: String = "",
    val updatedAt: Long = 0L,
) {
    /** [broken]：读不了书。[trouble] 是哪里不行（能读书、但搜索或分类不行时也有），都好时为空串。 */
    data class Health(val broken: Boolean, val trouble: String)

    /** 换成新的规则：能不能搜、有没有分类跟着重看；读者改过的名字、分组、登录都留着。 */
    internal fun withRules(text: String): Catalog = WebSource(JSONObject(text)).let { s ->
        copy(rules = text, url = s.url, health = null, canSearch = s.canSearch, canExplore = s.canExplore, origin = s.origin, updatedAt = s.updatedAt)
    }

    /** 地址以 http:// 开头又填了密码：密码会明文传输。 */
    val insecure: Boolean get() = url.trim().startsWith("http://", ignoreCase = true) && (username.isNotEmpty() || password.isNotEmpty())

    /** 打日志、出错时不会把密码带出去。 */
    override fun toString(): String = "Catalog(id=$id, kind=$kind, name=$name, url=$url, username=$username)"

    internal fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("kind", kind.name).put("name", name).put("url", url)
        .put("username", username).put("password", password)
        .apply { if (loginSite.isNotEmpty()) put("loginSite", loginSite).put("loginAt", loginAt) }
        .apply { if (account.isNotEmpty()) put("account", account) }
        .apply { if (skipped) put("skipped", true) }
        .apply { health?.let { put("health", JSONObject().put("broken", it.broken).put("trouble", it.trouble)) } }
        .apply { if (groups.isNotEmpty()) put("groups", JSONArray(groups)) }
        .apply { if (kind == CatalogKind.WEB) put("search", canSearch).put("explore", canExplore).put("origin", origin).put("updatedAt", updatedAt) }

    internal companion object {
        fun fromJson(o: JSONObject): Catalog? = runCatching {
            Catalog(
                id = o.getString("id"),
                kind = CatalogKind.valueOf(o.getString("kind")),
                name = o.getString("name"),
                url = o.getString("url"),
                username = o.optString("username"),
                password = o.optString("password"),
                rules = o.optString("rules"),
                loginSite = o.optString("loginSite"),
                loginAt = o.optLong("loginAt"),
                account = o.optString("account"),
                skipped = o.optBoolean("skipped"),
                health = o.optJSONObject("health")?.let { Health(it.optBoolean("broken"), it.optString("trouble")) },
                groups = o.optJSONArray("groups")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),
                canSearch = o.optBoolean("search"),
                canExplore = o.optBoolean("explore"),
                origin = o.optString("origin"),
                updatedAt = o.optLong("updatedAt"),
            )
        }.getOrNull()
    }
}

/** 添加书源时可以一键填上的：只预置公版书的书目，自建书库给出地址的样子。 */
object CatalogPresets {
    val GUTENBERG = Catalog(id = "", kind = CatalogKind.OPDS, name = "古登堡计划", url = "https://www.gutenberg.org/ebooks.opds/")

    /** 地址框下的提示：常见书库的 OPDS / WebDAV 地址长什么样。 */
    fun hint(kind: CatalogKind): String = when (kind) {
        CatalogKind.OPDS -> "Calibre-web：http://地址:8083/opds\nKomga：http://地址:25600/opds/v1.2/catalog\nKavita：在 Kavita 的用户设置里复制 OPDS 地址（带密钥，不用填密码）"
        CatalogKind.WEBDAV -> "Nextcloud：https://地址/remote.php/dav/files/用户名/\n坚果云：https://dav.jianguoyun.com/dav/（密码填“应用密码”）\nAlist：http://地址:5244/dav/"
        CatalogKind.WEB -> ""
    }
}

/**
 * 书源单独存一个文件（catalogs.xml）：里面有密码，备份规则把它排除在系统备份之外，灵阅自己的备份也不含它。
 */
class CatalogStore(context: Context) {
    private val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(): List<Catalog> {
        val raw = sp.getString("list", null) ?: return emptyList()
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Catalog::fromJson) }
        // 以前规则和书源写在一起：搬出去。
        return if (list.none { it.rules.isNotEmpty() }) list else save(list.map { c -> if (c.rules.isEmpty()) c else runCatching { c.withRules(c.rules) }.getOrDefault(c) })
    }

    /** 存下，返回存好的样子：规则另外存成文件（[rules]），不跟着书源走。 */
    fun save(list: List<Catalog>): List<Catalog> {
        val light = list.map { if (it.rules.isEmpty()) it else { keepRules(it.id, it.rules); it.copy(rules = "") } }
        sp.edit { putString("list", JSONArray().apply { light.forEach { put(it.toJson()) } }.toString()) }
        return light
    }

    /** 书源的规则放在不进系统备份的目录里，一个书源一个文件。 */
    private val folder = File(context.noBackupFilesDir, "sources")
    private fun file(id: String) = File(folder, id.filter { it.isLetterOrDigit() || it == '-' } + ".json")

    /** 要读盘。 */
    fun rules(id: String): String = file(id).takeIf { it.isFile }?.readText().orEmpty()

    private fun keepRules(id: String, text: String) {
        folder.mkdirs()
        val part = File(folder, "${file(id).name}.part")
        part.writeText(text)
        if (!part.renameTo(file(id))) throw RemoteException("存不下书源：检查手机剩余空间")
    }

    fun dropRules(ids: Collection<String>) = ids.forEach { file(it).delete() }

    /** 首页搜过的词，新的在前；搜哪些书源（见 [com.xycs.lingyuereader.SourceScope]）；只要书名、作者里有这个词的。 */
    var searched: List<String>
        get() = sp.getString("searched", null)?.let { t -> runCatching { JSONArray(t) }.getOrNull() }?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        set(value) = sp.edit { putString("searched", JSONArray(value).toString()) }
    var searchIn: String
        get() = sp.getString("searchIn", "").orEmpty()
        set(value) = sp.edit { putString("searchIn", value) }
    var precise: Boolean
        get() = sp.getBoolean("precise", false)
        set(value) = sp.edit { putBoolean("precise", value) }
    /** 导入时用过的链接，新的在前。 */
    var links: List<String>
        get() = sp.getString("links", null)?.let { t -> runCatching { JSONArray(t) }.getOrNull() }?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        set(value) = sp.edit { putString("links", JSONArray(value).toString()) }
    /** 书城上次看的是哪个书源。 */
    var store: String
        get() = sp.getString("store", "").orEmpty()
        set(value) = sp.edit { putString("store", value) }

    /** 读者看过网页书源的说明、答应只读有权读的内容。 */
    var webAgreed: Boolean
        get() = sp.getBoolean("webAgreed", false)
        set(value) = sp.edit { putBoolean("webAgreed", value) }

    /** 下载整本时，一个网站同时取几章。 */
    var threads: Int
        get() = sp.getInt("threads", WebClient.MOST)
        set(value) = sp.edit { putInt("threads", value) }

    companion object {
        /** 备份规则（res/xml/backup_rules.xml、data_extraction_rules.xml）按这个文件名排除。 */
        const val FILE = "catalogs"
    }
}
