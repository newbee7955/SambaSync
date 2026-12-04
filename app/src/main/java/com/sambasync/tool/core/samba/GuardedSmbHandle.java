package jcifs.smb;

import jcifs.CIFSException;
import jcifs.Encodable;
import jcifs.SmbConstants;
import jcifs.internal.fscc.FileInformation;
import jcifs.internal.fscc.FileInternalInfo;
import jcifs.internal.fscc.FileRenameInformation2;
import jcifs.internal.smb2.Smb2Constants;
import jcifs.internal.smb2.Smb2SigningDigest;
import jcifs.internal.smb2.create.Smb2CreateRequest;
import jcifs.internal.smb2.create.Smb2CreateResponse;
import jcifs.internal.smb2.info.Smb2QueryDirectoryRequest;
import jcifs.internal.smb2.info.Smb2QueryInfoRequest;
import jcifs.internal.smb2.info.Smb2SetInfoRequest;
import jcifs.internal.smb2.io.Smb2ReadRequest;
import jcifs.internal.smb2.io.Smb2WriteRequest;
import jcifs.internal.smb2.nego.Smb2NegotiateResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;

/**
 * Pinned adapter for jcifs-ng 2.1.9. Its public path-based rename/delete/streams reopen by pathname.
 * Keep one SMB2 FileId from exclusive open to final submit. Never reconnect or retry by pathname.
 */
public final class GuardedSmbHandle implements AutoCloseable, SmbConstants {
    private final SmbFileHandleImpl handle;
    private final SmbTreeHandleImpl tree;
    private final int attributes;
    private final long modifiedAt;
    private boolean closed;

    public static byte[] signedServerId(SmbFile file) throws IOException {
        try (SmbTreeHandleImpl tree = file.ensureTreeConnected();
             SmbSessionImpl session = tree.getSession();
             SmbTransportImpl transport = session.getTransport()) {
            if (!tree.isSMB2() || !(transport.getNegotiateResponse() instanceof Smb2NegotiateResponse negotiated)) {
                throw new SecurityException("此连接需要 SMB 2 或 SMB 3，请检查 NAS 的协议设置");
            }
            // In jcifs-ng 2.1.9 areSignaturesActive() reports the server's REQUIRED bit for SMB2/3.
            // A server can sign this client-enforced, authenticated session without requiring all clients to sign.
            if (!transport.isSigningEnforced() || !(session.getDigest() instanceof Smb2SigningDigest) ||
                    !(negotiated.isSigningEnabled() || negotiated.isSigningRequired())) {
                throw new SecurityException("此连接未能建立已签名的 SMB 会话，请检查 NAS 的 SMB 签名设置");
            }
            return negotiated.getServerGuid();
        }
    }

    private GuardedSmbHandle(SmbFile file, int flags, int access, int sharing, int options) throws CIFSException {
        tree = file.ensureTreeConnected();
        try {
            String path = file.getLocator().getUNCPath();
            Smb2CreateRequest req = new Smb2CreateRequest(tree.getConfig(), path);
            req.setDesiredAccess(access);
            req.setShareAccess(sharing);
            req.setCreateDisposition((flags & O_EXCL) != 0 ? Smb2CreateRequest.FILE_CREATE : Smb2CreateRequest.FILE_OPEN);
            req.setCreateOptions(options | Smb2CreateRequest.FILE_OPEN_REPARSE_POINT);
            Smb2CreateResponse response = tree.send(req, RequestParam.NO_RETRY);
            attributes = response.getAttributes();
            modifiedAt = response.getLastWriteTime();
            handle = new SmbFileHandleImpl(tree.getConfig(), response.getFileId(), tree, path,
                flags, access, ATTR_NORMAL, options, response.getEndOfFile());
        } catch (CIFSException | RuntimeException e) {
            tree.close();
            throw e;
        }
    }

