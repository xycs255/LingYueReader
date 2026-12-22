package com.xycs.lingyuereader.remote.web

import android.webkit.CookieManager
import android.webkit.WebStorage
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 读者在网站自己的登录页上登录以后，网站发下来的登录状态（Cookie）放在哪。
 *
 * 在网站的网页上登录时，灵阅不经手密码。登录状态只由 [WebClient] 加在请求上，只发给登录的那家网站，只给读者登录过的那个书源用；
 * 书源的脚本不能直接要它，除非读者在这个书源自带的登录页里填过账号（见 [WebAccount]）；
 * 但登录过的书源用网页视图打开自己的网站时，看得到登录后的网页，所以登录前提醒读者只给信得过的书源登录。
 */
interface LoginCookies {
    /** 请求 [url] 时该带的；没有时为空串。 */
    fun read(url: String): String

    /** 网站回应 [url] 时要存下的一条（Set-Cookie 的内容）。 */
    fun write(url: String, cookie: String)

    /** 退出 [url] 这家网站。 */
    fun forget(url: String)

    /** 哪个书源都没登录：全清掉。 */
    fun clear()
}

/** 登录页是系统网页视图，登录状态就用它存着的那一份：哪条能发给哪个地址、过没过期都由它管。 */
class WebViewCookies : LoginCookies {
    // 有的手机停用了系统网页组件，这时取不到：当作没登录。
    private val manager: CookieManager? by lazy { runCatching { CookieManager.getInstance() }.getOrNull() }

    override fun read(url: String): String = manager?.getCookie(url).orEmpty()

    override fun write(url: String, cookie: String) {
        manager?.setCookie(url, cookie)
    }

    override fun forget(url: String) {
        val site = url.toHttpUrlOrNull()?.let(::siteOf) ?: return
        read(url).split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { name ->
            write(url, "$name=; Max-Age=0; Path=/")
            write(url, "$name=; Max-Age=0; Path=/; Domain=$site")
        }
        manager?.flush()
    }

    override fun clear() {
        manager?.removeAllCookies(null)
        manager?.flush()
        runCatching { WebStorage.getInstance().deleteAllData() }
    }
}

/** 同一家网站：`www.a.com`、`m.a.com` 都是 `a.com`；`github.io` 这类大家合用的域名按各自的算；IP 地址按它自己。 */
internal fun siteOf(url: HttpUrl): String = url.topPrivateDomain() ?: url.host
