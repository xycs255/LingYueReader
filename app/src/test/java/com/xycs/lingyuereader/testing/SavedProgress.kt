package com.xycs.lingyuereader.testing

import android.content.Context
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.SharedLibrary

/**
 * 书架上存下的阅读进度：各书的 progress.json，没有时是书架索引里的旧字段。
 * 读的是应用自己那个书架实例，还排着没写下去的那一份也算（翻页时进度合并着写盘，见 Library.queueProgress）。
 */
object SavedProgress {
    /** [bookId] 为空时取书架上第一本。 */
    fun of(context: Context, bookId: String? = null): ReadingProgress? {
        val shelf = SharedLibrary.get(context).list()
        return (if (bookId == null) shelf.firstOrNull() else shelf.firstOrNull { it.id == bookId })?.progress
    }
}
