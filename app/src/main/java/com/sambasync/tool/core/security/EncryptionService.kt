package com.sambasync.tool.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 加密服务
 * 使用Jetpack Security实现AES256-GCM加密存储
 * 对应设计文档3.1.3节的安全机制设计
 */
@Singleton
class EncryptionService @Inject constructor(
    @ApplicationContext private val context: Context
) {
    
    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }
    
    private val encryptedPrefs: SharedPreferences by lazy {
        EncryptedSharedPreferences.create(
            context,
            ENCRYPTED_PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }
    
    /**
     * 加密并存储密码
     * @param userId 用户ID
     * @param password 明文密码
     * @return 密码存储的key
     */
    fun encryptPassword(userId: String, password: String): String {
        val passwordKey = generatePasswordKey(userId)
        encryptedPrefs.edit().putString(passwordKey, password).apply()
        return passwordKey
    }
    
    /**
     * 获取解密后的密码
     * @param passwordKey 密码存储的key
     * @return 明文密码，如果不存在返回null
     */
    fun decryptPassword(passwordKey: String): String? {
        return encryptedPrefs.getString(passwordKey, null)
    }
    
    /**
     * 删除密码
     * @param passwordKey 密码存储的key
     */
    fun deletePassword(passwordKey: String) {
        encryptedPrefs.edit().remove(passwordKey).apply()
    }
    
    /**
     * 更新密码
     * @param passwordKey 密码存储的key
     * @param newPassword 新密码
     */
    fun updatePassword(passwordKey: String, newPassword: String) {
        encryptedPrefs.edit().putString(passwordKey, newPassword).apply()
    }
    
    /**
     * 检查密码是否存在
     * @param passwordKey 密码存储的key
     */
    fun hasPassword(passwordKey: String): Boolean {
        return encryptedPrefs.contains(passwordKey)
    }
    
    /**
     * 清空所有加密数据（谨慎使用）
     */
    fun clearAll() {
        encryptedPrefs.edit().clear().apply()
    }
    
    /**
     * 生成密码存储的key
     */
    private fun generatePasswordKey(userId: String): String {
        return "${PASSWORD_KEY_PREFIX}${userId}"
    }
    
    companion object {
        private const val ENCRYPTED_PREFS_FILE = "encrypted_prefs"
        private const val PASSWORD_KEY_PREFIX = "pwd_"
    }
}
