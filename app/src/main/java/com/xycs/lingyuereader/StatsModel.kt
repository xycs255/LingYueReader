package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.DayStats
import com.xycs.lingyuereader.data.ReadingStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 阅读统计：每天读了多久、多少字。 */
class StatsModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val store: ReadingStats,
    private val message: (String?) -> Unit,
) {
    private val _days = MutableStateFlow<Map<LocalDate, DayStats>>(emptyMap())
    val days: StateFlow<Map<LocalDate, DayStats>> = _days.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** 读过一次盘了（读失败也算）：在这之前 [days] 是空的，不等于一天都没读过。 */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    fun reload() {
        scope.launch {
            try {
                _days.value = withContext(io) { store.days() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("阅读统计读取失败，原文件已保留：${error.message ?: "请从备份恢复"}")
            }
            _loaded.value = true
        }
    }

    /** 记一笔（在后台线程上调用），写不进去时说一声。 */
    fun record(write: ReadingStats.() -> Unit) {
        try {
            store.write()
            _days.value = store.days()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message("阅读统计保存失败，原文件已保留：${error.message ?: "写入出错"}")
        }
    }
}
