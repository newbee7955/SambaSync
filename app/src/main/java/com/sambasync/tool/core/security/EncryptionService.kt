package com.sambasync.tool.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EncryptionService @Inject constructor(@ApplicationContext private val context: Context) {
    private val registry = context.getSharedPreferences("credential_stores", Context.MODE_PRIVATE)
    private val openStores = mutableMapOf<String, SharedPreferences>()

    @Synchronized private fun store(id: String): SharedPreferences = openStores.getOrPut(id) {
        val master = if (id == "legacy") MasterKey.Builder(context) else MasterKey.Builder(context, "sambasync_$id")
        EncryptedSharedPreferences.create(context, if (id == "legacy") "encrypted_prefs" else "encrypted_prefs_$id",
            master.setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    /** A re-entered password gets a fresh store/key if restore made the former device key unusable. */
    fun encryptPassword(userId: String, password: String): String {
        val current = registry.getString("active", "primary") ?: "primary"
        val (id, vault) = try { current to store(current) } catch (_: Exception) {
            val replacement = UUID.randomUUID().toString()
            val fresh = store(replacement)
            val known = registry.getStringSet("stores", setOf("primary")).orEmpty() + current + replacement
            if (!registry.edit().putString("active", replacement).putStringSet("stores", known).commit())
                throw IOException("凭据存储未能保存")
            replacement to fresh
        }
        val key = "pwd2:$id:$userId:${UUID.randomUUID()}"
        if (!vault.edit().putString(key, password).commit()) throw IOException("凭据未能保存")
        return key
    }

    private fun storeFor(key: String) = if (key.startsWith("pwd2:")) key.substringAfter(':').substringBefore(':') else "legacy"

    fun decryptPassword(passwordKey: String): String = try {
        store(storeFor(passwordKey)).getString(passwordKey, null) ?: throw SecurityException("凭据已失效")
    } catch (e: Exception) { throw SecurityException("设备密钥不可用，请重新认证", e) }

    /** Cleanup is idempotent. If an old restored vault is unreadable, a fresh login still succeeds. */
    fun deletePassword(passwordKey: String) {
        runCatching { store(storeFor(passwordKey)).edit().remove(passwordKey).commit() }
    }

    /** Called under the same mutation lock as account changes; no in-flight new key can be removed. */
    fun prune(liveKeys: Set<String>) {
        val stores = registry.getStringSet("stores", setOf("primary")).orEmpty() + liveKeys.map(::storeFor) + "legacy"
        for (id in stores) {
            // Opening an absent legacy vault creates keys unnecessarily.
            if (id == "legacy" && !java.io.File(context.applicationInfo.dataDir, "shared_prefs/encrypted_prefs.xml").exists()) continue
            runCatching {
                val vault = store(id)
                val unused = vault.all.keys.filter { (it.startsWith("pwd2:") || it.startsWith("pwd2_") || it.startsWith("pwd_")) && it !in liveKeys }
                if (unused.isNotEmpty()) {
                    val edit = vault.edit()
                    unused.forEach(edit::remove)
                    edit.commit()
                }
            }
        }
    }
}
