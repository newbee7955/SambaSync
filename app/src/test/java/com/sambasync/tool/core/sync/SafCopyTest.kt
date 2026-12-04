package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class SafCopyTest {
    @Test fun resumesOnlyAfterComparingTheEntirePrefix() = runBlocking {
        val target = ByteArrayOutputStream().apply { write("abc".encodeToByteArray()) }
        val progress = mutableListOf<Long>()
        appendVerifiedContent("abcdef".byteInputStream(), "abc".byteInputStream(), 3, target, 6,
            sha256("abcdef".byteInputStream())) { progress += it }
        assertEquals("abcdef", target.toString("UTF-8"))
        assertEquals(6L, progress.last())
    }

    @Test fun aForeignOrOverlongPrefixLeavesTargetUntouched() = runBlocking {
        for (prefix in listOf("abx", "abcdefg")) {
            val target = ByteArrayOutputStream()
            assertThrows(ReviewRequiredException::class.java) { runBlocking {
                appendVerifiedContent("abcdef".byteInputStream(), prefix.byteInputStream(), prefix.length.toLong(),
                    target, 6, sha256("abcdef".byteInputStream())) {}
            } }
            assertEquals(0, target.size())
        }
    }

    @Test fun emptyContentIsCheckedAndDoesNotProduceATrailingByte() = runBlocking {
        val target = ByteArrayOutputStream()
        appendVerifiedContent("".byteInputStream(), "".byteInputStream(), 0, target, 0, sha256("".byteInputStream())) {}
        assertEquals(0, target.size())
    }

    @Test fun incompleteOwnedFilesDoNotMatchAReceiptUntilTheSizeAndContentAgree() = runBlocking {
        assertNull(contentDigest("ab".byteInputStream(), 3))
        assertNull(contentDigest("abcd".byteInputStream(), 3))
        val expected = sha256("abc".byteInputStream())
        assertEquals(expected, contentDigest("abc".byteInputStream(), 3)?.hash)
        assertNotEquals(expected, contentDigest("xyz".byteInputStream(), 3)?.hash)
        assertEquals(sha256("".byteInputStream()), contentDigest("".byteInputStream(), 0)?.hash)
    }
}
