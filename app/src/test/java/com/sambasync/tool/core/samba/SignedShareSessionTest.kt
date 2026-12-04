package com.sambasync.tool.core.samba

import com.google.gson.Gson
import com.sambasync.tool.data.model.SambaUser
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File

/** Read-only integration check against the explicitly configured, loopback-only Samba fixture. */
class SignedShareSessionTest {
    private data class Fixture(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun signedReadAcceptsBothOptionalAndRequiredServerPolicies() {
        val path = System.getenv("SAMBASYNC_QA_SMB_FIXTURE")
        assumeNotNull(path)
        val fixture = File(requireNotNull(path)).bufferedReader().use { Gson().fromJson(it, Fixture::class.java) }
        require(fixture.host == "127.0.0.1" && fixture.port in 1024..65535 && fixture.share == "qa")
        val user = SambaUser(userAlias = "QA", serverAddress = fixture.host, serverPort = fixture.port,
            defaultSharePath = fixture.share, loginAccount = fixture.user)
        val endpoint = SmbEndpoint.from(user)
        val base = BaseContext(PropertyConfiguration(SambaConnectionPool.signedConfiguration()))
        val context = base.withCredentials(NtlmPasswordAuthenticator(null, fixture.user, fixture.password))
        var verified = false
        val session = BoundSmbSession(user, endpoint, context) { guid ->
            assertEquals(16, guid.size)
            assertTrue(guid.any { it.toInt() != 0 })
            verified = true
        }
        try {
            session.file(endpoint.rootUrl).use { root ->
                root.children().use { it.hasNext() }
            }
            assertTrue("The signed session must verify the server identity before reading", verified)
        } finally {
            session.invalidate()
        }
    }
}
