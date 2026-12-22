package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Callable
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.JavaScriptException
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.NativeJavaObject
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrappedException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException

/** 脚本取一个网页的结果。 */
class WebAnswer(val url: String, val body: String, val code: Int, val headers: Map<String, String>) {
    override fun toString(): String = body
}

/**
 * 运行书源里的脚本（JavaScript，用 Rhino 解释执行）。一次浏览、搜索或取书用一个，变量在这一次里共用。
 *
 * 脚本关在里面：看不到任何 Java 类（[Shutter] 只放行解析好的网页元素），碰不到手机上的文件、别的应用和灵阅的数据；
 * 能用的只有下面 [java] 等几个对象上列出的函数。取网页走 [fetch]，和普通规则守同样的规矩（间隔、robots.txt）；
 * 网页视图、验证码、登录信息走 [host]：只有读者在这个书源自带的登录页里填过时，脚本才看得到填的东西和登录状态。
 * 跑得太久、占内存太多或读者取消时掐断。解密的函数没有给，见 [missing]。
 */
internal class WebScript(
    internal val source: WebSource,
    private val fetch: (WebRequest) -> WebAnswer = { throw RemoteException("这里不能取网页") },
    private val cancelled: () -> Boolean = { false },
    private val limitMs: Long = 10_000,
    private val host: WebHost? = null,
) {
    /** `@put` / `@get`、`java.put` / `java.get` 用的变量。 */
    val variables = HashMap<String, String>()
    /** 脚本里的 book、chapter：书名、作者、网址这些。 */
    var book: Map<String, String> = emptyMap()
    var chapter: Map<String, String> = emptyMap()
    private val memory = HashMap<String, String>()
    /** 给过脚本的网页结果：脚本还回来时认得出原来那个。 */
    private val answers = java.util.IdentityHashMap<Any, WebAnswer>()
    /** 用这一套变量的取值规则。 */
    val rules = WebRules(this)
    /** 当前网页的原文（脚本里的 src）。 */
    var page: String = ""
    private var shared: ScriptableObject? = null
    private var deadline = 0L
    private var depth = 0

    /** 做 [block]，返回它新设的变量，并把变量还原：列表里每一条各有自己的。 */
    fun <T> own(block: () -> T): Pair<T, Map<String, String>> {
        val before = HashMap(variables)
        val v = block()
        val set = variables.filter { (k, x) -> before[k] != x }
        variables.clear()
        variables.putAll(before)
        return v to set
    }

    /**
     * 跑一段脚本。[result] 是上一步的结果（[Element]、一组元素、[JSONObject]、文字），[content] 是整条规则取自的内容，
     * [extra] 是这一处另给的变量（key、page）。
     * 返回文字、数、[Element]、[JSONObject] 或它们的列表；没有结果时为空串。
     */
    fun run(code: String, result: Any?, base: String, extra: Map<String, Any> = emptyMap(), content: Any? = result): Any {
        missing(code)?.let { throw RemoteException("这个书源$it，灵阅不支持") }
        val cx = Factory.enterContext()
        try {
            if (depth++ == 0) deadline = System.nanoTime() + limitMs * 1_000_000
            cx.putThreadLocal(OWNER, this)
            val top = shared ?: cx.initSafeStandardObjects().also { root ->
                shared = root
                if (source.library.isNotEmpty()) cx.evaluateString(root, source.library, "jsLib", 1, null)
            }
            val scope = cx.newObject(top) as ScriptableObject
            scope.prototype = top
            scope.parentScope = null
            fun set(name: String, value: Any?) = ScriptableObject.putProperty(scope, name, toJs(cx, scope, value))
            set("result", result)
            set("baseUrl", base)
            set("src", page)
            extra.forEach { (k, v) -> set(k, v) }
            ScriptableObject.putProperty(scope, "java", java(cx, scope, content ?: "", base))
            ScriptableObject.putProperty(scope, "source", sourceObject(cx, scope))
            ScriptableObject.putProperty(scope, "book", record(cx, scope, book))
            ScriptableObject.putProperty(scope, "chapter", record(cx, scope, chapter))
            ScriptableObject.putProperty(scope, "title", chapter["title"].orEmpty())
            ScriptableObject.putProperty(scope, "cache", store(cx, scope, memory))
            ScriptableObject.putProperty(scope, "cookie", cookies(cx, scope))
            return fromJs(cx, scope, cx.evaluateString(scope, code, "书源脚本", 1, null))
        } catch (e: WrappedException) {
            throw e.wrappedException as? Exception ?: RemoteException("书源的脚本出错：${e.wrappedException.message}")
        } catch (e: RhinoException) {
            // 脚本自己 throw 的一句话（“密码不对”）是写给读者看的，照原样说。
            ((e as? JavaScriptException)?.value as? CharSequence)?.let { throw RemoteException(it.toString().take(120)) }
            throw RemoteException("书源的脚本出错（第 ${e.lineNumber()} 行）：${e.details().orEmpty().lineSequence().first().take(120)}")
        } catch (e: Stopped) {
            throw if (depth > 1) e else e.why
        } catch (_: StackOverflowError) {
            throw RemoteException("书源的脚本出错：调用太深")
        } catch (_: OutOfMemoryError) {
            throw RemoteException("书源的脚本占内存太多，已经停下")
        } finally {
            depth--
            Context.exit()
        }
    }

    // ---------- 给脚本用的对象 ----------

    private fun java(cx: Context, scope: Scriptable, content: Any, base: String): Scriptable {
        var node: Any = content
        var at = base
        fun a(args: Array<out Any?>, i: Int) = text(args.getOrNull(i))
        fun headers(v: Any?): Map<String, String> = (v?.let { fromJs(cx, scope, it) } as? JSONObject)?.let(source::headersIn)
            ?: (v as? CharSequence)?.let { runCatching { JSONObject(it.toString()) }.getOrNull() }?.let(source::headersIn).orEmpty()
        fun ask(url: String, more: Map<String, String> = emptyMap(), post: String? = null): WebAnswer {
            val r = WebUrls.direct(url, source.url, this)
            return waiting { fetch(r.copy(post = post ?: r.post, headers = r.headers + more)) }
        }
        /** 网页视图的几个函数都是（内容, 地址, 脚本[, 要找的]）。 */
        fun load(v: Array<out Any?>, resource: Boolean = false, jump: Boolean = false): WebAnswer {
            val url = a(v, 1)
            val find = a(v, 3).takeIf { it.isNotEmpty() }?.let(::Regex)
            val r = WebUrls.direct(url.ifEmpty { at.ifEmpty { source.url } }, source.url, this)
            return waiting { browser().open(WebLoad(r.url, a(v, 0).ifEmpty { null }, r.headers, r.post?.toByteArray(), a(v, 2), find.takeIf { resource }, find.takeIf { jump })) }
        }
        fun show(v: Array<out Any?>, again: Boolean): WebAnswer {
            val r = WebUrls.direct(a(v, 0), source.url, this)
            return waiting { browser().show(WebLoad(r.url, a(v, 3).ifEmpty { null }, r.headers), a(v, 1), again) }
        }
        val f = HashMap<String, (Array<out Any?>) -> Any?>()
        f["ajax"] = { v -> ask((v.getOrNull(0) as? NativeArray)?.let { text(it.firstOrNull()) } ?: a(v, 0)).body }
        f["ajaxAll"] = { v -> cx.newArray(scope, (v.getOrNull(0) as? NativeArray).orEmpty().map { answer(cx, scope, ask(text(it))) }.toTypedArray<Any>()) }
        f["connect"] = { v -> ask(a(v, 0), headers(v.getOrNull(1))) }
        // 一个参数是取变量，两个参数是取网页。
        f["get"] = { v -> if (v.size > 1) ask(a(v, 0), headers(v[1])) else variables[a(v, 0)].orEmpty() }
        f["post"] = { v -> ask(a(v, 0), headers(v.getOrNull(2)), a(v, 1)) }
        f["put"] = { v -> a(v, 1).also { variables[a(v, 0)] = it } }
        f["setContent"] = { v -> node = fromJs(cx, scope, v.getOrNull(0)); a(v, 1).takeIf { it.isNotEmpty() }?.let { at = it }; "" }
        fun on(v: Array<out Any?>): Any = v.getOrNull(1)?.takeIf { it !is Boolean && it != Undefined.instance }?.let { fromJs(cx, scope, it) } ?: node
        f["getString"] = { v -> rules.text(on(v), a(v, 0), at) }
        f["getStringList"] = { v -> rules.text(on(v), a(v, 0), at).lines().filter { it.isNotEmpty() } }
        f["getElements"] = { v -> rules.list(on(v), a(v, 0), at) }
        f["getElement"] = { v -> rules.list(on(v), a(v, 0), at) }
        f["md5Encode"] = { v -> md5(a(v, 0)) }
        f["md5Encode16"] = { v -> md5(a(v, 0)).substring(8, 24) }
        f["base64Encode"] = { v -> Base64.getEncoder().encodeToString(a(v, 0).toByteArray()) }
        f["base64Decode"] = { v -> String(Base64.getMimeDecoder().decode(a(v, 0)), charset(v.getOrNull(1))) }
        f["hexDecodeToString"] = { v -> String(a(v, 0).chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }
        f["hexEncodeToString"] = { v -> a(v, 0).toByteArray().joinToString("") { "%02x".format(it) } }
        f["encodeURI"] = { v -> URLEncoder.encode(a(v, 0), charset(v.getOrNull(1)).name()) }
        f["decodeURI"] = { v -> URLDecoder.decode(a(v, 0), charset(v.getOrNull(1)).name()) }
        f["timeFormat"] = { v -> SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.CHINA).format(Date(Context.toNumber(v.getOrNull(0)).toLong())) }
        f["htmlFormat"] = { v -> WebClient.plain(a(v, 0)).joinToString("\n") }
        f["toNumChapter"] = { v -> a(v, 0) }
        f["randomUUID"] = { java.util.UUID.randomUUID().toString() }
        f["webView"] = { v -> load(v).body }
        f["webViewGetSource"] = { v -> load(v, resource = true).body }
        f["webViewGetOverrideUrl"] = { v -> load(v, jump = true).body }
        f["getWebViewUA"] = { browser().agent }
        f["startBrowser"] = { v -> show(v, again = false); "" }
        f["startBrowserAwait"] = { v -> show(v, again = v.getOrNull(2)?.let { it == Undefined.instance || Context.toBoolean(it) } ?: true) }
        f["getVerificationCode"] = { v -> WebUrls.direct(a(v, 0), source.url, this).let { r -> waiting { browser().code(r) } } }
        f["getCookie"] = { v -> cookie(a(v, 0), a(v, 1)) }
        f["log"] = { v -> v.getOrNull(0) }
        f["toast"] = { v -> host?.say(a(v, 0)); "" }
        f["longToast"] = { v -> host?.say(a(v, 0)); "" }
        return host(cx, scope, emptyMap(), any = f)
    }

    /** 等网站、等读者的时间不算进脚本的时限。 */
    private fun <T> waiting(work: () -> T): T {
        val started = System.nanoTime()
        return try { work() } finally { deadline += System.nanoTime() - started }
    }

    private fun browser(): WebHost = host ?: throw RemoteException("这里不能打开网页")

    private fun cookie(url: String, name: String = ""): String {
        val all = host?.cookie(url.ifEmpty { source.url }).orEmpty()
        return if (name.isEmpty()) all else all.split(';').map { it.trim() }.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=').orEmpty()
    }

    /** 读者没有在书源自带的登录页里填过时，读 Cookie 总是空的，也改不了；登录过的请求由 [WebClient] 带上。 */
    private fun cookies(cx: Context, scope: Scriptable): Scriptable {
        fun set(v: Array<out Any?>): String {
            text(v.getOrNull(1)).split(';').map { it.trim() }.filter { '=' in it }.forEach { host?.setCookie(text(v.getOrNull(0)), it) }
            return ""
        }
        return host(
            cx, scope, emptyMap(), one = mapOf("getCookie" to { v -> cookie(text(v)) }, "removeCookie" to { v ->
                val url = text(v)
                cookie(url).split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { host?.setCookie(url, "$it=; Max-Age=0") }
                ""
            }),
            any = mapOf("getKey" to { v -> cookie(text(v.getOrNull(0)), text(v.getOrNull(1))) }, "setCookie" to ::set, "replaceCookie" to ::set),
        )
    }

    private fun answer(cx: Context, scope: Scriptable, r: WebAnswer): Scriptable = host(
        cx, scope, mapOf(
            "body" to { r.body }, "url" to { r.url }, "code" to { r.code }, "statusCode" to { r.code }, "toString" to { r.body },
            "headers" to { JSONObject(r.headers) }, "raw" to { r.body }, "isSuccessful" to { r.code in 200..299 },
        ), one = mapOf("header" to { name -> r.headers.entries.firstOrNull { it.key.equals(text(name), true) }?.value.orEmpty() }),
    ).also { answers[it] = r }

    /** 能写 `map.get('账号')`，也能写 `map['账号']`。 */
    private class Fields(val map: Map<String, String>)

    /** 登录脚本拿到的 result：读者填的那几项。 */
    fun filled(): Any = Fields(host?.account?.info.orEmpty())

    private fun fields(cx: Context, scope: Scriptable, map: Map<String, String>): Scriptable =
        host(cx, scope, mapOf("toString" to { JSONObject(map).toString() }), one = mapOf("get" to { v -> map[text(v)] })).also { o -> map.forEach { (k, v) -> ScriptableObject.putProperty(o, k, v) } }

    private fun sourceObject(cx: Context, scope: Scriptable): Scriptable {
        val account = host?.account
        fun header() = account?.header.orEmpty()
        // 登录过的书源自己记的东西（令牌这些）下次还在；没登录的只在这一次里有。
        fun get(name: String) = if (account != null) account[name] else variables[name].orEmpty()
        fun put(name: String, value: String) { if (account != null) account[name] = value else variables[name] = value }
        return host(
            cx, scope,
            mapOf(
                "getKey" to { source.url }, "getVariable" to { get(OWN) },
                "getLoginInfo" to { account?.info?.takeIf { it.isNotEmpty() }?.let { JSONObject(it).toString() }.orEmpty() },
                "getLoginInfoMap" to { Fields(account?.info.orEmpty()) },
                "getLoginHeader" to { header() },
                "getLoginHeaderMap" to { Fields(runCatching { WebAccount.map(JSONObject(header())) }.getOrDefault(emptyMap())) },
                "removeLoginHeader" to { account?.header = ""; "" }, "removeLoginInfo" to { account?.fill(emptyMap()); "" },
                "login" to { source.loginCode?.let { run(it, filled(), source.url) } ?: throw RemoteException("这个书源没有写怎么登录") },
            ),
            one = mapOf(
                "setVariable" to { v -> put(OWN, text(v)); "" }, "get" to { v -> get("$OWN.${text(v)}") },
                "putLoginHeader" to { v -> account?.header = text(v); "" },
                "putLoginInfo" to { v -> runCatching { JSONObject(text(v)) }.getOrNull()?.let { account?.fill(WebAccount.map(it)) }; "" },
            ),
            any = mapOf("put" to { v -> text(v.getOrNull(1)).also { put("$OWN.${text(v.getOrNull(0))}", it) } }),
        ).also { o ->
            ScriptableObject.putProperty(o, "bookSourceUrl", source.url)
            ScriptableObject.putProperty(o, "bookSourceName", source.name)
            ScriptableObject.putProperty(o, "key", source.url)
        }
    }

    private fun store(cx: Context, scope: Scriptable, map: HashMap<String, String>): Scriptable {
        val get = { v: Any? -> map[text(v)] }
        val put = { v: Array<out Any?> -> text(v.getOrNull(1)).also { map[text(v.getOrNull(0))] = it } }
        return host(cx, scope, emptyMap(), one = mapOf("get" to get, "getFromMemory" to get, "delete" to { v -> map.remove(text(v)); "" }), any = mapOf("put" to put, "putMemory" to put))
    }

    /** 只有数据的对象：既能写 `book.name`，也能写 `book.getName()`、`book.getVariable('x')`。 */
    private fun record(cx: Context, scope: Scriptable, values: Map<String, String>): Scriptable = host(
        cx, scope, values.entries.associate { (k, v) -> "get" + k.replaceFirstChar(Char::uppercase) to { v } },
        one = mapOf("getVariable" to { v -> variables[text(v)].orEmpty() }), any = mapOf("putVariable" to { v -> variables[text(v.getOrNull(0))] = text(v.getOrNull(1)); "" }),
    ).also { o -> values.forEach { (k, v) -> ScriptableObject.putProperty(o, k, v) } }

    private fun host(
        cx: Context, scope: Scriptable, none: Map<String, () -> Any?>,
        one: Map<String, (Any?) -> Any?> = emptyMap(), any: Map<String, (Array<out Any?>) -> Any?> = emptyMap(),
    ): Scriptable {
        val o = cx.newObject(scope)
        fun add(name: String, f: (Array<out Any?>) -> Any?) = ScriptableObject.putProperty(o, name, object : BaseFunction(scope, ScriptableObject.getFunctionPrototype(scope)) {
            override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>): Any? = try {
                toJs(cx, scope, f(args))
            } catch (e: RhinoException) {
                throw e
            } catch (e: Exception) {
                // 带着原来的异常出去：取消、网站拒绝这些要照原样告诉读者。
                throw WrappedException(e)
            }
        })
        none.forEach { (k, f) -> add(k) { f() } }
        one.forEach { (k, f) -> add(k) { f(it.getOrNull(0)) } }
        any.forEach { (k, f) -> add(k, f) }
        return o
    }

    // ---------- 两边的值 ----------

    private fun toJs(cx: Context, scope: Scriptable, v: Any?): Any? = when (v) {
        null -> null
        is Scriptable, is Undefined, is Boolean, is Number -> v
        is CharSequence -> v.toString()
        is WebBody -> v.text
        is WebAnswer -> answer(cx, scope, v)
        is Fields -> fields(cx, scope, v.map)
        is Element, is Elements -> cx.wrapFactory.wrapAsJavaObject(cx, scope, v, v.javaClass)
        is JSONObject, is JSONArray -> NativeJSON.parse(cx, scope, v.toString(), Callable { _, _, _, args -> args[1] })
        is List<*> -> if (v.isNotEmpty() && v.all { it is Element }) toJs(cx, scope, Elements(v.map { it as Element })) else cx.newArray(scope, v.map { toJs(cx, scope, it) }.toTypedArray<Any?>())
        else -> v.toString()
    }

    private fun fromJs(cx: Context, scope: Scriptable, v: Any?): Any = when (v) {
        null, is Undefined -> ""
        is CharSequence -> v.toString()
        is NativeJavaObject -> v.unwrap().let { if (it is Elements) it.toList() else it }
        is NativeArray -> v.map { fromJs(cx, scope, it) }
        is Number, is Boolean -> text(v)
        is Scriptable -> answers[v] ?: when (val s = NativeJSON.stringify(cx, scope, v, null, null)) {
            is CharSequence -> runCatching { JSONObject(s.toString()) }.getOrElse { s.toString() }
            else -> ""
        }
        else -> v.toString()
    }

    private fun text(v: Any?): String = when (v) {
        null, is Undefined -> ""
        is Number -> v.toDouble().let { if (it == Math.rint(it) && kotlin.math.abs(it) < 1e15) it.toLong().toString() else it.toString() }
        else -> Context.toString(v)
    }

    private fun charset(v: Any?): Charset = runCatching { Charset.forName(text(v)) }.getOrDefault(Charsets.UTF_8)
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** 只放行解析好的网页元素和装它们的列表。Class、反射、网络、文件都看不见。 */
    private object Shutter : org.mozilla.javascript.ClassShutter {
        private val open = setOf("java.lang.Object", "java.lang.String", "java.util.ArrayList", "java.util.AbstractList", "java.util.AbstractCollection", "java.util.List", "java.util.Collection")
        override fun visibleToScripts(name: String): Boolean = name in open || name in PAGE
        private val PAGE = listOf("Node", "LeafNode", "Element", "Document", "TextNode", "DataNode", "Comment", "Attributes", "Attribute").map { "org.jsoup.nodes.$it" }.toSet() +
            setOf("org.jsoup.select.Elements", "org.jsoup.select.Nodes")
    }

    private object Factory : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            // 手机上不能现生成 class，只解释执行；这样也才数得到指令、能掐断。
            optimizationLevel = -1
            languageVersion = Context.VERSION_ES6
            maximumInterpreterStackDepth = 500
            instructionObserverThreshold = 20_000
            setClassShutter(Shutter)
            wrapFactory.isJavaPrimitiveWrap = false
        }

        override fun observeInstructionCount(cx: Context, count: Int) {
            val run = cx.getThreadLocal(OWNER) as? WebScript ?: return
            if (run.cancelled()) throw Stopped(CancellationException())
            if (System.nanoTime() > run.deadline) throw Stopped(RemoteException("书源的脚本跑得太久，已经停下"))
        }
    }

    /** 掐断脚本用：是 Error，脚本里的 try / catch 接不住。 */
    private class Stopped(val why: Exception) : Error()

    companion object {
        private const val OWNER = "lingyue"
        private const val OWN = "source"

        /** 脚本里用到、灵阅没有给的东西；都有时为空。 */
        fun missing(code: String): String? = when {
            Regex("""java\s*\.\s*(aes|des|tripleDES|createSymmetricCrypto|createAsymmetricCrypto|createSign)\w*""", RegexOption.IGNORE_CASE).containsMatchIn(code) -> "要用解密"
            Regex("""\b(Packages|JavaImporter|importClass|importPackage)\b|\bjava\s*\.\s*(lang|util|io|net|security|importScript|downloadFile|readFile|readTxtFile|getFile|deleteFile|unzipFile|queryBase64TTF|queryTTF|replaceFont)\b|\bjavax\s*\.""").containsMatchIn(code) -> "要用灵阅没有给脚本的功能"
            else -> null
        }
    }
}
