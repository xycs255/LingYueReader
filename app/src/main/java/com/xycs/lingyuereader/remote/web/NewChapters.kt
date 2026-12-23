package com.xycs.lingyuereader.remote.web

/** 书架上这本书已经有的章节：章名，边看边取的还知道各章网址（和章名一一对应）。 */
class KnownChapters(val names: List<String>, val urls: List<String> = emptyList())

/** [items]：接在末尾的新章节；[inside]：插在目录中间、接不到末尾的有几章。 */
class NewChapters(val items: List<WebOutline.Item>, val inside: Int)

/**
 * 网站现在的目录 [now] 在书架上那本的末尾之后多了哪几章：从后往前找第一个还认得出的章节，它后面没见过的都是新的。
 * 先认网址，再认章名；同名的几章（各卷都从“第一章”数起、几张“请假条”）按第几次出现来认。
 * 认得出的不到一半（网站只给了一截、改版了）为空：接上去也不对。
 */
internal fun newChapters(known: KnownChapters, now: List<WebOutline.Item>): NewChapters? {
    val byUrl = HashMap<String, Int>().apply { now.forEachIndexed { i, c -> put(c.url, i) } }
    val byName = HashMap<Pair<String, Int>, Int>().apply { nth(now.map { it.name }).forEachIndexed { i, n -> put(n, i) } }
    val sameUrl = known.names.indices.map { k -> known.urls.getOrNull(k)?.let(byUrl::get) }
    val found = nth(known.names).mapIndexedNotNull { k, name -> (sameUrl[k] ?: byName[name])?.let { k to it } }.toMutableList()
    if (found.isEmpty() || found.size * 2 < known.names.size) return null
    // 网址没有整个换过。
    val steady = sameUrl.any { it != null }
    val owned = found.mapTo(HashSet()) { it.second }
    // 末尾那章的网址没了，只剩章名对得上，中间又隔着没见过的：是撤了旧的，后来又发了一章同名的。
    while (steady && found.size > 1) {
        val (k, at) = found.last()
        if (sameUrl[k] != null || (found[found.lastIndex - 1].second + 1 until at).all { it in owned }) break
        found.removeAt(found.lastIndex)
        owned.clear()
        found.mapTo(owned) { it.second }
    }
    val end = found.last().second
    val had = known.urls.toHashSet()
    val items = now.filterIndexed { i, c -> i > end && if (steady) c.url !in had else i !in owned }
    // 改了章名的，旧的认不出、新的没见过，正好抵掉。
    val inside = (0 until end).count { it !in owned } - (known.names.size - owned.size)
    return NewChapters(items, maxOf(0, inside))
}

/** 每个名字是第几次出现。 */
private fun nth(names: List<String>): List<Pair<String, Int>> {
    val seen = HashMap<String, Int>()
    return names.map { n -> n to (seen.getOrDefault(n, 0) + 1).also { seen[n] = it } }
}
