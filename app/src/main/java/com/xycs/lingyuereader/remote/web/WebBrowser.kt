package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import org.json.JSONObject

/**
 * 要用网页视图打开的一页：有的网站正文是网页自己的脚本拼出来的，直接取只拿得到空壳。
 * [html] 不为空时不取网页，把它当成 [url] 的内容打开；[js] 是网页打开以后跑的脚本，它的结果就是要的内容，没写就要整个网页。
 * [resource]：不要网页内容，要网页里第一个对得上的资源地址；[jump]：要网页第一次想跳去的、对得上的地址。
 * [allowed] 说哪些网站不许打开（在别的书源里登录着的）。
 */
class WebLoad(
    val url: String,
    val html: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val post: ByteArray? = null,
    val js: String = "",
    val resource: Regex? = null,
    val jump: Regex? = null,
    val allowed: (String) -> Boolean = { true },
)

/** 网页视图，和要读者亲自动手的事。验证码、验证都由读者自己填、自己点，灵阅不识别、不代点。 */
interface WebBrowser {
    /** 自己的名字（User-Agent）。读者验证过、登录过的网站常常只认同一个浏览器，所以那些请求也用它。 */
    val agent: String

    /** 在看不见的网页视图里打开，等到结果。 */
    suspend fun load(page: WebLoad): WebAnswer

    /** 把网页给读者看，等读者点“完成”；读者不看了时为空。[source] 是哪个书源要的。 */
    suspend fun show(page: WebLoad, title: String, source: String): WebAnswer?

    /** 把验证码的图给读者看，返回读者填的；不填了时为空。 */
    suspend fun code(image: ByteArray, source: String): String?
}

/** 要读者亲自去网站上看一眼（登录、验证）才取得到：[page] 是哪一页。 */
class NeedsReader(message: String, val page: String) : RemoteException(message)

/** 书源自带的登录页上的一项：填的，或一个按钮（[action] 是点了跑的脚本，或要打开的网址）。 */
data class LoginField(val name: String, val secret: Boolean = false, val action: String? = null)

/**
 * 读者在书源自带的登录页里填的（[info]），和登录脚本留下的：以后请求要带的头（[header]）、它自己记的东西。
 * 这些脚本看得到，所以只给读者自己填过的那个书源。只存在这台手机上，不进备份。
 */
class WebAccount(saved: String, private val keep: (String) -> Unit) {
    private val all = runCatching { JSONObject(saved) }.getOrDefault(JSONObject())
    private val past = hashSetOf(saved)

    /** 是不是自己存过的样子：刚改过、还没存好时，看到旧的一份也认得。 */
    @Synchronized internal fun knows(saved: String) = saved in past

    val info: Map<String, String> @Synchronized get() = all.optJSONObject(INFO)?.let(::map).orEmpty()
    var header: String
        @Synchronized get() = all.optString(HEADER)
        set(value) = change { it.put(HEADER, value) }

    @Synchronized operator fun get(name: String): String = all.optJSONObject(VALUES)?.optString(name).orEmpty()

    operator fun set(name: String, value: String) = change { it.put(VALUES, (it.optJSONObject(VALUES) ?: JSONObject()).put(name, value)) }

    fun fill(info: Map<String, String>) = change { it.put(INFO, JSONObject(info)) }

    private fun change(work: (JSONObject) -> Unit) {
        val now = synchronized(this) {
            val before = all.toString()
            work(all)
            all.toString().also { if (it == before) return; past += it }
        }
        keep(now)
    }

    companion object {
        private const val INFO = "info"
        private const val HEADER = "header"
        private const val VALUES = "values"

        internal fun map(o: JSONObject): Map<String, String> = o.keys().asSequence().associateWith { o.optString(it) }

        /** 读者重新填了 [info]：[saved] 里脚本自己记的东西留着。 */
        fun filled(saved: String, info: Map<String, String>): String = runCatching { JSONObject(saved) }.getOrDefault(JSONObject()).put(INFO, JSONObject(info)).toString()

        fun infoOf(saved: String): Map<String, String> = WebAccount(saved) {}.info
    }
}

/** 脚本要网页视图、要读者动手、要登录信息时找它；[WebClient] 的一次浏览就是一个。 */
internal interface WebHost {
    /** 读者没在书源自带的登录页里填过时为空。 */
    val account: WebAccount?
    val agent: String

    fun open(load: WebLoad): WebAnswer

    /** 请读者看一页；[again] 时用读者留下的状态重新取一次，否则给读者眼前那页的内容。 */
    fun show(load: WebLoad, title: String, again: Boolean): WebAnswer
    fun code(image: WebRequest): String
    fun cookie(url: String): String
    fun setCookie(url: String, cookie: String)
    fun say(text: String)
}
