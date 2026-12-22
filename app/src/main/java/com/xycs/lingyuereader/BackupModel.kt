package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import com.xycs.lingyuereader.data.AutoBackup
import com.xycs.lingyuereader.data.BackupService
import com.xycs.lingyuereader.data.SafFolder
import com.xycs.lingyuereader.tts.ReadAloud
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 从备份恢复时别处要跟着做的事，由 [AppViewModel] 接上。 */
interface RestoreSteps {
    /** 就要恢复了：正在后台打开的书停下。 */
    fun starting()

    /** 数据都写进去了：各块重读自己的那份。 */
    suspend fun restored()

    /** 收尾，成没成都要做：放下打开着的书，重读书架，再把还在的那本重新打开。 */
    suspend fun finish()
}

/** 备份到文件、从备份恢复、每天自动备份。备份里有哪些东西由 [service] 定。 */
class BackupModel internal constructor(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val registry: TaskRegistry,
    private val autoBackups: AutoBackup,
    service: () -> BackupService,
    private val steps: RestoreSteps,
    private val message: (String?) -> Unit,
) {
    private val service by lazy(service)
    private val _auto = MutableStateFlow(autoBackups.state())
    /** 自动备份：备份到哪个文件夹、上次什么时候。 */
    val auto: StateFlow<AutoBackup.State> = _auto.asStateFlow()

    fun backup(uri: Uri) {
        registry.launch(scope, TaskKind.BACKUP) {
            var copyingToDestination = false
            val result = withContext(io) {
                runCatching {
                    val staged = File.createTempFile("manual-backup-", ".zip", app.cacheDir)
                    try {
                        // 先完成 ZIP；来源文件读到一半失败时，不会碰已选的目标文件。
                        val report = staged.outputStream().use { service.backup(it, large = true, freeSpace = app.cacheDir.usableSpace) }
                        val output = app.contentResolver.openOutputStream(uri)
                            ?: throw IllegalArgumentException("无法写入备份文件")
                        output.use { dest ->
                            copyingToDestination = true
                            staged.inputStream().use { it.copyTo(dest) }
                        }
                        report
                    } finally {
                        staged.delete()
                    }
                }
            }
            message(result.fold(
                { "已备份 ${it.books} 本书" + it.note() },
                { "备份失败：${it.message}${if (copyingToDestination) "；目标文件可能不完整，请删除后重试" else ""}" },
            ))
        }
    }

    /** 选好了自动备份的文件夹：记住授权，马上备份一次。 */
    fun setFolder(uri: Uri) {
        scope.launch {
            val label = withContext(io) {
                runCatching { SafFolder.remember(app, uri) }
            }.getOrElse {
                message("这个文件夹用不了：${it.message}")
                return@launch
            }
            _auto.value.folder?.takeIf { it != uri.toString() }?.let { SafFolder.forget(app, it.toUri()) }
            autoBackups.setFolder(uri.toString(), label)
            _auto.value = autoBackups.state()
            runAutoBackup(announce = true)
        }
    }

    fun disableAuto() {
        _auto.value.folder?.let { SafFolder.forget(app, it.toUri()) }
        autoBackups.setFolder(null, "")
        _auto.value = autoBackups.state()
    }

    fun backupNow() = runAutoBackup(announce = true)

    /** 打开应用、退到后台时调用：离上次满一天就悄悄备份一次。 */
    fun maybeAuto() {
        if (autoBackups.due()) runAutoBackup(announce = false)
    }

    private fun runAutoBackup(announce: Boolean) {
        // 正在自动备份就不再开一次。
        registry.launch(scope, TaskKind.AUTO_BACKUP) {
            var note = ""
            val result = withContext(io) {
                // 每天一份、留好几份：导入的字体和词典不带，免得同步文件夹里堆出好几 GB；手动备份才带。
                autoBackups.run { out -> note = service.backup(out, large = false).note() }
            }
            _auto.value = autoBackups.state()
            // 悄悄做的自动备份少了某项数据时也要说：不然坏文件一直没人发现，好的旧备份被轮换删掉。
            if (announce || (result.isSuccess && note.isNotEmpty())) {
                message(result.fold({ "已备份到「${_auto.value.label}」：$it$note" }, { "备份失败：${it.message}" }))
            }
        }
    }

    fun restore(uri: Uri) {
        registry.launch(scope, TaskKind.RESTORE) {
            steps.starting()
            var restoredBooks: Int? = null
            try {
                // 正在听书：先停下、把听到的位置存好再换书架。不然停下时存的那一次会落在恢复后面，把恢复来的进度盖掉。
                if (ReadAloud.state.value != null) {
                    ReadAloud.stop()
                    ReadAloud.flushSaves()
                }
                val report = withContext(io) {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("无法读取备份文件")
                    // 附加数据有问题不影响恢复书：各部件自己成败，没成的最后一起说。
                    input.use { stream -> service.restore(stream) { restoredBooks = it.books } }
                }
                steps.restored()
                message(report.message())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val detail = error.message ?: "请检查备份文件"
                message(if (restoredBooks == null) "恢复失败：$detail"
                else "已恢复 $restoredBooks 本书，但附加数据恢复失败：$detail")
            } finally {
                steps.finish()
            }
        }
    }
}
