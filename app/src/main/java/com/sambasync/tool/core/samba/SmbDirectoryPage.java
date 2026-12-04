package jcifs.smb;

import jcifs.CIFSContext;
import jcifs.Configuration;
import jcifs.internal.SMBProtocolDecodingException;
import jcifs.internal.smb2.ServerMessageBlock2Request;
import jcifs.internal.smb2.info.Smb2QueryDirectoryRequest;
import jcifs.internal.smb2.info.Smb2QueryDirectoryResponse;
import jcifs.internal.util.SMBUtil;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The pinned jcifs-ng 2.1.9 directory decoder only implements FileBothDirectoryInformation.
 * MS-FSCC 2.4.24 FileIdFullDirectoryInformation also carries the 64-bit on-volume file identifier. */
public final class SmbDirectoryPage extends Smb2QueryDirectoryResponse {
    public static final class Entry {
        public final String name;
        public final long size, modifiedAt, fileId;
        private final int attributes;

        Entry(String name, int attributes, long size, long modifiedAt, long fileId) {
            this.name = name;
            this.attributes = attributes;
            this.size = size;
            this.modifiedAt = modifiedAt;
            this.fileId = fileId;
        }

        public boolean isDirectory() { return (attributes & 0x10) != 0; }
        public boolean isReparsePoint() { return (attributes & 0x400) != 0; }
    }

    private final boolean withIds;
    private int receivedLength;
    List<Entry> entries;

    private SmbDirectoryPage(Configuration config, boolean withIds) {
        super(config, infoClass(withIds));
        this.withIds = withIds;
    }

    private static byte infoClass(boolean withIds) {
        return withIds ? Smb2QueryDirectoryRequest.FILE_ID_FULL_DIRECTORY_INFO : Smb2QueryDirectoryRequest.FILE_BOTH_DIRECTORY_INFO;
    }

    static boolean canRetryWithoutIds(boolean first, boolean withIds, int status) {
        return first && withIds && (status == NtStatus.NT_STATUS_INVALID_INFO_CLASS ||
            status == 0xc00000bb /* STATUS_NOT_SUPPORTED */ || status == NtStatus.NT_STATUS_INVALID_PARAMETER);
    }

    static Smb2QueryDirectoryRequest request(Configuration config, byte[] handleId, boolean first, boolean withIds) {
        Smb2QueryDirectoryRequest request = new Smb2QueryDirectoryRequest(config, handleId) {
            @Override protected Smb2QueryDirectoryResponse createResponse(CIFSContext tc, ServerMessageBlock2Request<Smb2QueryDirectoryResponse> req) {
                return new SmbDirectoryPage(tc.getConfig(), withIds);
            }
        };
        request.setFileInformationClass(infoClass(withIds));
        // Repeat the same pattern without restarting. Some Samba servers reject the 32-byte
        // fixed request emitted by jcifs when no pattern is supplied (StructureSize is 33).
        request.setFileName("*");
        if (first) {
            request.setQueryFlags(Smb2QueryDirectoryRequest.SMB2_RESTART_SCANS);
        }
        return request;
    }

    @Override public void setReadSize(int size) {
        super.setReadSize(size);
        receivedLength = size;
    }

    @Override protected int readBytesWireFormat(byte[] buffer, int bodyStart) throws SMBProtocolDecodingException {
        int header = getHeaderStart();
        entries = decode(buffer, header, receivedLength, withIds);
        // jcifs verifies the signature over this many bytes, including optional trailing padding.
        return receivedLength - (bodyStart - header);
    }

    static List<Entry> decode(byte[] b, int header, int length, boolean withIds) throws SMBProtocolDecodingException {
        if (header < 0 || length < 72 || header > b.length - length) throw malformed();
        int body = header + 64;
        int offset = SMBUtil.readInt2(b, body + 2);
        int bytes = SMBUtil.readInt4(b, body + 4);
        int nameAt = withIds ? 80 : 94;
        if (SMBUtil.readInt2(b, body) != 9 || offset < 72 || bytes < nameAt || offset > length - bytes) throw malformed();
        int at = header + offset, end = at + bytes;
        List<Entry> result = new ArrayList<>();
        while (true) {
            int remaining = end - at;
            if (remaining < nameAt) throw malformed();
            int next = SMBUtil.readInt4(b, at);
            if (next != 0 && (next < nameAt || (next & 7) != 0 || next > remaining - nameAt)) throw malformed();
            int nameBytes = SMBUtil.readInt4(b, at + 60);
            if (nameBytes <= 0 || nameBytes > 510 || (nameBytes & 1) != 0 ||
                nameBytes > (next == 0 ? remaining : next) - nameAt) throw malformed();
            String name;
            try {
                name = StandardCharsets.UTF_16LE.newDecoder().decode(ByteBuffer.wrap(b, at + nameAt, nameBytes)).toString();
            } catch (CharacterCodingException e) { throw malformed(); }
            long size = SMBUtil.readInt8(b, at + 40);
            if (size < 0) throw malformed();
            result.add(new Entry(name, SMBUtil.readInt4(b, at + 56), size,
                SMBUtil.readTime(b, at + 24), withIds ? SMBUtil.readInt8(b, at + 72) : 0L));
            if (next == 0) return result;
            at += next;
        }
    }

    private static SMBProtocolDecodingException malformed() {
        return new SMBProtocolDecodingException("共享返回了无效的目录信息");
    }
}
