package com.sambasync.tool.core.samba

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import java.nio.file.Files

class TransferSafetyTest {
    @Test fun endpointKeepsUnicodeNamesInsideConfiguredShareAndPort() {
        val endpoint = SmbEndpoint.of("NAS", 1445, "/photos/family")
        assertEquals("smb://nas:1445/photos/family/宝宝 1.jpg", endpoint.resolve("smb://NAS:1445/photos/family/宝宝 1.jpg"))
        listOf("smb://other:1445/photos/family/x", "smb://nas:445/photos/family/x",
            "smb://nas:1445/photos/family2/x", "smb://user@nas:1445/photos/family/x",
            "smb://nas:1445/photos/family/../notes", "smb://nas:1445/photos/family/%252fetc").forEach {
            assertThrows(SecurityException::class.java) { endpoint.resolve(it) }
        }
        assertThrows(SecurityException::class.java) { SmbEndpoint.of("nas", 445, "/") }
    }

    @Test fun nestedOrAmbiguousNamesAreRejected() {
        listOf(".", "..", "NUL.txt", "a.", "a ", "a:b", "/a", "a\\b", "a?ip=1", "a%2fb", "x\u0000").forEach {
            assertThrows(SecurityException::class.java) { SmbEndpoint.validateName(it) }
        }
    }

    @Test fun boundedCopyVerifiesEmptyTruncatedAndOversizedSources() = runBlocking {
        val out = ByteArrayOutputStream()
        assertEquals(0L, copyChecked(byteArrayOf().inputStream(), out, 0L, 0L).bytes)
        assertThrows(IOException::class.java) { runBlocking { copyChecked("abc".byteInputStream(), out, 4L, 4L) } }
        assertThrows(IOException::class.java) { runBlocking { copyChecked("abcd".byteInputStream(), out, 3L) } }
        assertTrue(out.size() <= 3 + 3)
    }

    @Test fun cancellationDuringTransferPropagates() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                copyChecked(ByteArray(256 * 1024).inputStream(), ByteArrayOutputStream(), Long.MAX_VALUE,
                    check = { throw CancellationException("stop") })
            }
        }
    }

    @Test fun progressReportsAtMostOncePerSecondAndOnceAtCompletion() {
        val clock = ProgressGate()
        val times = (0L..2150L step 10).filter { clock.due(it) }
        assertEquals(listOf(0L, 1000L, 2000L), times)
    }

    @Test fun legacyDownloadsCannotPublishOutsideAnAppOwnedDirectory() {
        val base = Files.createTempDirectory("smb-target-test").toFile().canonicalFile
        val allowed = File(base, "cache").apply { check(mkdir()) }
        try {
            requirePrivateTarget(File(allowed, "photo.jpg"), listOf(allowed))
            assertThrows(SecurityException::class.java) { requirePrivateTarget(File(base, "cache2/photo.jpg"), listOf(allowed)) }
            assertThrows(SecurityException::class.java) { requirePrivateTarget(File(allowed, "../outside"), listOf(allowed)) }
            assertThrows(SecurityException::class.java) { requirePrivateTarget(allowed, listOf(allowed)) }
        } finally { allowed.delete(); base.delete() }
    }

    @Test fun aReadableLegacyUploadStillNeedsAnAuthorizedRoot() {
        val root = Files.createTempDirectory("smb-source-test").toFile().canonicalFile
        val allowed = File(root, "selected").apply { check(mkdir()) }
        val outside = File(root, "outside.txt").apply { writeText("outside") }
        val inside = File(allowed, "image.jpg").apply { writeText("inside") }
        try {
            assertEquals(inside, requirePrivateSource(inside, listOf(allowed)))
            assertThrows(SecurityException::class.java) { requirePrivateSource(outside, listOf(allowed)) }
            assertThrows(SecurityException::class.java) { requirePrivateSource(allowed, listOf(allowed)) }
        } finally { inside.delete(); outside.delete(); allowed.delete(); root.delete() }
    }
}
