package com.xycs.lingyuereader.remote

import android.content.Context
import androidx.core.content.edit
import com.xycs.lingyuereader.remote.web.WebClient
import org.json.JSONArray
import org.json.JSONObject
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
    /** 网页书源的规则（“阅读”格式的 JSON），见 [com.xycs.lingyuereader.remote.web.WebSource]；别的种类为空。 */
    val rules: String = "",
    /** 网页书源：读者登录过的是哪家网站（见 [com.xycs.lingyuereader.remote.web.siteOf]），登录状态只发给它；没登录时为空。 */
    val loginSite: String = "",
    /** 什么时候登录的：在这以前取的章节可能只有试读的那几段，读到时再取一次。 */
    val loginAt: Long = 0L,
    /** 网页书源：读者说一起搜时不搜它。 */
    val skipped: Boolean = false,
    /** 网页书源上次体检的结果；没检过、换了规则以后为空。 */
    val health: Health? = null,
) {
    /** [broken]：读不了书。[trouble] 是哪里不行（能读书、但搜索或分类不行时也有），都好时为空串。 */
    data class Health(val broken: Boolean, val trouble: String)


    /** 地址以 http:// 开头又填了密码：密码会明文传输。 */
    val insecure: Boolean get() = url.trim().startsWith("http://", ignoreCase = true) && (username.isNotEmpty() || password.isNotEmpty())

    /** 打日志、出错时不会把密码带出去。 */
    override fun toString(): String = "Catalog(id=$id, kind=$kind, name=$name, url=$url, username=$username)"

    internal fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("kind", kind.name).put("name", name).put("url", url)
        .put("username", username).put("password", password)
        .apply { if (rules.isNotEmpty()) put("rules", rules) }
        .apply { if (loginSite.isNotEmpty()) put("loginSite", loginSite).put("loginAt", loginAt) }
        .apply { if (skipped) put("skipped", true) }
        .apply { health?.let { put("health", JSONObject().put("broken", it.broken).put("trouble", it.trouble)) } }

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
                skipped = o.optBoolean("skipped"),
                health = o.optJSONObject("health")?.let { Health(it.optBoolean("broken"), it.optString("trouble")) },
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
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Catalog::fromJson) }
    }

    fun save(list: List<Catalog>) {
        sp.edit { putString("list", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()) }
    }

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
