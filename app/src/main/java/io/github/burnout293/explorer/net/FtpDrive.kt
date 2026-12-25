package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Trouble
import java.io.Closeable
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPCmd
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient

class FtpDrive(private val server: Server, private val password: String) : Drive, Closeable {
    override val id = server.driveId
    override val name = server.name
    private var line: FTPClient? = null
    private var home = ""
    private var listed = false

    private fun full(path: String) = if (path.isEmpty()) home.ifEmpty { "/" } else "$home/$path"

    private fun connect(): FTPClient {
        val trust = Trust(server.print)
        val ftp = if (server.secure) FTPSClient(false).apply { trustManager = trust } else FTPClient()
        ftp.connectTimeout = 12_000
        ftp.defaultTimeout = 20_000
        ftp.dataTimeout = java.time.Duration.ofSeconds(30)
        ftp.controlEncoding = "UTF-8"
        ftp.bufferSize = 256 * 1024
        try {
            ftp.connect(server.host, server.port)
            if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw FilesException(Trouble.OFFLINE)
            if (!ftp.login(server.user.ifEmpty { "anonymous" }, if (server.user.isEmpty()) "explorer" else password)) throw FilesException(Trouble.LOGIN)
            if (ftp is FTPSClient) {
                ftp.execPBSZ(0)
                ftp.execPROT("P")
            }
            // Behind a box, only the passive mode goes through.
            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            ftp.sendCommand("OPTS", "UTF8 ON")
            ftp.setControlKeepAliveTimeout(java.time.Duration.ofSeconds(30))
            return ftp
        } catch (e: IOException) {
            runCatching { ftp.disconnect() }
            when (Trust.reason(e)) {
                is ChangedServer -> throw changed(e)
                else -> throw e
            }
        }
    }

    @Synchronized
    private fun <T> on(work: (FTPClient) -> T): T {
        repeat(2) { round ->
            val old = line?.takeIf { it.isConnected }
            val ftp = old ?: connect().also {
                line = it
                listed = it.hasFeature(FTPCmd.MLST)
                val start = Paths.parts(server.path).joinToString("/")
                home = (if (server.path.startsWith("/")) "/$start" else "${it.printWorkingDirectory().orEmpty().trimEnd('/')}/$start").trimEnd('/')
            }
            try {
                return work(ftp)
            } catch (e: FilesException) {
                throw e
            } catch (e: IOException) {
                close()
                if (round == 1 || old == null) throw FilesException(Trouble.OFFLINE, e)
            }
        }
        error("unreachable")
    }

    private fun refused(ftp: FTPClient): FilesException {
        val text = ftp.replyString.orEmpty().lowercase()
        return FilesException(
            when {
                ftp.replyCode == 552 || ftp.replyCode == 452 -> Trouble.FULL
                "no such" in text || "not found" in text || "doesn't exist" in text || "does not exist" in text -> Trouble.MISSING
                "exist" in text -> Trouble.EXISTS
                ftp.replyCode == 530 -> Trouble.LOGIN
                else -> Trouble.DENIED
            },
        )
    }

    override fun list(path: String): List<Entry> = on { ftp ->
        val dir = full(path)
        val files = if (listed) ftp.mlistDir(dir) else {
            // LIST takes no spaces with some servers: go there first.
            if (!ftp.changeWorkingDirectory(dir)) throw refused(ftp)
            ftp.listFiles()
        }
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw refused(ftp)
        files.filterNotNull().filter { it.name != "." && it.name != ".." && it.isValid }.map {
            Entry(Paths.name(it.name), it.isDirectory, if (it.isDirectory) 0 else it.size, it.timestamp?.timeInMillis ?: 0, it.isSymbolicLink)
        }
    }

    override fun stat(path: String): Entry? {
        if (path.isEmpty()) return Entry(name, true)
        return try {
            list(Paths.parent(path)).firstOrNull { it.name == Paths.name(path) }
        } catch (e: FilesException) {
            if (e.trouble == Trouble.MISSING) null else throw e
        }
    }

    // A transfer keeps its line busy to the end: each has its own.
    override fun read(path: String, from: Long): InputStream {
        on { }
        val ftp = connect()
        try {
            ftp.restartOffset = from
            val input = ftp.retrieveFileStream(full(path)) ?: throw refused(ftp)
            return object : FilterInputStream(input) {
                private var ended = false
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) finish() }
                override fun read(): Int = super.read().also { if (it < 0) finish() }
                // Only the reply of the server tells a whole file from a cut one.
                private fun finish() {
                    if (ended) return
                    ended = true
                    super.close()
                    if (!ftp.completePendingCommand()) throw FilesException(Trouble.OFFLINE)
                }
                override fun close() {
                    runCatching { super.close() }
                    runCatching { ftp.disconnect() }
                }
            }
        } catch (e: IOException) {
            runCatching { ftp.disconnect() }
            throw e
        }
    }

    override fun write(path: String, size: Long): OutputStream {
        on { }
        val ftp = connect()
        val output = try {
            ftp.storeFileStream(full(path)) ?: throw refused(ftp)
        } catch (e: IOException) {
            runCatching { ftp.disconnect() }
            throw e
        }
        return object : FilterOutputStream(output) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                try {
                    super.close()
                    if (!ftp.completePendingCommand()) throw refused(ftp)
                } finally {
                    runCatching { ftp.disconnect() }
                }
            }
        }
    }

    override fun makeDir(path: String) = on { if (!it.makeDirectory(full(path))) throw refused(it) }

    override fun rename(from: String, to: String) {
        if (stat(to) != null) throw FilesException(Trouble.EXISTS)
        on { if (!it.rename(full(from), full(to))) throw refused(it) }
    }

    override fun delete(path: String) {
        require(path.isNotEmpty())
        val entry = stat(path) ?: throw FilesException(Trouble.MISSING)
        if (entry.dir && !entry.link && list(path).isNotEmpty()) throw FilesException(Trouble.DENIED)
        on { if (!(if (entry.dir && !entry.link) it.removeDirectory(full(path)) else it.deleteFile(full(path)))) throw refused(it) }
    }

    override fun setTime(path: String, time: Long) {
        if (time > 0) on { it.setModificationTime(full(path), DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(time))) }
    }

    @Synchronized
    override fun close() {
        runCatching { line?.disconnect() }
        line = null
    }
}
