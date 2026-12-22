package com.xycs.lingyuereader.ai

import org.json.JSONObject

/** 从模型的回答里取 JSON 对象，各处要 JSON 的回答都走这里。取不出为空，怎么跟读者说由各处定。 */
object AiJson {
    /**
     * 容忍前后多余的话、```json 包裹。先按第一个“{”到最后一个“}”读；读不出（话里也带花括号）时一对一对花括号往后找，
     * 取第一个读得出、不是空的对象。
     * 一个对象没写完（回答断了）就算取不出，不拿它里面的一小截顶替：缺了外面那层，会被当成“什么都没有”存下去，盖掉原来的。
     */
    fun find(answer: String): JSONObject? {
        val first = answer.indexOf('{')
        val last = answer.lastIndexOf('}')
        if (first < 0 || last <= first) return null
        read(answer, first, last)?.let { return it }
        var start = first
        while (start >= 0) {
            val end = closing(answer, start)
            if (end < 0) return null
            read(answer, start, end)?.takeIf { it.length() > 0 }?.let { return it }
            start = answer.indexOf('{', end + 1)
        }
        return null
    }

    private fun read(s: String, start: Int, end: Int): JSONObject? = runCatching { JSONObject(s.substring(start, end + 1)) }.getOrNull()

    /** 和 [start] 处的“{”配对的“}”在哪；字符串里的花括号不算。没有配对的返回 -1。 */
    private fun closing(s: String, start: Int): Int {
        var depth = 0
        var quoted = false
        var i = start
        while (i < s.length) {
            when (s[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                '{' -> if (!quoted) depth++
                '}' -> if (!quoted && --depth == 0) return i
            }
            i++
        }
        return -1
    }
}
