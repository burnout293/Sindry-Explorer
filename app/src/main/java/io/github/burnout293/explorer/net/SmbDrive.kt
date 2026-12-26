package io.github.burnout293.explorer.net

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileAllInformation
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/** A Windows PC, a NAS or a box. Without a chosen share, the first level lists the shares. */
class SmbDrive(private val server: Server, private val password: String) : Drive, Closeable {
    override val id = server.driveId
    override val name = server.name
    private val client = SMBClient(SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS).withSoTimeout(60, TimeUnit.SECONDS).withDfsEnabled(false).build())
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()
    private val base = Paths.parts(server.path).joinToString("/")

    private class Spot(val share: String, val path: String)

    /** The share, and the path in it as Windows writes it. */
    private fun spot(path: String): Spot {
        val full = Paths.join(base, path).trim('/')
        return Spot(full.substringBefore('/'), full.substringAfter('/', "").replace('/', '\\'))
    }

    @Synchronized
    private fun session(): Session {
        session?.takeIf { it.connection.isConnected }?.let { return it }
        shares.clear()
        val login = if (server.user.isEmpty()) AuthenticationContext.guest() else {
            // "DOMAIN\user" is how Windows writes it.
            AuthenticationContext(server.user.substringAfterLast('\\'), password.toCharArray(), server.user.substringBeforeLast('\\', "").ifEmpty { null })
        }
        return client.connect(server.host, server.port).authenticate(login).also { session = it }
    }

    @Synchronized
    private fun share(name: String): DiskShare {
        val session = session()
        shares[name]?.takeIf { it.isConnected }?.let { return it }
        val share = session.connectShare(name) as? DiskShare ?: throw FilesException(Trouble.UNSUPPORTED)
        shares[name] = share
        return share
    }

    /** Runs [work], once more after a new connection when the old one had died of boredom. */
    private fun <T> on(path: String, work: (DiskShare, String) -> T): T {
        val spot = spot(path)
        if (spot.share.isEmpty()) throw FilesException(Trouble.UNSUPPORTED)
        return guarded { work(share(spot.share), spot.path) }
    }

    private fun <T> guarded(work: () -> T): T {
        val old = synchronized(this) { session }
        try {
            return work()
        } catch (e: SMBApiException) {
            if (e.status !in setOf(NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_SESSION_EXPIRED, NtStatus.STATUS_NETWORK_NAME_DELETED) || old == null) throw FilesException(trouble(e.status), e)
        } catch (e: IOException) {
            if (e is FilesException || old == null || old.connection.isConnected) throw e
        } catch (e: RuntimeException) {
            // smbj wraps what the network does in its own exceptions.
            if (old == null || old.connection.isConnected) throw FilesException(Trouble.OFFLINE, e)
        }
        forget()
        return try {
            work()
        } catch (e: SMBApiException) {
            throw FilesException(trouble(e.status), e)
        } catch (e: RuntimeException) {
            throw FilesException(Trouble.OFFLINE, e)
        }
    }

    @Synchronized
    private fun forget() {
        runCatching { session?.connection?.close(true) }
        session = null
        shares.clear()
    }

    private fun trouble(status: NtStatus) = when (status) {
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_NOT_FOUND -> Trouble.MISSING
        NtStatus.STATUS_OBJECT_NAME_COLLISION -> Trouble.EXISTS
        NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> Trouble.LOGIN
        NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_DELETE_PENDING -> Trouble.DENIED
        NtStatus.STATUS_DISK_FULL -> Trouble.FULL
        else -> Trouble.FAILED
    }

    override fun list(path: String): List<Entry> {
        if (spot(path).share.isEmpty()) return guarded {
            // The library names a class that Android lacks when an answer is damaged.
            try { ServerService(SMBTransportFactories.SRVSVC.getTransport(session())).shares1
                // Printers and pipes are not folders; names in "$" are for administrators.
                .filter { it.type and 0x3 == 0 && !it.netName.endsWith("$") }.map { Entry(it.netName, true) } } catch (e: LinkageError) { throw IOException(e) }
        }
        return on(path) { share, p ->
            share.list(p).filter { it.fileName != "." && it.fileName != ".." }.map {
                val dir = it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                Entry(it.fileName, dir, if (dir) 0 else it.endOfFile, it.lastWriteTime.toEpochMillis(), it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value != 0L && dir)
            }
        }
    }

    override fun stat(path: String): Entry? {
        val spot = spot(path)
        if (path.isEmpty()) return Entry(name, true)
        if (spot.path.isEmpty()) return if (list("").any { it.name.equals(spot.share, true) }) Entry(spot.share, true) else null
        return try {
            on(path) { share, p ->
                val info: FileAllInformation = share.getFileInformation(p)
                val dir = info.standardInformation.isDirectory
                Entry(Paths.name(path), dir, if (dir) 0 else info.standardInformation.endOfFile, info.basicInformation.lastWriteTime.toEpochMillis())
            }
        } catch (e: FilesException) {
            if (e.trouble == Trouble.MISSING) null else throw e
        }
    }

    override fun read(path: String, from: Long): InputStream = on(path) { share, p ->
        val file = share.openFile(p, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        object : InputStream() {
            private var at = from
            private val one = ByteArray(1)
            override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int = calm {
                if (len == 0) return@calm 0
                val n = file.read(b, at, off, len)
                if (n > 0) at += n
                if (n == 0) -1 else n
            }
            override fun close() = calm { file.close() }
        }
    }

    override fun write(path: String, size: Long): OutputStream = on(path) { share, p ->
        val file = share.openFile(p, EnumSet.of(AccessMask.GENERIC_WRITE), null, EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OVERWRITE_IF, null)
        val out = file.outputStream
        object : OutputStream() {
            private var closed = false
            override fun write(b: Int) = calm { out.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) = calm { out.write(b, off, len) }
            override fun close() {
                if (closed) return
                closed = true
                calm {
                    try {
                        out.close()
                    } finally {
                        file.close()
                    }
                }
            }
        }
    }

    private inline fun <T> calm(work: () -> T): T = try {
        work()
    } catch (e: SMBApiException) {
        throw FilesException(trouble(e.status), e)
    } catch (e: RuntimeException) {
        throw FilesException(Trouble.OFFLINE, e)
    }

    override fun makeDir(path: String) = on(path) { share, p -> share.mkdir(p) }

    override fun rename(from: String, to: String) {
        val a = spot(from)
        val b = spot(to)
        if (a.share != b.share) throw FilesException(Trouble.UNSUPPORTED)
        on(from) { share, p ->
            share.open(p, EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { it.rename(b.path, false) }
        }
    }

    override fun delete(path: String) {
        require(path.isNotEmpty() && spot(path).path.isNotEmpty())
        val dir = (stat(path) ?: throw FilesException(Trouble.MISSING)).dir
        on(path) { share, p -> if (dir) share.rmdir(p, false) else share.rm(p) }
    }

    override fun setTime(path: String, time: Long) {
        if (time <= 0) return
        on(path) { share, p ->
            // Zero leaves the other dates as they are.
            val keep = FileBasicInformation.DONT_SET
            share.setFileInformation(p, FileBasicInformation(keep, keep, FileTime.ofEpochMillis(time), keep, 0))
        }
    }

    override fun space(): Space? = if (base.isEmpty()) null else on("") { share, _ -> share.shareInformation.let { Space(it.totalSpace, it.callerFreeSpace) } }

    override fun close() {
        forget()
        client.close()
    }
}
