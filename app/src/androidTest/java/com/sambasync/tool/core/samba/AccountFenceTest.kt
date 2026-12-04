package com.sambasync.tool.core.samba

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.repository.SambaUserRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccountFenceTest {
    @Test fun rotationRevocationAndEndpointChangesInvalidateSubmittedAndQueuedCredentials() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val keys = EncryptionService(context)
        val pool = SambaConnectionPool(db.sambaUserDao(), keys, context)
        val accounts = SambaUserRepository(db.sambaUserDao(), keys, pool, Gson())
        val initial = SambaUser(userAlias = "测试连接", serverAddress = "127.0.0.1", defaultSharePath = "qa", loginAccount = "fixture")
        try {
            accounts.addUser(initial, "fixture-first").getOrThrow()
            val stored = accounts.getUserById(initial.userId)!!
            val first = pool.open(stored.userId, stored.credentialVersion)
            accounts.updateUser(stored.copy(userAlias = "改名")).getOrThrow()
            assertSame(first, pool.open(stored.userId, stored.credentialVersion))
            accounts.updateUser(stored, "fixture-next").getOrThrow()
            val rotated = accounts.getUserById(initial.userId)!!
            assertNotEquals(stored.passwordKey, rotated.passwordKey)
            assertTrue(rotated.credentialVersion > stored.credentialVersion)
            assertEquals("fixture-next", keys.decryptPassword(rotated.passwordKey!!))
            assertTrue(runCatching { keys.decryptPassword(stored.passwordKey!!) }.exceptionOrNull() is SecurityException)
            assertTrue(runCatching { pool.submit(first) { error("stale submission") } }.exceptionOrNull() is SecurityException)

            val current = pool.open(rotated.userId, rotated.credentialVersion)
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val earlier = async { pool.submit(current) { started.complete(Unit); finish.await(); "submitted" } }
            started.await()
            val revoke = async { accounts.toggleUserEnabled(rotated.userId, false).getOrThrow() }
            finish.complete(Unit)
            assertEquals("submitted", earlier.await())
            revoke.await()
            assertTrue(runCatching { pool.open(rotated.userId, rotated.credentialVersion) }.exceptionOrNull() is SecurityException)
            assertTrue(runCatching { pool.submit(current) { error("late submission") } }.exceptionOrNull() is SecurityException)
            accounts.toggleUserEnabled(rotated.userId, true).getOrThrow()
            val enabled = accounts.getUserById(initial.userId)!!
            accounts.updateUser(enabled.copy(serverAddress = "localhost")).getOrThrow()
            val changed = accounts.getUserById(initial.userId)!!
            assertNull(changed.passwordKey)
            assertTrue(runCatching { pool.open(changed.userId) }.exceptionOrNull() is SecurityException)
            accounts.updateUser(changed.copy(requireEncryption = true), "fixture-reentered").getOrThrow()
            assertTrue(runCatching { pool.open(changed.userId) }.exceptionOrNull()?.message?.contains("加密") == true)
        } finally {
            accounts.getUserById(initial.userId)?.let { accounts.deleteUser(it).getOrThrow() }
            db.close()
        }
    }
}
