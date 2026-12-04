package com.sambasync.tool.core.samba;

import java.io.IOException;

/** A single read-ahead window keeps small codec requests from becoming individual SMB round trips. */
final class ThumbnailRangeReader implements AutoCloseable {
    private static final int WINDOW_BYTES = 64 * 1024;

    interface RangeRead {
        int read(long position, byte[] bytes, int offset, int count) throws IOException;
    }

    final long length;
    private final Runnable checkActive;
    private final RangeRead read;
    private final byte[] window;
    private int remaining;
    private long windowStart;
    private int windowLength;
    private boolean closed;
    private IOException failure;

    ThumbnailRangeReader(long length, int limit, Runnable checkActive, RangeRead read) {
        if (length < 0 || limit <= 0) throw new IllegalArgumentException();
        this.length = length;
        this.remaining = limit;
        this.checkActive = checkActive;
        this.read = read;
        this.window = new byte[(int) Math.min(length, Math.min(limit, WINDOW_BYTES))];
    }

    synchronized int readAt(long position, byte[] bytes, int offset, int count) throws IOException {
        if (closed) throw new IOException("Thumbnail source closed");
        verifyRead();
        if (position < 0 || offset < 0 || count < 0 || offset > bytes.length - count) {
            throw fail("Invalid thumbnail range");
        }
        if (count == 0) return 0;
        if (position >= length) return -1;
        int wanted = (int) Math.min(count, length - position);
        int copied = 0;
        while (copied < wanted) {
            long at = position + copied;
            if (at < windowStart || at - windowStart >= windowLength) {
                checkActive.run();
                int requested = (int) Math.min(length - at, Math.min(window.length, remaining));
                if (requested == 0) throw fail("Thumbnail read budget exhausted");
                windowLength = 0;
                remaining -= requested;
                int received;
                try {
                    received = read.read(at, window, 0, requested);
                } catch (IOException transportError) {
                    // Platform codecs can log callback exceptions. Keep SMB diagnostics inside the app.
                    throw fail("Thumbnail source unavailable");
                }
                if (received <= 0 || received > requested) throw fail("Incomplete thumbnail source");
                remaining += requested - received;
                checkActive.run();
                windowStart = at;
                windowLength = received;
            }
            int index = (int) (at - windowStart);
            int take = Math.min(wanted - copied, windowLength - index);
            System.arraycopy(window, index, bytes, offset + copied, take);
            copied += take;
        }
        return copied;
    }

    private IOException fail(String message) {
        failure = new IOException(message);
        return failure;
    }

    // Some native codecs can return partial pixels after an InputStream or MediaDataSource error.
    synchronized void verifyRead() throws IOException {
        checkActive.run();
        if (failure != null) throw failure;
    }

    @Override public synchronized void close() { closed = true; }
}
