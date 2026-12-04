package com.sambasync.tool.core.samba

import com.google.gson.Gson
import com.sambasync.tool.data.model.SambaUser
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.GuardedSmbHandle
import jcifs.smb.NtlmPasswordAuthenticator
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File

/** Read-only opt-in check against the local QA share's populated "thumbs" directory. */
class SignedDirectoryReadbackTest {
    private data class Fixture(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun multipleSignedBatchesReturnTheSameIdsAndMetadataAsTheGuardedFileHandles() {
        val configPath = System.getenv("SAMBASYNC_QA_DIRECTORY_FIXTURE")
        assumeNotNull(configPath)
        val fixture = File(requireNotNull(configPath)).bufferedReader().use { Gson().fromJson(it, Fixture::class.java) }
        require(fixture.host == "127.0.0.1" && fixture.port in 1024..65535 && fixture.share == "qa")
        val user = SambaUser(userAlias = "QA", serverAddress = fixture.host, serverPort = fixture.port,
            defaultSharePath = "qa/thumbs", loginAccount = fixture.user)
        val endpoint = SmbEndpoint.from(user)
        val properties = SambaConnectionPool.signedConfiguration().apply { setProperty("jcifs.smb.client.listSize", "1400") }
        val context = BaseContext(PropertyConfiguration(properties))
            .withCredentials(NtlmPasswordAuthenticator(null, fixture.user, fixture.password))
        val session = BoundSmbSession(user, endpoint, context) { guid -> assertTrue(guid.size == 16 && guid.any { it.toInt() != 0 }) }
        try {
            session.file(endpoint.rootUrl).use { dir ->
                val expected = dir.children().use { entries ->
                    buildSet { while (entries.hasNext()) entries.next().use { add(it.name.removeSuffix("/")) } }
                }
                val names = mutableSetOf<String>()
                var batches = 0
                GuardedSmbHandle.directory(dir).use { cursor ->
                    while (true) {
                        val page = cursor.nextDirectoryBatch()
                        if (page.isEmpty()) break
                        batches++
                        for (entry in page) {
                            if (entry.name == "." || entry.name == "..") continue
                            assertTrue(names.add(entry.name))
                            assertFalse(entry.isReparsePoint)
                            assertNotEquals(0L, entry.fileId)
                            val path = SmbEndpoint.child(endpoint.rootUrl, entry.name, entry.isDirectory)
                            session.file(path).use { child ->
                                GuardedSmbHandle.existing(child, false, entry.isDirectory).use { handle ->
                                    assertEquals(handle.index(), entry.fileId)
                                    assertEquals(handle.modifiedAt(), entry.modifiedAt)
                                    if (!entry.isDirectory) assertEquals(handle.initialSize(), entry.size)
                                }
                            }
                        }
                    }
                }
                assertTrue("Fixture must span more than one SMB directory response", batches > 1)
                assertEquals(expected, names)
            }
        } finally { session.invalidate() }
    }
}
