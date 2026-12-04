package com.sambasync.tool.data.repository

import com.google.gson.Gson
import com.sambasync.tool.core.samba.SambaConnectionPool
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.core.samba.sameEndpoint
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.local.dao.SambaUserDao
import com.sambasync.tool.data.model.*
import jcifs.smb.GuardedSmbHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal suspend fun <T> resultOf(action: suspend () -> T): Result<T> = try {
    Result.success(action())
} catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

@Singleton
class SambaUserRepository @Inject constructor(
    private val userDao: SambaUserDao,
    private val encryptionService: EncryptionService,
    private val connectionPool: SambaConnectionPool,
    private val gson: Gson
) {
    fun getAllUsers() = userDao.getAllUsers()
    fun getEnabledUsers() = userDao.getEnabledUsers()
    suspend fun getUserById(userId: String) = userDao.getUserById(userId)
    fun observeUser(userId: String) = userDao.getUserByIdFlow(userId)
    fun searchUsers(keyword: String) = userDao.searchUsers(keyword)

    suspend fun addUser(user: SambaUser, password: String?): Result<String> = withContext(Dispatchers.IO) {
        resultOf {
            connectionPool.mutate(user.userId) {
                check(userDao.getUserById(user.userId) == null) { "连接已存在" }
                SmbEndpoint.from(user)
                val key = if (user.isAnonymous || password.isNullOrEmpty()) null
                    else encryptionService.encryptPassword(user.userId, password)
                userDao.insertUser(user.copy(passwordKey = key, credentialVersion = 1))
                user.userId
            }
        }
    }

    suspend fun updateUser(user: SambaUser, password: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        resultOf {
            connectionPool.mutate(user.userId, revoke = { changed: Boolean -> changed }) {
                val old = userDao.getUserById(user.userId) ?: error("连接已移除")
                require(old.credentialVersion == user.credentialVersion) { "连接已变更，请重新打开编辑" }
                SmbEndpoint.from(user)
                val credentialsChanged = !user.isAnonymous && !password.isNullOrEmpty()
                val principalChanged = !old.serverAddress.equals(user.serverAddress, true) ||
                    old.serverPort != user.serverPort || old.loginAccount != user.loginAccount || old.isAnonymous != user.isAnonymous
                val changed = !old.sameEndpoint(user) || credentialsChanged || old.isEnabled != user.isEnabled
                val key = when {
                    user.isAnonymous -> null
                    credentialsChanged -> encryptionService.encryptPassword(user.userId, password!!)
                    principalChanged -> null
                    else -> old.passwordKey
                }
                userDao.updateUser(user.copy(passwordKey = key,
                    credentialVersion = old.credentialVersion + if (changed) 1L else 0L,
                    lastTestTime = if (changed) null else old.lastTestTime,
                    lastTestResult = if (changed) null else old.lastTestResult,
                    updateTime = System.currentTimeMillis()))
                if (old.passwordKey != key) old.passwordKey?.let(encryptionService::deletePassword)
                changed
            }
            Unit
        }
    }

    suspend fun deleteUser(user: SambaUser): Result<Unit> = withContext(Dispatchers.IO) {
        resultOf { connectionPool.mutate(user.userId) {
            val stored = userDao.getUserById(user.userId) ?: return@mutate
            userDao.deleteUser(stored)
            stored.passwordKey?.let(encryptionService::deletePassword)
            Unit
        } }
    }

    suspend fun toggleUserEnabled(userId: String, enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        resultOf { connectionPool.mutate(userId) {
            val old = userDao.getUserById(userId) ?: error("连接已移除")
            if (old.isEnabled != enabled) userDao.updateUser(old.copy(isEnabled = enabled,
                credentialVersion = old.credentialVersion + 1, updateTime = System.currentTimeMillis(),
                lastTestTime = null, lastTestResult = null))
        } }
    }

    suspend fun recoverCredentials() = withContext(Dispatchers.IO) {
        connectionPool.underAccountLock {
            encryptionService.prune(userDao.getAllUsers().first().mapNotNull { it.passwordKey }.toSet())
        }
    }

    suspend fun testConnection(user: SambaUser) = probe(user, write = false)
    suspend fun testWriteAccess(user: SambaUser) = probe(user, write = true)

    private suspend fun probe(user: SambaUser, write: Boolean): ConnectionTestResult = withContext(Dispatchers.IO) {
        try {
            val session = connectionPool.open(user.userId, user.credentialVersion)
            val message = connectionPool.submit(session) {
                session.file(session.endpoint.rootUrl).use { root ->
                    GuardedSmbHandle.existing(root, false, true).use { rootHandle ->
                        if (rootHandle.index() == 0L) throw SecurityException("无法确认共享根的文件标识")
                        root.children().use { it.hasNext() }
                        if (write) {
                            val nonce = UUID.randomUUID().toString()
                            val bytes = nonce.encodeToByteArray()
                            val path = SmbEndpoint.child(session.endpoint.rootUrl, ".sambasync-$nonce.part")
                            session.file(path).use { temporary ->
                                GuardedSmbHandle.stage(temporary).use { handle ->
                                    handle.output().write(bytes)
                                    val observed = ByteArray(bytes.size)
                                    DataInputStream(handle.input()).use { input ->
                                        input.readFully(observed)
                                        check(input.read() == -1 && bytes.contentEquals(observed)) { "共享写入核验失败" }
                                    }
                                }
                            }
                        }
                    }
                }
                if (write) "共享读写已验证，SMB 签名已协商，原生加密未验证" else "共享可读，SMB 签名已协商，原生加密未验证"
            }
            connectionPool.submit(session) { userDao.updateTestResult(user.userId, System.currentTimeMillis(), message) }
            ConnectionTestResult.Success(message)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val message = if (e is SecurityException) e.message ?: "连接保护验证失败" else "共享访问失败，请检查地址、认证及权限"
            connectionPool.underAccountLock {
                if (userDao.getUserById(user.userId)?.credentialVersion == user.credentialVersion)
                    userDao.updateTestResult(user.userId, System.currentTimeMillis(), message)
            }
            ConnectionTestResult.Failure(message)
        }
    }

    suspend fun getUserPassword(user: SambaUser): String? = withContext(Dispatchers.IO) {
        connectionPool.underAccountLock {
            val saved = userDao.getUserById(user.userId) ?: throw SecurityException("连接已移除")
            if (saved.credentialVersion != user.credentialVersion || !saved.isEnabled) throw SecurityException("连接已变更或停用")
            saved.passwordKey?.let(encryptionService::decryptPassword)
        }
    }

    suspend fun exportUsers(users: List<SambaUser>): Result<String> = resultOf {
        gson.toJson(users.map { SambaUserExport(it.userAlias, it.serverAddress, it.serverPort, it.loginAccount,
            isAnonymous = it.isAnonymous, defaultSharePath = it.defaultSharePath, isEnabled = it.isEnabled,
            requireEncryption = it.requireEncryption) })
    }

    suspend fun importUsers(json: String, passwordProvider: (String) -> String?): Result<Int> = resultOf {
        val exports = gson.fromJson(json, Array<SambaUserExport>::class.java)
        exports.forEach {
            val user = SambaUser(userAlias = it.userAlias, serverAddress = it.serverAddress, serverPort = it.serverPort,
                loginAccount = it.loginAccount, isAnonymous = it.isAnonymous, defaultSharePath = it.defaultSharePath,
                isEnabled = it.isEnabled, requireEncryption = it.requireEncryption)
            addUser(user, if (user.isAnonymous) null else passwordProvider(user.userId)).getOrThrow()
        }
        exports.size
    }
}
