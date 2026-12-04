package jcifs.smb;

import jcifs.internal.SMBProtocolDecodingException;
import jcifs.config.PropertyConfiguration;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.*;

public class SmbDirectoryPageTest {
    private static final long EPOCH = 11644473600000L;

    /** The SMB2 header has already been decoded when the directory body is handed to the adapter. */
    private static ByteBuffer response(int offset, int bytes) {
        ByteBuffer b = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(64, (short) 9).putShort(66, (short) offset).putInt(68, bytes);
        return b;
    }

    private static void entry(ByteBuffer b, int p, int next, String name, int attrs, long size, long id, boolean ids) {
        byte[] text = name.getBytes(StandardCharsets.UTF_16LE);
        b.putInt(p, next).putInt(p + 4, 42); // FileIndex is an enumeration hint, never the object identity.
        b.putLong(p + 24, (EPOCH + 54321L) * 10000L).putLong(p + 40, size);
        b.putInt(p + 56, attrs).putInt(p + 60, text.length);
        if (ids) b.putLong(p + 72, id);
        b.position(p + (ids ? 80 : 94));
        b.put(text);
    }

    @Test public void idFullPageUsesTheFileIdAndDirectoryMetadataIncludingLinks() throws Exception {
        ByteBuffer b = response(88, 184);
        entry(b, 88, 88, "照片", 0x10, 0, -17L, true);
        entry(b, 176, 0, "test.jpg", 0x420, 9876543210L, 741L, true);
        List<SmbDirectoryPage.Entry> rows = SmbDirectoryPage.decode(b.array(), 0, 272, true);
        assertEquals(2, rows.size());
        assertEquals("照片", rows.get(0).name);
        assertTrue(rows.get(0).isDirectory());
        assertEquals(-17L, rows.get(0).fileId);
        assertEquals("test.jpg", rows.get(1).name);
        assertEquals(54321L, rows.get(1).modifiedAt);
        assertEquals(9876543210L, rows.get(1).size);
        assertTrue(rows.get(1).isReparsePoint());
        assertEquals(741L, rows.get(1).fileId);
    }

    @Test public void olderBothDirectoryInfoDoesNotInventAnId() throws Exception {
        ByteBuffer b = response(72, 108);
        entry(b, 72, 0, "old.txt", 0x20, 2, 0, false);
        SmbDirectoryPage.Entry e = SmbDirectoryPage.decode(b.array(), 0, 180, false).get(0);
        assertEquals("old.txt", e.name);
        assertEquals(0L, e.fileId);
    }

    @Test public void rejectsANegativeEndOfFileFromTheServer() {
        ByteBuffer b = response(72, 88);
        entry(b, 72, 0, "oops", 0x20, -1L, 9L, true);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 160, true));
    }

    @Test public void continuationKeepsThePatternAndHandleWithoutRestartingTheScan() throws Exception {
        var config = new PropertyConfiguration(new Properties());
        byte[] id = new byte[16];
        for (int i = 0; i < id.length; ++i) id[i] = (byte) (i + 1);
        for (boolean withIds : new boolean[] {true, false}) {
            for (boolean first : new boolean[] {true, false}) {
                var query = SmbDirectoryPage.request(config, id, first, withIds);
                byte[] packet = new byte[query.size()];
                query.encode(packet, 0);
                ByteBuffer b = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
                assertEquals(withIds ? 0x26 : 0x03, b.get(66));
                assertEquals(first ? 1 : 0, b.get(67));
                assertEquals(0, b.getInt(68));
                for (int i = 0; i < id.length; ++i) assertEquals(id[i], b.get(72 + i));
                assertEquals(2, b.getShort(90));
                assertEquals('*', b.getShort(b.getShort(88)));
            }
        }
    }

    @Test public void fallbackIsAllowedOnlyWhenTheFirstIdQueryIsRejected() {
        for (int status : new int[] {NtStatus.NT_STATUS_INVALID_INFO_CLASS, NtStatus.NT_STATUS_INVALID_PARAMETER, 0xc00000bb}) {
            assertTrue(SmbDirectoryPage.canRetryWithoutIds(true, true, status));
            assertFalse(SmbDirectoryPage.canRetryWithoutIds(false, true, status));
            assertFalse(SmbDirectoryPage.canRetryWithoutIds(true, false, status));
        }
        assertFalse(SmbDirectoryPage.canRetryWithoutIds(true, true, NtStatus.NT_STATUS_ACCESS_DENIED));
        assertFalse(SmbDirectoryPage.canRetryWithoutIds(true, true, NtStatus.NT_STATUS_INVALID_HANDLE));
    }

    @Test public void rejectsOffsetsPastTheReceivedPacketEvenWhenThePooledArrayIsLarger() {
        ByteBuffer b = response(72, 96);
        entry(b, 72, 0, "file", 0x20, 1, 1, true);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 150, true));
        b.putInt(72, 88);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 168, true));
        b.putInt(72, 0).putInt(72 + 60, 17);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 168, true));
        b.putInt(72 + 60, -1);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 168, true));
        b.putInt(68, 0);
        assertThrows(SMBProtocolDecodingException.class, () -> SmbDirectoryPage.decode(b.array(), 0, 168, true));
    }
}
