package com.sambasync.tool.core.samba;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class ThumbnailRangeReaderTest {
    @Test public void seeksToTheEndOfALargeVideoWithoutTransferringTheMiddle() throws IOException {
        long size = (1L << 34) + 17;
        long[] request = {-1};
        int[] transferred = {0};
        ThumbnailRangeReader reader = new ThumbnailRangeReader(size, 128 * 1024, () -> {}, (pos, bytes, off, count) -> {
            request[0] = pos;
            transferred[0] += count;
            for (int i = 0; i < count; i++) bytes[off + i] = (byte) (pos + i);
            return count;
        });
        byte[] buffer = new byte[6];
        assertEquals(4, reader.readAt(size - 4, buffer, 1, 5));
        assertArrayEquals(new byte[] {0, 13, 14, 15, 16, 0}, buffer);
        assertEquals(size - 4, request[0]);
        assertEquals(4, transferred[0]);
        assertEquals(-1, reader.readAt(size, buffer, 0, 1));
        assertEquals(0, reader.readAt(size, buffer, 0, 0));
    }

    @Test public void repeatedSmallReadsReuseBytesAndEverySeekSharesOneBudget() throws IOException {
        AtomicInteger transferred = new AtomicInteger();
        ThumbnailRangeReader reader = new ThumbnailRangeReader(1L << 32, 4096, () -> {}, (pos, bytes, off, count) -> {
            transferred.addAndGet(count);
            return count;
        });
        byte[] buffer = new byte[8];
        assertEquals(8, reader.readAt(0, buffer, 0, 8));
        int firstFetch = transferred.get();
        assertEquals(8, reader.readAt(3, buffer, 0, 8));
        assertEquals(firstFetch, transferred.get());
        assertThrows(IOException.class, () -> reader.readAt(1L << 31, buffer, 0, 8));
        assertEquals(4096, transferred.get());
    }

    @Test public void cancellationDuringOneNetworkReadPreventsTheNextChunk() {
        AtomicBoolean active = new AtomicBoolean(true);
        AtomicInteger transferred = new AtomicInteger();
        ThumbnailRangeReader reader = new ThumbnailRangeReader(1L << 32, 4 << 20, () -> {
            if (!active.get()) throw new CancellationException();
        }, (pos, bytes, off, count) -> {
            transferred.addAndGet(count);
            active.set(false);
            return count;
        });
        byte[] twoChunks = new byte[128 * 1024];
        assertThrows(CancellationException.class, () -> reader.readAt(0, twoChunks, 0, twoChunks.length));
        assertTrue(transferred.get() > 0 && transferred.get() <= 64 * 1024);
        assertThrows(CancellationException.class, () -> reader.readAt(0, twoChunks, 0, 1));
    }

    @Test public void truncatedSourceAndClosedCallbacksNeverReturnUnverifiedBytes() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        ThumbnailRangeReader reader = new ThumbnailRangeReader(2000, 2000, () -> {}, (pos, bytes, off, count) -> {
            calls.incrementAndGet();
            return -1;
        });
        byte[] buffer = new byte[10];
        assertThrows(IOException.class, () -> reader.readAt(0, buffer, 0, buffer.length));
        reader.close();
        assertThrows(IOException.class, () -> reader.readAt(0, buffer, 0, buffer.length));
        assertEquals(1, calls.get());
    }

    @Test public void nativeDecoderCannotHideAnIoErrorAndPublishAPartialImage() {
        ThumbnailRangeReader reader = new ThumbnailRangeReader(1000, 1000, () -> {}, (pos, bytes, off, count) -> {
            throw new IOException("private transport details");
        });
        IOException error = assertThrows(IOException.class, () -> reader.readAt(0, new byte[1], 0, 1));
        assertFalse(error.getMessage().contains("private transport details"));
        assertNull(error.getCause());
        assertThrows(IOException.class, reader::verifyRead);
    }
}
