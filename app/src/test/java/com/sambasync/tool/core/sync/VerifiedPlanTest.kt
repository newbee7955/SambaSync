package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.*
import com.sambasync.tool.data.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class VerifiedPlanTest {
    private val task = SyncTask(taskName = "test", associatedUserId = "u", localFolderPath = "",
        remoteFolderPath = "share", syncDirection = SyncDirection.BIDIRECTIONAL,
        conflictStrategy = ConflictStrategy.PREFER_LOCAL, compareStrategy = FileCompareStrategy.STRICT,
        lastSyncTime = Long.MAX_VALUE, deleteSyncEnabled = true)
    private val phone = TestStore("phone")
    private val nas = TestStore("nas")

    @Test fun firstScanIncludesOldFilesAndNeverOverwritesDifferentNamesakes() = runBlocking {
        phone.file("old.jpg", "one")
        phone.file("both.txt", "aa")
        nas.file("both.txt", "bb")
        for (direction in SyncDirection.entries) {
            val plan = plan(task.copy(syncDirection = direction))
            assertEquals(if (direction == SyncDirection.REMOTE_TO_LOCAL) "SKIP" else "UPLOAD",
                plan.getValue("old.jpg").action)
            val conflict = plan.getValue("both.txt")
            assertEquals("CONFLICT", conflict.action)
            assertNotEquals(conflict.relativePath, conflict.targetPath)
        }
    }

    @Test fun incompleteOrAmbiguousDirectoriesAbortTheWholePlan() = runBlocking {
        phone.file("a.txt", "a")
        nas.dir("missing")
        nas.unreadable = "missing"
        assertThrows(IOException::class.java) { runBlocking { plan() } }
        nas.unreadable = null
        nas.file("A.txt", "a")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { plan() } }
        Unit
    }

    @Test fun directoriesOnOneSideCannotBeMistakenForMissingFiles() = runBlocking {
        phone.dir("report")
        nas.file("report", "a")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { plan() } }
        Unit
    }

    @Test fun aFilteredCounterpartIsNeverTreatedAsADeletionOrMissingTarget() = runBlocking {
        phone.file("a.txt", "x")
        nas.file("a.txt", "too long")
        nas.file("secret/b.txt", "a")
        val plan = plan(task.copy(fileFilterRules = """{"maxFileSize":3,"excludePathPatterns":["^secret/"]}"""))
        assertTrue(plan.isEmpty())
    }

    @Test fun strictActuallyReadsBothSidesAndUnreadableContentIsMarked() = runBlocking {
        phone.file("a", "a")
        nas.file("a", "b")
        assertEquals("CONFLICT", plan().getValue("a").action)
        nas.failRead = "a"
        val item = plan().getValue("a")
        assertEquals("CONFLICT", item.action)
        assertEquals("UNVERIFIED", item.verification)
        assertEquals(listOf("SKIP"), item.allowedActions)
    }

    @Test fun strictScanStopsAtTheFirstByteBeyondTheReportedSize() = runBlocking {
        val added = ByteArray(256 * 1024)
        for (size in listOf(0, 3, 64 * 1024)) {
            phone.file("growing.log", "x".repeat(size))
            val stream = added.inputStream()
            val changed = object : SyncStore by phone {
                override suspend fun readObserved(path: String, entry: StoreEntry) = stream
            }
            assertThrows(ReviewRequiredException::class.java) { runBlocking {
                FileComparator.plan(task, changed, nas, emptyMap())
            } }
            assertEquals("bytes consumed for a $size-byte observation", size + 1, added.size - stream.available())
        }
    }

    @Test fun executionUsesThePreviewLengthWhenTheProviderReportsAnUnknownSize() = runBlocking {
        phone.file("growing.log", "abc")
        phone.entries["growing.log"] = phone.entries.getValue("growing.log").copy(size = -1)
        val item = plan().getValue("growing.log")
        assertEquals(3L, item.localSize)
        val added = ByteArray(256 * 1024)
        val stream = added.inputStream()
        val changed = object : SyncStore by phone {
            override suspend fun readObserved(path: String, entry: StoreEntry) = stream
        }
        assertThrows(ReviewRequiredException::class.java) { runBlocking {
            VerifiedOperation.apply(task, item, changed, nas)
        } }
        assertEquals(4, added.size - stream.available())
        assertEquals(0, nas.writes)
        // An unknown-size document that still matches its preview remains transferable.
        VerifiedOperation.apply(task, item, phone, nas)
        assertArrayEquals("abc".encodeToByteArray(), nas.bytes.getValue("growing.log"))
    }

    @Test fun finalReadbackAlsoUsesTheApprovedLengthWhenTargetMetadataHasNoSize() = runBlocking {
        phone.file("new.txt", "abc")
        val item = plan().getValue("new.txt")
        val changedBytes = ByteArray(128 * 1024)
        val stream = changedBytes.inputStream()
        val changedTarget = object : SyncStore by nas {
            override suspend fun stat(path: String) = nas.stat(path)?.copy(size = -1)
            override suspend fun statObserved(path: String, entry: StoreEntry) = stat(path)
            override suspend fun readObserved(path: String, entry: StoreEntry) = stream
        }
        assertThrows(ReviewRequiredException::class.java) { runBlocking {
            VerifiedOperation.apply(task, item, phone, changedTarget)
        } }
        assertEquals(1, nas.writes)
        assertEquals(4, changedBytes.size - stream.available())
    }

    @Test fun fastMetadataSkipCannotSeedADeletionBaseline() = runBlocking {
        phone.file("a", "a")
        nas.file("a", "b")
        val item = plan(task.copy(compareStrategy = FileCompareStrategy.FAST)).getValue("a")
        assertEquals("SKIP", item.action)
        assertNull(item.localHash)
        assertNull(item.remoteHash)
        assertEquals(0, phone.reads + nas.reads)
    }

    @Test fun deleteRequiresUnchangedSurvivorAndIsBoundToTheDirection() = runBlocking {
        phone.file("a", "s")
        val baseline = mapOf("a" to sha256("s".byteInputStream()))
        assertEquals("DELETE_LOCAL", plan(baseline = baseline).getValue("a").action)
        assertEquals("UPLOAD", plan(task.copy(syncDirection = SyncDirection.LOCAL_TO_REMOTE), baseline).getValue("a").action)
        phone.file("a", "changed")
        assertEquals("CONFLICT", plan(baseline = baseline).getValue("a").action)
    }

    @Test fun keepBothReservesTheVisibleNameAndRetryDoesNotWriteAgain() = runBlocking {
        phone.file("a.txt", "new")
        nas.file("a.txt", "old")
        nas.file("a (手机副本).txt", "another")
        val conflict = plan().getValue("a.txt")
        assertEquals("a (手机副本 2).txt", conflict.targetPath)
        val keep = conflict.copy(action = "KEEP_BOTH")
        VerifiedOperation.apply(task, keep, phone, nas)
        VerifiedOperation.apply(task, keep.copy(recovery = true), phone, nas)
        assertEquals("old", nas.bytes.getValue("a.txt").decodeToString())
        assertEquals("new", nas.bytes.getValue(keep.targetPath).decodeToString())
        assertEquals(1, nas.writes)
    }

    @Test fun recoveredReceiptVerifiesExistingBytesWithoutCountingAnotherCopy() = runBlocking {
        val content = "verified payload"
        phone.file("album/a.txt", content)
        val item = plan().getValue("album/a.txt")
        VerifiedOperation.apply(task, item, phone, nas)

        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(totalBytes = item.size, totalFiles = 1), frames::add)
        tracker.beginFile(item.relativePath, item.action, item.size)
        val destination = object : SyncStore by nas {
            override suspend fun readObserved(path: String, entry: StoreEntry): InputStream {
                assertEquals(SyncTransferPhase.VERIFYING, frames.last().phase)
                assertEquals(item.size, frames.last().fileBytes)
                assertEquals(0L, frames.last().committedBytes)
                return nas.readObserved(path, entry)
            }
        }
        VerifiedOperation.apply(task, item.copy(recovery = true), phone, destination, tracker)
        assertArrayEquals(content.encodeToByteArray(), nas.bytes.getValue("album/a.txt"))
        assertEquals(1, nas.writes)
        assertTrue(frames.none { it.phase == SyncTransferPhase.TRANSFERRING || it.copiedThisAttempt != 0L })
        assertEquals(100, frames.last().filePercent)
    }

    @Test fun sourcePreflightAndDestinationReadbackAreSeparatedFromActualCopyWrites() = runBlocking {
        val content = "original bytes ".repeat(10_000)
        phone.file("a", content)
        val item = plan().getValue("a")
        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(totalBytes = item.size, totalFiles = 1), frames::add)
        tracker.beginFile(item.relativePath, item.action, item.size)
        val sourcePhases = mutableListOf<SyncTransferPhase>()
        val source = object : SyncStore by phone {
            override suspend fun readObserved(path: String, entry: StoreEntry): InputStream {
                sourcePhases += frames.last().phase
                return phone.readObserved(path, entry)
            }
        }
        val target = object : SyncStore by nas {
            override suspend fun readObserved(path: String, entry: StoreEntry): InputStream {
                assertEquals(SyncTransferPhase.VERIFYING, frames.last().phase)
                assertEquals(item.size, frames.last().copiedThisAttempt)
                assertEquals(0L, frames.last().committedBytes)
                return nas.readObserved(path, entry)
            }
        }
        VerifiedOperation.apply(task, item, source, target, tracker)
        assertEquals(listOf(SyncTransferPhase.PREPARING, SyncTransferPhase.VERIFYING), sourcePhases)
        assertTrue(frames.any { it.phase == SyncTransferPhase.TRANSFERRING && it.fileBytes in 1 until item.size })
        assertEquals(content, nas.bytes.getValue("a").decodeToString())
        assertEquals(item.size, frames.last().copiedThisAttempt)
    }

    @Test fun changedSourceOrUnownedMatchingDestinationRequiresReview() = runBlocking {
        phone.file("a", "a")
        val item = plan().getValue("a")
        phone.file("a", "b")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { VerifiedOperation.apply(task, item, phone, nas) } }
        phone.file("a", "a")
        nas.file("a", "a")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { VerifiedOperation.apply(task, item.copy(recovery = true), phone, nas) } }
        assertEquals(0, nas.writes)
    }

    @Test fun onlyExactVerifiedDeleteReceiptCanReconcileAnAbsentTarget() = runBlocking {
        phone.file("a", "s")
        val candidate = plan(baseline = mapOf("a" to sha256("s".byteInputStream()))).getValue("a")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { VerifiedOperation.apply(task, candidate, phone, nas) } }
        val item = candidate.copy(deletionApproved = true)
        VerifiedOperation.apply(task, item, phone, nas)
        VerifiedOperation.apply(task, item.copy(recovery = true), phone, nas)
        phone.file("a", "a different file")
        assertThrows(ReviewRequiredException::class.java) { runBlocking { VerifiedOperation.apply(task, item.copy(recovery = true), phone, nas) } }
        assertEquals(1, phone.deletes)
    }

    @Test fun fullScanIncludesTheLastOfMoreThanAThousandEntries() = runBlocking {
        repeat(1010) { phone.file("p$it", "$it") }
        assertEquals(1010, plan().size)
    }

    @Test fun syntheticTenThousandFileStrictPlan() = runBlocking {
        val baseline = mutableMapOf<String, String>()
        repeat(10_000) { index ->
            val path = "album" + (index / 100) + "/photo-" + index
            val initial = "verified-original-$index"
            nas.file(path, initial)
            phone.file(path, if (index % 100 == 0) "changed-$index" else initial)
            baseline[path] = sha256(initial.byteInputStream())
        }
        val start = System.nanoTime()
        val result = plan(baseline = baseline)
        val millis = (System.nanoTime() - start) / 1_000_000
        val counts = result.values.groupingBy { it.action }.eachCount()
        assertEquals(10_000, result.size)
        assertEquals(mapOf("SKIP" to 9_900, "UPLOAD" to 100), counts)
        assertEquals(20_000, phone.reads + nas.reads)
        println("Synthetic strict plan: 10000 files on each endpoint, 100 directories, " +
            "20000 content reads, 9900 equal and 100 uploads in $millis ms")
    }

    @Test fun cancellationBeforePublicationLeavesTheOriginalAndCanRetry() = runBlocking {
        phone.file("file", "old")
        nas.file("file", "old")
        val baseline = mapOf("file" to sha256("old".byteInputStream()))
        phone.file("file", "updated")
        val item = plan(baseline = baseline).getValue("file")
        assertThrows(kotlinx.coroutines.CancellationException::class.java) { runBlocking {
            VerifiedOperation.apply(task, item, phone, nas, beforeCommit = {
                throw kotlinx.coroutines.CancellationException("interrupted")
            })
        } }
        assertEquals("old", nas.bytes.getValue("file").decodeToString())
        VerifiedOperation.apply(task, item.copy(recovery = true), phone, nas)
        assertEquals("updated", nas.bytes.getValue("file").decodeToString())
    }

    @Test fun lostPublicationAcknowledgementIsReconciledFromOperationEvidence() = runBlocking {
        phone.file("file", "after")
        val item = plan().getValue("file")
        nas.loseAcknowledgement = true
        assertThrows(IOException::class.java) { runBlocking { VerifiedOperation.apply(task, item, phone, nas) } }
        assertEquals("after", nas.bytes.getValue("file").decodeToString())
        VerifiedOperation.apply(task, item.copy(recovery = true), phone, nas)
        assertEquals(1, nas.writes)
    }

    @Test fun concurrentTasksDoNotPublishTwiceToTheSameName() = runBlocking {
        phone.file("target", "one verified source")
        val first = plan().getValue("target")
        val otherTask = task.copy(taskId = "another-task")
        val second = plan(otherTask).getValue("target")
        val attempts = listOf(task to first, otherTask to second).map { (config, item) ->
            async(Dispatchers.Default) { runCatching { VerifiedOperation.apply(config, item, phone, nas) } }
        }.awaitAll()
        assertEquals(1, attempts.count { it.isSuccess })
        assertTrue(attempts.single { it.isFailure }.exceptionOrNull() is ReviewRequiredException)
        assertEquals(1, nas.writes)
    }

    @Test fun ambiguousOrPlatformReservedNamesCannotBecomeRelativeDestinations() {
        for (unsafe in listOf("../a", "a/../b", "/a", "C:/test", "a\\b", "a%2fb", "CON.txt", "A".repeat(256))) {
            assertThrows(unsafe, ReviewRequiredException::class.java) { checkedPath(unsafe) }
        }
    }

    private suspend fun plan(config: SyncTask = task, baseline: Map<String,String> = emptyMap()) =
        FileComparator.plan(config, phone, nas, baseline).associateBy { it.relativePath }

    private class TestStore(override val identity: String) : SyncStore {
        val entries = mutableMapOf<String,StoreEntry>()
        val bytes = mutableMapOf<String,ByteArray>()
        val receipts = mutableMapOf<String,Pair<String,String?>>()
        var unreadable: String? = null
        var failRead: String? = null
        var reads = 0
        var writes = 0
        var deletes = 0
        var loseAcknowledgement = false
        override val canReplace = true
        override val canDelete = true
        fun dir(path: String) {
            if (path.isNotEmpty()) entries[path] = StoreEntry(path.substringAfterLast('/'), true, 0, 1, path)
        }
        fun file(path: String, value: String) {
            dir(path.substringBeforeLast('/', ""))
            bytes[path] = value.encodeToByteArray()
            entries[path] = StoreEntry(path.substringAfterLast('/'), false, bytes.getValue(path).size.toLong(), 1, path)
        }
        override suspend fun children(parent: String): List<StoreEntry> {
            if (parent == unreadable) throw IOException("offline")
            return entries.filterKeys { it.substringBeforeLast('/', "") == parent }.values.toList()
        }
        override suspend fun stat(path: String) = entries[path]
        override suspend fun read(path: String): InputStream {
            if (failRead == path) throw IOException("unavailable")
            reads++
            return bytes.getValue(path).inputStream()
        }
        override suspend fun put(path:String, expected:StoreEntry?, expectedHash:String?, sourceHash:String,
            size:Long, operationId:String, openSource:suspend ()->InputStream, checkSource:suspend ()->Unit,
            onProgress:CopyProgress, commitGuard:suspend (suspend ()->Unit)->Unit) {
            val stage = ByteArrayOutputStream()
            openSource().use { input ->
                appendVerifiedContent(input, byteArrayOf().inputStream(), 0, stage, size, sourceHash, onProgress)
            }
            val value = stage.toByteArray()
            checkSource()
            commitGuard {
                if (stat(path) != expected) throw ReviewRequiredException("destination changed")
                file(path, value.decodeToString())
                writes++
                receipts[operationId] = path to sourceHash
            }
            if (loseAcknowledgement) throw IOException("lost acknowledgement")
        }
        override suspend fun remove(path:String, expected:StoreEntry, expectedHash:String, alsoCheck:suspend ()->Unit,
            operationId:String, commitGuard:suspend (suspend ()->Unit)->Unit) {
            alsoCheck()
            commitGuard {
                entries.remove(path)
                bytes.remove(path)
                deletes++
                receipts[operationId] = path to null
            }
        }
        override suspend fun committed(path: String, operationId: String, hash: String?) =
            receipts[operationId] == path to hash
    }
}