    public static GuardedSmbHandle stage(SmbFile file) throws IOException {
        GuardedSmbHandle stage = new GuardedSmbHandle(file, O_CREAT | O_EXCL | O_RDWR,
            FILE_READ_DATA | FILE_WRITE_DATA | FILE_READ_ATTRIBUTES | DELETE, FILE_NO_SHARE, Smb2CreateRequest.FILE_NON_DIRECTORY_FILE);
        try {
            stage.discardOnClose(true);
            return stage;
        } catch (IOException e) {
            stage.close();
            throw e;
        }
    }

    public static GuardedSmbHandle existing(SmbFile file, boolean modify, boolean directory) throws IOException {
        int access = FILE_READ_ATTRIBUTES | (directory ? 0 : FILE_READ_DATA) | (modify ? DELETE : 0);
        return checked(new GuardedSmbHandle(file, O_RDONLY, access, FILE_SHARE_READ,
            directory ? Smb2CreateRequest.FILE_DIRECTORY_FILE : Smb2CreateRequest.FILE_NON_DIRECTORY_FILE));
    }

    public static GuardedSmbHandle directory(SmbFile file) throws IOException {
        // FILE_LIST_DIRECTORY shares the FILE_READ_DATA bit. Keep this no-reparse directory
        // handle (and the caller's ancestor pins) through every QUERY_DIRECTORY on the cursor.
        return checked(new GuardedSmbHandle(file, O_RDONLY, FILE_READ_DATA | FILE_READ_ATTRIBUTES,
            FILE_SHARE_READ, Smb2CreateRequest.FILE_DIRECTORY_FILE));
    }

    public static GuardedSmbHandle metadata(SmbFile file, boolean directory) throws IOException {
        return checked(new GuardedSmbHandle(file, O_RDONLY, FILE_READ_ATTRIBUTES, DEFAULT_SHARING,
            directory ? Smb2CreateRequest.FILE_DIRECTORY_FILE : Smb2CreateRequest.FILE_NON_DIRECTORY_FILE));
    }

    private static GuardedSmbHandle checked(GuardedSmbHandle value) throws IOException {
        try {
            if (value.isReparsePoint()) throw new IOException("共享中的链接需要单独授权");
            return value;
        } catch (IOException e) {
            value.close();
            throw e;
        }
    }

    private boolean firstDirectoryQuery = true;
    private boolean directoryIds = true;

    /** Empty means the server explicitly reported the end. Other errors must abort a partial scan. */
    public List<SmbDirectoryPage.Entry> nextDirectoryBatch() throws IOException {
        for (;;) {
            Smb2QueryDirectoryRequest request = SmbDirectoryPage.request(tree.getConfig(), id(), firstDirectoryQuery, directoryIds);
            try {
                SmbDirectoryPage reply = (SmbDirectoryPage) tree.send(request, RequestParam.NO_RETRY);
                if (reply.getStatus() == NtStatus.NT_STATUS_NO_MORE_FILES) return Collections.emptyList();
                firstDirectoryQuery = false;
                return reply.entries;
            } catch (SmbException e) {
                if (e.getNtStatus() == NtStatus.NT_STATUS_NO_MORE_FILES ||
                        (firstDirectoryQuery && e.getNtStatus() == NtStatus.NT_STATUS_NO_SUCH_FILE)) return Collections.emptyList();
                // jcifs maps STATUS_NOT_SUPPORTED to an exception without its original status.
                // Read the actual server response and only restart before a single row was returned.
                int status = request.getResponse() == null ? e.getNtStatus() : request.getResponse().getStatus();
                if (SmbDirectoryPage.canRetryWithoutIds(firstDirectoryQuery, directoryIds, status)) {
                    directoryIds = false;
                    continue;
                }
                throw e;
            }
        }
    }

