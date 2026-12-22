package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.ChineseConverter
import java.io.InputStream

/** 按设置做繁简转换；转换表第一次用到时才从安装包读出（[open] 按路径打开）。 */
class ChineseViews(private val open: (String) -> InputStream) {
    private val converters = HashMap<ChineseConvert, ChineseConverter>()

    fun convert(content: BookContent, mode: ChineseConvert): BookContent {
        if (mode == ChineseConvert.NONE) return content
        val converter = synchronized(converters) {
            converters.getOrPut(mode) {
                // 仓库里是 .tsv.gz，打包时 Android Gradle 插件会解压并去掉 .gz。
                val name = if (mode == ChineseConvert.TO_TRADITIONAL) "dict/s2t.tsv" else "dict/t2s.tsv"
                open(name).use { ChineseConverter(it) }
            }
        }
        return converter.convert(content)
    }
}
