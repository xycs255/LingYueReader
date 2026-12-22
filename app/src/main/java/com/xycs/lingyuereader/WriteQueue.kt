package com.xycs.lingyuereader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 书签、批注、进度、分组的写盘排成一队，一个写完再写下一个。各开一个 IO 协程并行写时，
 * 先拍的旧快照可能最后落盘，把刚加的批注盖掉（跨段划线一次加好几条时就会丢）。
 */
class WriteQueue(
    private val scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val message: (String?) -> Unit,
) {
    /** 这一队：要和排着的写盘保持先后的（换算预览书的书签）也在这上面做。 */
    val disk: CoroutineDispatcher = io.limitedParallelism(1)

    /** 写失败已经提示过的事；同一种写入成功一次后再失败才重新提示。 */
    private val reported = HashSet<String>()

    /**
     * 后台按顺序写盘；写不进去（比如书架索引损坏、拒绝改写）时提示，不让应用崩溃。
     * 每翻一页都存进度，同一种失败只提示一次，不刷屏。
     */
    fun later(what: String, block: () -> Unit) {
        scope.launch(disk) {
            try {
                block()
                report(what, null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(what, error)
            }
        }
    }

    /** [what] 写成功了（[error] 为空）就清掉提示过的记号；失败只在头一次提示。 */
    fun report(what: String, error: Throwable?) {
        if (error == null) {
            synchronized(reported) { reported.remove(what) }
            return
        }
        if (synchronized(reported) { reported.add(what) }) message("${what}失败：${error.message ?: "写入出错"}")
    }
}
