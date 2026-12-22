package com.xycs.lingyuereader.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 下载、导入模型的任务槽（离线语音模型、本机 AI 模型各一个）：同一时间只做一件。
 * 取消后马上再开的新任务先等旧的真的停下（旧的可能还在写文件），旧任务收尾时 `isCurrent()` 为假，不去改新任务的进度。
 */
class ModelTaskSlot(private val scope: CoroutineScope) {
    private var job: Job? = null

    /** 有一件正在做（取消了、正在停的不算）。 */
    val busy: Boolean get() = job?.isActive == true

    /** 开一件；已经有一件在做就不开，返回假。[work] 拿到的 `isCurrent()` 说它还是不是最新的那件。 */
    fun launch(work: suspend (isCurrent: () -> Boolean) -> Unit): Boolean {
        if (busy) return false
        val previous = job
        lateinit var next: Job
        next = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            work { job === next }
        }
        job = next
        next.start()
        return true
    }

    fun cancel() {
        job?.cancel()
    }
}
