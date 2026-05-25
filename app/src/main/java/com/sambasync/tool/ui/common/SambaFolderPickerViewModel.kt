package com.sambasync.tool.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.data.repository.SambaFileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Samba文件夹选择ViewModel
 */
@HiltViewModel
class SambaFolderPickerViewModel @Inject constructor(
    private val sambaFileRepository: SambaFileRepository
) : ViewModel() {

    private val _files = MutableStateFlow<List<SmbFileInfo>>(emptyList())
    val files: StateFlow<List<SmbFileInfo>> = _files

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun loadFolder(userId: String, path: String) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val fileList = sambaFileRepository.listFiles(userId, path)
                _files.value = fileList
            } catch (e: Exception) {
                _error.value = "加载失败: ${e.message}"
                _files.value = emptyList()
            } finally {
                _isLoading.value = false
            }
        }
    }
}
