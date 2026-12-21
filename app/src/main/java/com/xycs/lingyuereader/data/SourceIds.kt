package com.xycs.lingyuereader.data

import java.security.MessageDigest

/**
 * 资料的来源编号：前缀（P 设定包文档、C 正文、L 账本一条）加上按编号对象和它的文字算的短哈希，文字一改编号就变。
 * 查阅工具、本章提示、账本节选带着它，AI 引用时能在本机认出出处。
 * 原来是旧审读的 ReviewEvidence 的一部分；旧审读和项目包模式删了（写作模式 v2 第 7 步），编号的算法不变。
 */
object SourceIds {
    fun of(prefix: String, id: String, text: String): String {
        val input = "$prefix\u0000$id\u0000$text".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return prefix + "_" + digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** 账本一条的来源编号：按条目和它的内容、原句算，条目一改编号就变。 */
    fun ledger(e: LedgerEntry): String = of("L", e.id, e.text + "\u0000" + e.quote)
}
