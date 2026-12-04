package com.sambasync.tool.core.samba

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.local.dao.SambaUserDao
import com.sambasync.tool.data.model.SambaUser
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.GuardedSmbHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

internal fun SambaUser.sameEndpoint(other: SambaUser): Boolean =
    serverAddress.equals(other.serverAddress, ignoreCase = true) && serverPort == other.serverPort &&
        defaultSharePath == other.defaultSharePath && loginAccount == other.loginAccount &&
        isAnonymous == other.isAnonymous && requireEncryption == other.requireEncryption

/** The short final submit and persistent revocation share this gate. Bulk I/O happens outside it. */
@Singleton
class SambaConnectionPool @Inject constructor(
    private val users: SambaUserDao, private val keys: EncryptionService, @ApplicationContext context: Context
) {
    private val gate = Mutex()
    private val sessions = LinkedHashMap<String, BoundSmbSession>(16, .75f, true)
    private val serverBindings = context.getSharedPreferences("smb_server_bindings", Context.MODE_PRIVATE)

    private fun confirmNegotiatedServer(user: SambaUser, guid: ByteArray) {
        if (guid.size != 16 || guid.all { it.toInt() == 0 }) throw SecurityException("无法确认共享服务器身份")
        val key = user.userId + "|" + user.credentialVersion
        val observed = android.util.Base64.encodeToString(guid, android.util.Base64.NO_WRAP)
        synchronized(serverBindings) {
            val saved = serverBindings.getString(key, null)
            if (saved != null && saved != observed) throw SecurityException("服务器身份已变化，请重新绑定连接")
            if (saved == null && !serverBindings.edit().putString(key, observed).commit())
                throw SecurityException("无法保存已验证的服务器身份")
        }
    }

    internal suspend fun <T> mutate(userId: String, revoke: (T) -> Boolean = { true }, change: suspend () -> T): T = gate.withLock {
        var invalidate = true
        try { change().also { invalidate = revoke(it) } } finally { if (invalidate) sessions.remove(userId)?.invalidate() }
    }

    internal suspend fun <T> underAccountLock(action: suspend () -> T): T = gate.withLock { action() }

    suspend fun open(userId: String, expectedVersion: Long? = null): BoundSmbSession = withContext(Dispatchers.IO) {
        gate.withLock {
            val user = current(userId, expectedVersion)
            val cached = sessions[userId]
            if (cached != null && cached.matches(user)) return@withLock cached
            sessions.remove(userId)?.invalidate()
            val endpoint = SmbEndpoint.from(user)
            // Guest/anonymous sessions in this client may bypass per-session message signing.
            if (user.isAnonymous) throw SecurityException("匿名会话无法验证签名，请使用具名账号")
            val account = user.loginAccount?.takeIf(String::isNotBlank) ?: throw SecurityException("请重新认证")
            val password = user.passwordKey?.let(keys::decryptPassword) ?: throw SecurityException("请重新认证")
            val context = BaseContext(PropertyConfiguration(signedConfiguration()))
                .withCredentials(NtlmPasswordAuthenticator(null, account, password))
            if (sessions.size >= 10) sessions.remove(sessions.keys.first())?.invalidate()
            BoundSmbSession(user, endpoint, context) { confirmNegotiatedServer(user, it) }.also { sessions[userId] = it }
        }
    }

    internal suspend fun <T> submit(session: BoundSmbSession, action: suspend () -> T): T = gate.withLock {
        currentCoroutineContext().ensureActive()
        session.check()
        val user = current(session.user.userId, session.user.credentialVersion)
        if (!session.matches(user) || sessions[user.userId] !== session) throw SecurityException("连接已变更，请重新预览")
        action()
    }

    private suspend fun current(id: String, version: Long?): SambaUser {
        val user = users.getUserById(id) ?: throw SecurityException("连接已移除")
        if (!user.isEnabled) throw SecurityException("连接已停用")
        if (version != null && user.credentialVersion != version) throw SecurityException("连接已变更，请重新选择")
        if (user.requireEncryption) throw SecurityException("当前 SMB 客户端无法验证原生加密，请更换连接方案")
        return user
    }

    companion object {
        internal fun signedConfiguration() = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.useSMB2Negotiation", "true")
            setProperty("jcifs.smb.client.signingEnforced", "true")
            setProperty("jcifs.smb.client.ipcSigningEnforced", "true")
            setProperty("jcifs.smb.client.allowGuestFallback", "false")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.smb.client.port139.enabled", "false")
            setProperty("jcifs.smb.client.attrExpirationPeriod", "0")
            setProperty("jcifs.smb.client.connTimeout", "10000")
            setProperty("jcifs.smb.client.responseTimeout", "12000")
            setProperty("jcifs.smb.client.soTimeout", "12000")
            setProperty("jcifs.smb.client.tcpNoDelay", "true")
        }
    }
}

class BoundSmbSession internal constructor(
    val user: SambaUser, val endpoint: SmbEndpoint, private val context: CIFSContext,
    private val confirmServer: (ByteArray) -> Unit
) {
    @Volatile private var valid = true

    internal fun matches(other: SambaUser): Boolean = valid && user.credentialVersion == other.credentialVersion &&
        user.passwordKey == other.passwordKey && user.sameEndpoint(other)

    internal fun check() {
        if (!valid) throw SecurityException("连接已失效，请重新连接")
    }

    internal fun invalidate() {
        valid = false
        runCatching { context.close() }
    }

    /** Fail closed on guest/downgraded sessions, DFS redirection and visible reparse points. */
    internal fun file(url: String): SmbFile {
        check()
        val path = endpoint.resolve(url)
        val pins = mutableListOf<GuardedSmbHandle>()
        val file = object : SmbFile(path, context) {
            override fun close() {
                try { super.close() } finally {
                    pins.asReversed().forEach { runCatching { it.close() } }
                    pins.clear()
                }
            }
        }
        try {
            file.treeHandle.use { tree ->
                if (!tree.connectedShare.equals(endpoint.root.first(), true))
                    throw SecurityException("连接到的共享名称与配置不一致，请核对共享名")
                if (!file.serverWithDfs.equals(file.server, true))
                    throw SecurityException("共享连接被重定向到其他服务器，请直接配置目标服务器和共享名")
            }
            confirmServer(GuardedSmbHandle.signedServerId(file))
            // Pin every ancestor while the object is in use. Its directory entry cannot be replaced.
            val components = path.substringAfter("://").substringAfter('/').trimEnd('/').split('/')
            var current = "smb://" + path.substringAfter("://").substringBefore('/') + "/" + components.first() + "/"
            for (part in components.drop(1).dropLast(1)) {
                current = SmbEndpoint.child(current, part)
                SmbFile(current, context).use { pins.add(GuardedSmbHandle.existing(it, false, true)) }
            }
            check()
            return file
        } catch (e: Throwable) {
            file.close()
            throw e
        }
    }
}
