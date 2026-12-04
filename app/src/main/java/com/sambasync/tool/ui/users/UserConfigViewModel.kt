package com.sambasync.tool.ui.users

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.model.ConnectionTestResult
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.repository.SambaUserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 用户配置ViewModel
 * 管理Samba用户配置的增删改查和连接测试
 */
@HiltViewModel
class UserConfigViewModel @Inject constructor(
    private val userRepository: SambaUserRepository
) : ViewModel() {
    
    // 用户列表
    val users: StateFlow<List<SambaUser>> = userRepository.getAllUsers()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    
    // UI状态
    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    
    // 搜索关键词
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    
    /**
     * 添加用户
     */
    fun addUser(user: SambaUser, password: String?) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = userRepository.addUser(user, password)
            _uiState.value = if (result.isSuccess) {
                UiState.Success("用户添加成功")
            } else {
                UiState.Error(result.exceptionOrNull()?.message ?: "添加失败")
            }
        }
    }
    
    /**
     * 更新用户
     */
    fun updateUser(user: SambaUser, password: String? = null) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = userRepository.updateUser(user, password)
            _uiState.value = if (result.isSuccess) {
                UiState.Success("用户更新成功")
            } else {
                UiState.Error(result.exceptionOrNull()?.message ?: "更新失败")
            }
        }
    }
    
    /**
     * 删除用户
     */
    fun deleteUser(user: SambaUser) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = userRepository.deleteUser(user)
            _uiState.value = if (result.isSuccess) {
                UiState.Success("用户删除成功")
            } else {
                UiState.Error(result.exceptionOrNull()?.message ?: "删除失败")
            }
        }
    }
    
    /**
     * 切换用户启用状态
     */
    fun toggleUserEnabled(userId: String, enabled: Boolean) {
        viewModelScope.launch {
            val result = userRepository.toggleUserEnabled(userId, enabled)
            _uiState.value = if (result.isSuccess) UiState.Success(if (enabled) "连接已启用" else "连接已停用")
                else UiState.Error(result.exceptionOrNull()?.localizedMessage ?: "更新连接失败")
        }
    }
    
    /**
     * 测试连接
     */
    fun testConnection(user: SambaUser, write: Boolean = false) {
        viewModelScope.launch {
            _uiState.value = UiState.Testing
            val result = if (write) userRepository.testWriteAccess(user) else userRepository.testConnection(user)
            _uiState.value = when (result) {
                is ConnectionTestResult.Success -> UiState.TestSuccess(result.message)
                is ConnectionTestResult.Failure -> UiState.TestFailure(result.error)
            }
        }
    }
    
    /**
     * 搜索用户
     */
    fun searchUsers(query: String) {
        _searchQuery.value = query
    }
    
    /**
     * 导出用户配置
     */
    fun exportUsers(users: List<SambaUser>, callback: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val result = userRepository.exportUsers(users)
            callback(result)
        }
    }
    
    /**
     * 重置UI状态
     */
    fun resetUiState() {
        _uiState.value = UiState.Idle
    }
    
    /**
     * UI状态
     */
    sealed class UiState {
        object Idle : UiState()
        object Loading : UiState()
        object Testing : UiState()
        data class Success(val message: String) : UiState()
        data class Error(val message: String) : UiState()
        data class TestSuccess(val message: String) : UiState()
        data class TestFailure(val message: String) : UiState()
    }
}