    /** Query the object itself, not the target of a reparse point. */
    public static boolean isLink(SmbFile file) throws IOException {
        try (GuardedSmbHandle h = new GuardedSmbHandle(file, O_RDONLY, FILE_READ_ATTRIBUTES, DEFAULT_SHARING, 0)) {
            return h.isReparsePoint();
        }
    }

    private boolean isReparsePoint() {
        return (attributes & 0x400) != 0;
    }

    public long index() throws IOException {
        Smb2QueryInfoRequest req = new Smb2QueryInfoRequest(tree.getConfig(), id());
        req.setFileInfoClass(FileInformation.FILE_INTERNAL_INFO);
        return tree.send(req, RequestParam.NO_RETRY).getInfo(FileInternalInfo.class).getIndexNumber();
    }

    public long initialSize() { return handle.getInitialSize(); }
    public long modifiedAt() { return modifiedAt; }

    private byte[] id() throws IOException {
        if (!handle.isValid()) throw new IOException("共享会话已中断");
        return handle.getFileId();
    }

    /** One bounded read against this FileId. Media decoders can seek without reopening by path. */
    public int readAt(long position, byte[] b, int off, int len) throws IOException {
        if (position < 0 || off < 0 || len < 0 || off > b.length - len) throw new IndexOutOfBoundsException();
        if (len == 0) return 0;
        int chunk = Math.min(len, Math.min(65536, tree.getReceiveBufferSize()));
        Smb2ReadRequest req = new Smb2ReadRequest(tree.getConfig(), id(), b, off);
        req.setOffset(position);
        req.setReadLength(chunk);
        try {
            int n = tree.send(req, RequestParam.NO_RETRY).getDataLength();
            if (n < 0 || n > chunk) throw new IOException("共享返回了无效的读取长度");
            return n == 0 ? -1 : n;
        } catch (SmbException e) {
            if (e.getNtStatus() == NtStatus.NT_STATUS_END_OF_FILE) return -1;
            throw e;
        }
    }

    public InputStream input() {
        return new InputStream() {
            private long offset;
            @Override public int read() throws IOException {
                byte[] b = new byte[1];
                return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = readAt(offset, b, off, len);
                if (n > 0) offset += n;
                return n;
            }
        };
    }

    public OutputStream output() {
        return new OutputStream() {
            private long offset;
            @Override public void write(int b) throws IOException { write(new byte[] { (byte) b }); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                int sent = 0;
                while (sent < len) {
                    int chunk = Math.min(len - sent, Math.min(65536, tree.getSendBufferSize()));
                    Smb2WriteRequest req = new Smb2WriteRequest(tree.getConfig(), id());
                    req.setOffset(offset);
                    req.setData(b, off + sent, chunk);
                    int n = tree.send(req, RequestParam.NO_RETRY).getCount();
                    if (n <= 0 || n > chunk) throw new IOException("共享未确认写入");
                    sent += n;
                    offset += n;
                }
            }
        };
    }

    public void renameNew(SmbFile destination) throws IOException {
        Smb2SetInfoRequest req = new Smb2SetInfoRequest(tree.getConfig(), id());
        req.setFileInformation(new FileRenameInformation2(destination.getUncPath().substring(1), false));
        tree.send(req, RequestParam.NO_RETRY);
    }

    public void discardOnClose(boolean delete) throws IOException {
        Smb2SetInfoRequest req = new Smb2SetInfoRequest(tree.getConfig(), id());
        req.setInfoType(Smb2Constants.SMB2_0_INFO_FILE);
        req.setFileInfoClass((byte) 13); // MS-FSCC FileDispositionInformation.DeletePending
        req.setInfo(new Encodable() {
            public int size() { return 1; }
            public int encode(byte[] dst, int offset) { dst[offset] = (byte) (delete ? 1 : 0); return 1; }
        });
        tree.send(req, RequestParam.NO_RETRY);
    }

    @Override public void close() throws CIFSException {
        if (closed) return;
        closed = true;
        try { handle.close(); } finally { tree.close(); }
    }
}
