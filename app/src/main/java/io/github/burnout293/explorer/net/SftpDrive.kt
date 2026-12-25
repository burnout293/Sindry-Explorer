package io.github.burnout293.explorer.net

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UserInfo
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Space
import io.github.burnout293.explorer.files.Trouble
import java.io.Closeable
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Any machine with SSH. */
class SftpDrive(private val server: Server, private val password: String, private val onPrint: (String) -> Unit = {}) : Drive, Closeable {
    override val id = server.driveId
    override val name = server.name
    private var session: Session? = null
    private var channel: ChannelSftp? = null
    private var home = ""

    @Volatile private var known = server.print

    private fun full(path: String) = if (path.isEmpty()) home else if (home == "/") "/$path" else "$home/$path"

    /** jsch reads * and ? as patterns, and needs the backslash protected. */
    private fun plain(path: String) = path.replace(Regex("[\\\\*?]")) { "\\" + it.value }

    @Synchronized
    private fun session(): Session {
        session?.takeIf { it.isConnected }?.let { return it }
        val made = JSch().apply { hostKeyRepository = keys }.getSession(server.user, server.host, server.port)
        made.setPassword(password)
        made.setConfig("StrictHostKeyChecking", "yes")
        made.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        made.userInfo = Answers(password)
        made.setServerAliveInterval(20_000)
        try {
            made.connect(12_000)
        } catch (e: JSchException) {
            val text = e.message.orEmpty()
            throw when {
                "HostKey" in text && ("changed" in text || "reject" in text) -> changed(e)
                "auth" in text.lowercase() -> FilesException(Trouble.LOGIN, e)
                else -> FilesException(Trouble.OFFLINE, e)
            }
        }
        session = made
        channel = null
        return made
    }

    private fun channel(): ChannelSftp = try {
        (session().openChannel("sftp") as ChannelSftp).apply { connect(12_000) }
    } catch (e: JSchException) {
        throw FilesException(Trouble.OFFLINE, e)
    }

    /** One channel for the short questions, one at a time; reading and writing open their own. */
    @Synchronized
    private fun <T> on(work: (ChannelSftp) -> T): T {
        repeat(2) { round ->
            val open = channel?.takeIf { it.isConnected } ?: channel().also { made ->
                channel = made
                home = Paths.parts(server.path).joinToString("/").let { p -> if (server.path.startsWith("/")) "/$p" else if (p.isEmpty()) made.home else "${made.home}/$p" }
            }
            try {
                return work(open)
            } catch (e: SftpException) {
                // A connection that slept too long is only found dead when used.
                if (round == 1 || open.isConnected && session?.isConnected == true && e.id != ChannelSftp.SSH_FX_CONNECTION_LOST) throw translate(e)
                close()
            }
        }
        error("unreachable")
    }

    private fun translate(e: SftpException) = FilesException(
        when (e.id) {
            ChannelSftp.SSH_FX_NO_SUCH_FILE -> Trouble.MISSING
            ChannelSftp.SSH_FX_PERMISSION_DENIED -> Trouble.DENIED
            ChannelSftp.SSH_FX_NO_CONNECTION, ChannelSftp.SSH_FX_CONNECTION_LOST -> Trouble.OFFLINE
            else -> if (e.cause is java.io.IOException) Trouble.OFFLINE else Trouble.FAILED
        }, e,
    )

    private fun entry(name: String, own: SftpATTRS, shown: SftpATTRS) = Entry(name, shown.isDir, if (shown.isDir) 0 else shown.size, shown.mTime.toLong().and(0xFFFFFFFFL) * 1000, own.isLink)

    override fun list(path: String): List<Entry> = on { c ->
        c.ls(plain(full(path))).filter { it.filename != "." && it.filename != ".." }.map {
            val shown = if (it.attrs.isLink) try { c.stat(plain(full(Paths.join(path, it.filename)))) } catch (_: SftpException) { it.attrs } else it.attrs
            entry(it.filename, it.attrs, shown)
        }
    }

    override fun stat(path: String): Entry? = on { c ->
        try {
            val own = c.lstat(plain(full(path)))
            entry(Paths.name(path).ifEmpty { name }, own, if (own.isLink) try { c.stat(plain(full(path))) } catch (_: SftpException) { own } else own)
        } catch (e: SftpException) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
        }
    }

    override fun read(path: String, from: Long): InputStream {
        on { }
        val own = channel()
        return try {
            object : FilterInputStream(own.get(plain(full(path)), null, from)) {
                override fun close() = own.disconnect()
            }
        } catch (e: SftpException) {
            own.disconnect()
            throw translate(e)
        }
    }

    override fun write(path: String, size: Long): OutputStream {
        on { }
        val own = channel()
        return try {
            object : FilterOutputStream(own.put(plain(full(path)), ChannelSftp.OVERWRITE)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() = try { super.close() } finally { own.disconnect() }
            }
        } catch (e: SftpException) {
            own.disconnect()
            throw translate(e)
        }
    }

    override fun makeDir(path: String) {
        // Some servers say yes even when it is already there.
        if (stat(path) != null) throw FilesException(Trouble.EXISTS)
        on { it.mkdir(full(path)) }
    }

    override fun rename(from: String, to: String) {
        // Some servers replace without a word.
        if (stat(to) != null) throw FilesException(Trouble.EXISTS)
        on { it.rename(plain(full(from)), plain(full(to))) }
    }

    override fun delete(path: String) {
        require(path.isNotEmpty())
        val entry = stat(path) ?: throw FilesException(Trouble.MISSING)
        on { if (entry.dir && !entry.link) it.rmdir(plain(full(path))) else it.rm(plain(full(path))) }
    }

    override fun setTime(path: String, time: Long) {
        if (time > 0) on { it.setMtime(plain(full(path)), (time / 1000).toInt()) }
    }

    override fun space(): Space? = on { c -> try { c.statVFS(plain(full(""))).let { Space(it.size * 1024, it.availForNonRoot * 1024) } } catch (_: SftpException) { null } }

    @Synchronized
    override fun close() {
        channel?.disconnect()
        session?.disconnect()
        channel = null
        session = null
    }

    /** The key of the server is noted the first time, and must not change after. */
    private val keys = object : HostKeyRepository {
        override fun check(host: String, key: ByteArray): Int {
            val print = Trust.of(key)
            if (known.isEmpty()) {
                known = print
                onPrint(print)
            }
            return if (known == print) HostKeyRepository.OK else HostKeyRepository.CHANGED
        }
        override fun add(key: HostKey, info: UserInfo?) = Unit
        override fun remove(host: String?, type: String?) = Unit
        override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
        override fun getKnownHostsRepositoryID() = "explorer"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }

    private class Answers(private val word: String) : UserInfo, com.jcraft.jsch.UIKeyboardInteractive {
        override fun getPassphrase(): String? = null
        override fun getPassword() = word
        override fun promptPassword(message: String?) = true
        override fun promptPassphrase(message: String?) = false
        override fun promptYesNo(message: String?) = false
        override fun showMessage(message: String?) = Unit
        override fun promptKeyboardInteractive(destination: String?, name: String?, instruction: String?, prompt: Array<String>, echo: BooleanArray?) = Array(prompt.size) { word }
    }
}
