package com.sambasync.tool.ui.files

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.core.upload.UploadQueueManager
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.data.repository.LogRepository
import com.sambasync.tool.data.repository.SambaFileRepository
import com.sambasync.tool.data.repository.SambaUserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DirectoryPage(val userId: String = "", val path: String = "", val files: List<SmbFileInfo> = emptyList(),
    val loading: Boolean = false, val more: Boolean = false, val error: String? = null)

@HiltViewModel
class FileBrowserViewModel @Inject constructor(
    private val repository: SambaFileRepository, val accounts: SambaUserRepository, val queue: UploadQueueManager,
    private val logs: LogRepository, val saved: SavedStateHandle
) : ViewModel() {
    val users = accounts.getEnabledUsers()
    private val _directory = MutableStateFlow(DirectoryPage())
    val directory = _directory.asStateFlow()
    var selection: Set<String> = emptySet()
    val feedback = MutableStateFlow("")
    private var listing: Job? = null
    private var bound: SambaUser? = null
    private var refreshOnReturn = false
    private var advance = Channel<Unit>(Channel.CONFLATED)
    val operationLogs = directory.map { it.userId }.distinctUntilChanged().flatMapLatest { id ->
        if (id.isBlank()) flowOf(emptyList()) else logs.getFileOperationLogsByUser(id, 200)
    }

    fun load(user: SambaUser, path: String, force: Boolean = false, through: Int = PAGE_SIZE) {
        val safe = try { SmbEndpoint.from(user).resolve(path, true) } catch (e: Exception) {
            clear(); _directory.value = DirectoryPage(user.userId, error = e.localizedMessage); return
        }
        if (!force && bound?.credentialVersion == user.credentialVersion && _directory.value.userId == user.userId && _directory.value.path == safe) return
        listing?.cancel()
        refreshOnReturn = false
        bound = user
        val gate = Channel<Unit>(Channel.CONFLATED)
        advance = gate
        saved["account"] = user.userId
        saved["path"] = safe
        if (through == PAGE_SIZE) _directory.value = DirectoryPage(user.userId, safe, loading = true)
        listing = viewModelScope.launch {
            try {
                val rows = mutableListOf<SmbFileInfo>()
                repository.pages(user.userId, safe, FIRST_ROWS, user.credentialVersion).buffer(0).collect { page ->
                    rows.addAll(page)
                    // Paint the first rows as soon as possible. Continue filling the same 150-row
                    // page automatically, preserving the existing "load more" interaction.
                    if (rows.size == FIRST_ROWS && through == PAGE_SIZE) {
                        _directory.value = DirectoryPage(user.userId, safe, rows.toList())
                    } else if (rows.size >= through && rows.size % PAGE_SIZE == 0) {
                        _directory.value = DirectoryPage(user.userId, safe, rows.toList(), more = true)
                        gate.receive()
                    }
                }
                _directory.value = DirectoryPage(user.userId, safe, rows.toList())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (advance === gate && bound != null) {
                    val message = e.localizedMessage ?: "无法读取共享目录"
                    if (e is SecurityException) _directory.value = DirectoryPage(user.userId, safe, error = message)
                    else _directory.update { it.copy(error = message, loading = false, more = false) }
                }
            } finally { gate.close() }
        }
    }

    fun clear() {
        listing?.cancel()
        bound = null
        refreshOnReturn = false
        _directory.value = DirectoryPage()
    }

    fun releaseListing() {
        listing?.cancel()
        refreshOnReturn = bound != null
    }

    fun reconnectIfLoading() {
        val current = directory.value
        if (refreshOnReturn || (current.loading && listing?.isActive != true)) bound?.let { load(it, current.path, true) }
    }

    fun more() {
        val current = directory.value
        if (listing?.isActive == true) advance.trySend(Unit)
        else bound?.let { load(it, current.path, true, current.files.size + PAGE_SIZE) }
    }

    fun delete(account: SambaUser, files: List<SmbFileInfo>) = action {
        val failures = mutableListOf<String>()
        for (file in files) {
            repository.deleteFile(account.userId, file.filePath, file).exceptionOrNull()?.let {
                failures += "${file.fileName} · ${it.localizedMessage}"
            }
        }
        "已删除 ${files.size - failures.size} 项" + if (failures.isEmpty()) "" else "，失败 ${failures.size} 项\n${failures.joinToString("\n")}"
    }

    fun rename(account: SambaUser, file: SmbFileInfo, name: String) = action {
        val target = SmbEndpoint.child(directory.value.path, name, file.isDirectory)
        repository.renameFile(account.userId, file.filePath, target, file).getOrThrow()
        "已重命名为 $name"
    }

    fun mkdir(account: SambaUser, name: String) = action {
        repository.createFolder(account.userId, SmbEndpoint.child(directory.value.path, name, true)).getOrThrow()
        "已创建文件夹"
    }

    fun action(run: suspend () -> String) = viewModelScope.launch {
        try {
            val result = run()
            val current = directory.value
            accounts.getUserById(current.userId)?.takeIf { it.isEnabled && current.path.isNotBlank() }?.let { load(it, current.path, true) }
            feedback.value = result
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { feedback.value = e.localizedMessage ?: "操作失败" }
    }

    companion object {
        private const val PAGE_SIZE = 150
        private const val FIRST_ROWS = 30
    }
}
