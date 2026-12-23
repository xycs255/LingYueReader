package com.xycs.lingyuereader.dict

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 手机里的词典查不到时接着问谁。先后就是这里的次序；[keyed] 的要读者自己申请密钥。 */
enum class FollowSource(val id: String, val label: String, val keyed: Boolean = false) {
    ZDIC("zdic", "汉典"),
    FREE("free", "Free Dictionary"),
    AI("ai", "AI 释义"),
    APIHZ("apihz", "接口盒子", keyed = true),
    TIANAPI("tianapi", "天聚数行", keyed = true);

    /** 接口盒子还要一个数字 ID。 */
    val needsId: Boolean get() = this == APIHZ

    companion object {
        fun of(id: String): FollowSource? = entries.firstOrNull { it.id == id }

        private val english = Regex("""[A-Za-z][A-Za-z'’ -]*""")

        fun isEnglish(word: String): Boolean = english.matches(word)

        fun isChinese(word: String): Boolean = word.isNotEmpty() && word.codePoints().allMatch(Character::isIdeographic)

        /** 查 [word] 能问的几家：Free Dictionary 只有英文词，汉典和两家中文接口只收汉字；没开、没填密钥的不算。 */
        fun usable(word: String, off: Set<String>, aiReady: Boolean, keys: Map<FollowSource, DictKey>): List<FollowSource> = entries.filter { s ->
            s.id !in off && when (s) {
                ZDIC -> isChinese(word)
                FREE -> isEnglish(word)
                AI -> aiReady
                APIHZ, TIANAPI -> keys[s]?.complete(s) == true && isChinese(word)
            }
        }
    }
}

/** 读者在某家申请的密钥。只存在这台手机上，不进备份。 */
data class DictKey(val id: String = "", val key: String = "") {
    fun complete(source: FollowSource): Boolean = key.isNotBlank() && (!source.needsId || id.isNotBlank())

    /** 打日志时不带出密钥。 */
    override fun toString(): String = "DictKey(${if (key.isBlank()) "空" else "已填"})"
}

/** 密钥单独存一个文件，备份规则（res/xml）和灵阅自己的备份都不带它。 */
class DictKeyStore(context: Context) {
    private val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(): Map<FollowSource, DictKey> = FollowSource.entries.filter { it.keyed }.associateWith {
        DictKey(sp.getString("${it.id}.id", null).orEmpty(), sp.getString("${it.id}.key", null).orEmpty())
    }.filterValues { it.key.isNotEmpty() || it.id.isNotEmpty() }

    fun save(source: FollowSource, key: DictKey) = sp.edit {
        putString("${source.id}.id", key.id.trim())
        putString("${source.id}.key", key.key.trim())
    }

    companion object {
        const val FILE = "dict-keys"
    }
}

/** 在线查到的一条。 */
data class OnlineEntry(val source: FollowSource, val reading: String, val senses: List<ZhSense>) {
    /** 小卡片上显示的、收进生词本的头三条；有几个读音时每个读音说头一条。 */
    fun brief(): List<ZhSense> {
        val readings = senses.filter { it.where.isNotEmpty() }
        return if (readings.size > 1) readings.take(3).map { it.copy(no = null) } else senses.take(3)
    }
}

class OnlineDictException(message: String) : Exception(message)

/**
 * 几家在线词典。只发送要查的词（和读者自己的密钥），不带原句、书名。
 * 没有这个词返回空；连不上、密钥不对、次数用完抛 [OnlineDictException]，话是说给读者听的。
 */
