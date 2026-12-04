package com.sambasync.tool.ui.tasks

import android.content.Context
import android.util.AtomicFile
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.PlannedFile
import com.sambasync.tool.core.sync.RunCoordinator
import com.sambasync.tool.core.sync.ScheduleManager
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.repository.SyncTaskRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

@androidx.annotation.Keep
internal data class PreviewDraft(val plan: List<PlannedFile>, val choices: Map<String, String>)

data class EditorScreen(
    val task: SyncTask? = null, val step: Int = 0, val busy: Boolean = false,
    val plan: List<PlannedFile>? = null, val choices: Map<String, String> = emptyMap(),
    val message: String = "", val schedulePending: Boolean = false, val completed: Boolean = false,
    val runId: String? = null
)

@HiltViewModel
class TaskEditViewModel @Inject constructor(
    private val handle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: SyncTaskRepository,
    val connections: SambaUserRepository,
    private val coordinator: RunCoordinator,
    private val scheduler: ScheduleManager,
    private val gson: Gson
) : ViewModel() {
    val users = connections.getAllUsers().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _screen = MutableStateFlow(EditorScreen())
    val screen = _screen.asStateFlow()
    private var previewJob: Job? = null
    private val draftId = handle.get<String>("draftId") ?: UUID.randomUUID().toString().also { handle["draftId"] = it }
    private val previewFile = AtomicFile(File(context.cacheDir, "sync-preview-$draftId.json"))
    private val previewLock = kotlinx.coroutines.sync.Mutex()
    private var previewGeneration = 0L
    @Volatile private var discarded = false
    private var original: SyncTask? = null
    val gsonCodec get() = gson

    init {
        viewModelScope.launch {
            try {
                val editing = handle.contains(TaskEditActivity.EXTRA_TASK_ID)
                val taskId = if (editing) {
                    requireNotNull(handle.get<String>(TaskEditActivity.EXTRA_TASK_ID)?.takeIf { it.isNotBlank() }) {
                        context.getString(R.string.task_detail_invalid)
                    }
                } else handle.get<String>("newId") ?: UUID.randomUUID().toString().also { handle["newId"] = it }
                original = repository.getTaskById(taskId)
                if (editing && original == null) error(context.getString(R.string.task_detail_missing))
                val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                val task = handle.get<String>("draft")?.let { gson.fromJson(it, SyncTask::class.java) }
                    ?.takeIf { it.taskId == taskId } ?: original
                    ?: SyncTask(taskId = taskId, taskName = "", associatedUserId = "", localFolderPath = "", remoteFolderPath = "",
                        syncDirection = SyncDirection.LOCAL_TO_REMOTE, conflictStrategy = ConflictStrategy.MANUAL_CHOOSE,
                        deleteSyncEnabled = prefs.getBoolean("default_delete_sync", false),
                        incrementalSyncEnabled = prefs.getBoolean("default_incremental_sync", true))
                val step = handle.get<Int>("step") ?: handle.get<Int>(TaskEditActivity.EXTRA_STEP) ?: 0
                val stored = if (handle.get<Boolean>("reviewed") == true) withContext(Dispatchers.IO) {
                    runCatching { previewFile.openRead().bufferedReader().use { gson.fromJson(it, PreviewDraft::class.java) } }.getOrNull()
                } else null
                _screen.value = EditorScreen(task = task, step = step, plan = stored?.plan, choices = stored?.choices.orEmpty(),
                    schedulePending = scheduler.registrationPending(task.taskId) || handle.get<Boolean>("schedulePending") == true,
                    completed = handle["done"] ?: false, runId = handle["runId"])
                if (step == 2 && stored == null && !_screen.value.completed) preview()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e.message ?: "无法加载任务") }
        }
    }

    fun report(text: String) { _screen.update { it.copy(message = text) } }

    fun isNameEdit(task: SyncTask?): Boolean {
        val base = original ?: return false
        return task != null && task.taskName != base.taskName && base.copy(taskName = task.taskName) == task
    }

    fun edit(task: SyncTask) {
        val old = _screen.value.task ?: return
        if (old == task || _screen.value.busy) return
        handle["draft"] = gson.toJson(task)
        val invalidate = old.copy(taskName = task.taskName) != task
        if (invalidate) {
            previewGeneration++
            handle["reviewed"] = false
        }
        _screen.update { it.copy(task = task, plan = if (invalidate) null else it.plan,
            choices = if (invalidate) emptyMap() else it.choices, message = "") }
    }

    fun step(index: Int) {
        if (_screen.value.busy) return
        handle["step"] = index
        _screen.update { it.copy(step = index, message = "") }
        if (index == 2 && _screen.value.plan == null) preview()
    }

    fun rootsError(task: SyncTask): String? {
        if (task.associatedUserId.isBlank()) return "请选择 NAS 连接。"
        if (task.remoteFolderPath.isBlank() || task.remoteFolderPath == "/") return "请选择 NAS 共享目录。"
        if (!hasGrant(context, task)) return "请选择手机文件夹，并在系统选择器中授予访问权限。"
        if (task.triggerMode == TriggerMode.SCHEDULED && task.scheduleConfig.isNullOrBlank()) return "请设置运行时间与条件。"
        return null
    }

    fun preview() {
        val task = _screen.value.task ?: return
        if (_screen.value.busy) return
        rootsError(task)?.let { report(it); return }
        val generation = ++previewGeneration
        handle["reviewed"] = false
        _screen.update { it.copy(busy = true, plan = null, choices = emptyMap(), message = "正在扫描手机和 NAS 文件夹…") }
        previewJob = viewModelScope.launch {
            try {
                val plan = coordinator.preview(task)
                cachePreview(PreviewDraft(plan, emptyMap()), generation)
                _screen.update { it.copy(plan = plan, busy = false, message = "") }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _screen.update { it.copy(busy = false, message = "预览未完成。${e.localizedMessage.orEmpty()} 可重新预览，或只保存手动任务。") }
            }
        }
    }

    private suspend fun cachePreview(value: PreviewDraft, generation: Long) {
        previewLock.lock()
        try {
            if (generation != previewGeneration) return
            withContext(Dispatchers.IO) {
                val stream = previewFile.startWrite()
                try {
                    val writer = stream.bufferedWriter()
                    gson.toJson(value, writer)
                    writer.flush()
                    previewFile.finishWrite(stream)
                    if (discarded) previewFile.delete()
                } catch (e: Throwable) { previewFile.failWrite(stream); throw e }
            }
            if (generation == previewGeneration) handle["reviewed"] = true
        } finally { previewLock.unlock() }
    }

    fun choose(path: String, action: String) {
        val s = _screen.value
        val plan = s.plan ?: return
        val choices = s.choices + (path to action)
        _screen.update { it.copy(choices = choices) }
        val generation = ++previewGeneration
        handle["reviewed"] = false
        viewModelScope.launch {
            try { cachePreview(PreviewDraft(plan, choices), generation) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { report("本次选择尚未暂存，请重新预览。") }
        }
    }

    fun cancelScan() {
        val job = previewJob ?: return
        if (job.isActive) {
            job.cancel()
            _screen.update { it.copy(busy = false, message = "已取消预览。") }
        }
    }

    fun save(execute: Boolean) {
        val s = _screen.value
        val task = s.task ?: return
        if (s.busy || s.completed) return
        if (task.taskName.isBlank()) { report("请输入任务名称。"); return }
        val renameOnly = !execute && isNameEdit(task)
        if (!renameOnly) rootsError(task)?.let { report(it); return }
        if (execute && s.plan == null) { report("请先完成预览。"); return }
        if (execute && s.plan.orEmpty().any { requiresChoice(it.action) && it.relativePath !in s.choices }) {
            report("请打开冲突或删除分组，逐项选择操作。"); return
        }
        if (s.plan == null && task.triggerMode == TriggerMode.SCHEDULED && original?.scheduleConfig != task.scheduleConfig) {
            report("预览完成后可启用新计划，或返回选择手动触发。"); return
        }
        _screen.update { it.copy(busy = true, message = "正在保存任务…") }
        viewModelScope.launch {
            var saved = false
            try {
                val current = repository.getTaskById(task.taskId)
                if (current == null && original != null) error("任务已被移除。")
                if (current == null) repository.addTask(task).getOrThrow() else repository.updateTask(task).getOrThrow()
                val persisted = repository.getTaskById(task.taskId) ?: error("无法读取已保存的任务。")
                saved = true
                original = persisted
                handle["draft"] = gson.toJson(persisted)
                _screen.update { it.copy(task = persisted) }
                try {
                    if (!renameOnly || s.schedulePending) scheduler.register(persisted)
                    handle["schedulePending"] = false
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    handle["schedulePending"] = true
                    _screen.update { it.copy(busy = false, schedulePending = true, message = "任务已保存，调度尚未更新。${e.localizedMessage.orEmpty()}") }
                    return@launch
                }
                val run = if (execute) coordinator.start(persisted, s.plan, s.choices, requestKey = "manual:$draftId") else null
                val paused = persisted.triggerMode == TriggerMode.SCHEDULED &&
                    !context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean("scheduled_sync_enabled", true)
                complete(run, paused)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val prefix = if (saved) "任务已保存，本次运行尚未启动。" else "保存失败。"
                _screen.update { it.copy(busy = false, message = prefix + e.localizedMessage.orEmpty()) }
            }
        }
    }

    fun retrySchedule() {
        val s = _screen.value
        if (s.busy || !s.schedulePending) return
        val id = s.task?.taskId ?: return
        _screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                scheduler.register(requireNotNull(repository.getTaskById(id)))
                handle["schedulePending"] = false
                _screen.update { it.copy(busy = false, schedulePending = false, message = "任务已保存，调度已更新。") }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _screen.update { it.copy(busy = false, message = "调度更新失败。${e.localizedMessage.orEmpty()}") } }
        }
    }

    private fun complete(run: String?, schedulingPaused: Boolean) {
        handle["runId"] = run
        handle["done"] = true
        discard()
        val message = when {
            run != null -> "本次运行已登记"
            schedulingPaused -> "任务已保存，全局定时执行已关闭"
            else -> "任务已保存"
        }
        _screen.update { it.copy(busy = false, schedulePending = false, completed = true, runId = run, message = message) }
    }

    fun discard() {
        discarded = true
        previewGeneration++
        previewFile.delete()
        handle["reviewed"] = false
    }

    companion object {
        fun hasGrant(context: Context, task: SyncTask): Boolean {
            val uri = task.localTreeUri ?: return false
            return context.contentResolver.persistedUriPermissions.any {
                it.uri.toString() == uri && it.isReadPermission && (task.syncDirection == SyncDirection.LOCAL_TO_REMOTE || it.isWritePermission)
            }
        }

        fun requiresChoice(action: String) = action in setOf("CONFLICT", "DELETE_LOCAL", "DELETE_REMOTE")
    }
}