class OnlineDicts(
    http: OkHttpClient? = null,
    /** 地址：测试时换成本机的假服务器。 */
    private val base: (FollowSource) -> String = ::address,
) {
    private val http: OkHttpClient by lazy {
        http ?: OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            // 密钥在请求正文里：不跟着跳到明文 HTTP。
            .followSslRedirects(false).build()
    }

    /** 最近看过的几页，只在内存里：小卡片问过的，点开整页不用再取一次；从子页退回来也是。 */
    private val pages = object : LinkedHashMap<String, ZdicPage>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, ZdicPage>) = size > MAX_PAGES
    }

    fun cachedZdic(word: String, part: String = ""): ZdicPage? = synchronized(pages) { pages["$word/$part"] }

    /** 忘掉看过的页（测试用）。 */
    internal fun forget() = synchronized(pages) { pages.clear() }

    /** 汉典的词条页；[part] 不为空时是它下面的一张子页。没有这个词返回空。 */
    suspend fun zdic(word: String, part: String = ""): ZdicPage? {
        cachedZdic(word, part)?.let { return it }
        val url = base(FollowSource.ZDIC).toHttpUrl().newBuilder().addPathSegment(word).apply { if (part.isNotEmpty()) addPathSegment(part) }.build()
        val body = body(FollowSource.ZDIC, Request.Builder().url(url).build()) ?: return null
        val page = withContext(Dispatchers.Default) { if (part.isEmpty()) ZdicReader.page(word, body) else ZdicReader.part(word, body) }
        synchronized(pages) { pages["$word/$part"] = page }
        return page
    }

    suspend fun ask(source: FollowSource, word: String, key: DictKey = DictKey()): OnlineEntry? {
        if (source == FollowSource.ZDIC) return zdic(word)?.entry
        val url = base(source).toHttpUrl()
        val request = when (source) {
            FollowSource.FREE -> Request.Builder().url(url.newBuilder().addPathSegment(word.trim().lowercase()).build()).build()
            FollowSource.APIHZ -> Request.Builder().url(url).post(FormBody.Builder().add("id", key.id).add("key", key.key).add("words", word).build()).build()
            FollowSource.TIANAPI -> Request.Builder().url(url).post(FormBody.Builder().add("key", key.key).add("word", word).build()).build()
            FollowSource.ZDIC, FollowSource.AI -> error("${source.label}不走这里")
        }
        val body = body(source, request) ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: throw OnlineDictException("${source.label}回的内容看不懂")
        return when (source) {
            FollowSource.FREE -> free(json)
            FollowSource.APIHZ -> apihz(json)
            else -> tianapi(json)
        }
    }

    /** 回的正文；没有这个词（404）是空。 */
    private suspend fun body(source: FollowSource, request: Request): String? {
        val (code, body) = fetch(source, request)
        if ((source == FollowSource.FREE || source == FollowSource.ZDIC) && code == 404) return null
        if (code == 429) throw OnlineDictException("${source.label}问得太勤了，过一会儿再试")
        if (code !in 200..299) throw OnlineDictException("${source.label}这会儿用不了（$code）")
        return body
    }

    private suspend fun fetch(source: FollowSource, request: Request): Pair<Int, String> {
        val call = http.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                private fun failed() {
                    if (cont.isActive) cont.resumeWithException(OnlineDictException("连不上${source.label}，看看网络"))
                }
                override fun onFailure(call: Call, e: IOException) = failed()
                override fun onResponse(call: Call, response: Response) {
                    val got = runCatching { response.use { it.code to it.peekBody(MAX_BODY).string() } }.getOrNull() ?: return failed()
                    if (cont.isActive) cont.resume(got)
                }
            })
        }
    }

    private fun free(o: JSONObject): OnlineEntry? {
        val entries = o.optJSONArray("entries") ?: return null
        var reading = ""
        val senses = mutableListOf<ZhSense>()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val sounds = e.optJSONArray("pronunciations")
            if (reading.isEmpty() && sounds != null) {
                reading = (0 until sounds.length()).mapNotNull(sounds::optJSONObject).firstOrNull { it.optString("type") == "ipa" }?.optString("text").orEmpty()
            }
            val pos = PARTS[e.optString("partOfSpeech")] ?: e.optString("partOfSpeech")
            val list = e.optJSONArray("senses") ?: continue
            for (j in 0 until list.length()) {
                val text = list.optJSONObject(j)?.optString("definition").orEmpty().trim()
                if (text.isNotEmpty()) senses += ZhSense(text, pos)
            }
        }
        return if (senses.isEmpty()) null else OnlineEntry(FollowSource.FREE, reading, senses)
    }

    private fun apihz(o: JSONObject): OnlineEntry? {
        val content = o.optString("content").plain()
        val message = o.optString("msg")
        if (o.optInt("code") != 200) {
            // 没有这个词和密钥不对回的都是 400，只能看话里说了什么。
            if ("秘钥" in message || "密钥" in message || "账号" in message || "ID" in message.uppercase()) throw OnlineDictException("接口盒子说密钥不对，到词典设置里看看")
            if ("频" in message || "次数" in message || "上限" in message) throw OnlineDictException("接口盒子：${message.take(40)}")
            return null
        }
        return if (content.isEmpty()) null else OnlineEntry(FollowSource.APIHZ, "", content.map { ZhSense(it) })
    }

    private fun tianapi(o: JSONObject): OnlineEntry? {
        when (val code = o.optInt("code")) {
            200 -> {}
            250 -> return null
            130 -> throw OnlineDictException("天聚数行问得太勤了，过一会儿再试")
            150 -> throw OnlineDictException("天聚数行今天的次数用完了")
            140, 160 -> throw OnlineDictException("天聚数行的“汉语词典”接口还没申请，去它的网站上点一下申请")
            190, 230, 240 -> throw OnlineDictException("天聚数行说密钥不对，到词典设置里看看")
            else -> throw OnlineDictException("天聚数行这会儿用不了（$code）")
        }
        val content = o.optJSONObject("result")?.optString("content").orEmpty().plain()
        return if (content.isEmpty()) null else OnlineEntry(FollowSource.TIANAPI, "", content.map { ZhSense(it) })
    }

    /** 去掉可能带着的标签，拆成行。 */
    private fun String.plain(): List<String> = replace(Regex("""(?i)<br\s*/?>|</p>"""), "\n").replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ").split('\n').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }

    companion object {
        /** 界面测试时换成本机的假服务器。 */
        internal var zdic = "https://zdic.net/hans"

        private const val MAX_PAGES = 12
        private const val MAX_BODY = 512L * 1024

        private fun address(source: FollowSource): String = when (source) {
            FollowSource.ZDIC -> zdic
            FollowSource.FREE -> "https://freedictionaryapi.com/api/v1/entries/en"
            FollowSource.APIHZ -> "https://cn.apihz.cn/api/zici/chaciyu.php"
            FollowSource.TIANAPI -> "https://apis.tianapi.com/lexicon/index"
            FollowSource.AI -> ""
        }

        private val PARTS = mapOf(
            "noun" to "名", "verb" to "动", "adjective" to "形", "adverb" to "副", "pronoun" to "代", "preposition" to "介",
            "conjunction" to "连", "interjection" to "叹", "determiner" to "限定", "proper noun" to "专名", "numeral" to "数",
        )
    }
}
