package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.deleteTree
import io.github.burnout293.explorer.files.trouble
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The same demands for every kind of drive, against real servers started here when the machine has them. */
class NetTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var served: File
    private lateinit var here: LocalDrive
    private var process: Process? = null
    private val port = ServerSocket(0).use { it.localPort }

    @Before fun setUp() {
        served = folder.newFolder("served")
        here = LocalDrive("here", "Ici", folder.newFolder("here"))
    }

    @After fun tearDown() {
        process?.destroy()
        process?.waitFor()
    }

    private fun serve(vararg command: String) {
        process = try { ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(folder.root.resolve("log")).start() } catch (_: java.io.IOException) { null }
        assumeTrue("${command[0]} absent", process != null)
        repeat(100) {
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return
            Thread.sleep(100)
        }
        error(folder.root.resolve("log").readText() + folder.root.resolve("samba/log").takeIf { it.exists() }?.readText())
    }

    private fun server(protocol: Protocol, path: String = "", user: String = "moi", secure: Boolean = false, print: String = "") = Server("t", protocol, "Test", "127.0.0.1", port, user, "", path, secure, print)

    /** What the rest of the app counts on. */
    private fun check(drive: Drive, dates: Boolean = true) {
        val name = "l'été #1 100% + & [a] é.txt"
        assertEquals(emptyList<String>(), drive.list("").map { it.name })
        drive.makeDir("dossier à moi")
        assertThrows(java.io.IOException::class.java) { drive.makeDir("dossier à moi") }
        here.file("s/sub").mkdirs()
        here.file("s/$name").writeText("0123456789")
        here.file("s/sub/gros.bin").writeBytes(ByteArray(3_000_000) { (it * 31 % 251).toByte() })
        here.file("s/vide").writeText("")
        here.file("s/$name").setLastModified(1_600_000_000_000)
        assertEquals(Report(1, 0, emptyList()), Transfer(here, listOf("s"), drive, "dossier à moi", false).run())
        val list = drive.list("dossier à moi/s").sortedBy { it.name }
        assertEquals(listOf(name, "sub", "vide"), list.map { it.name })
        assertEquals(listOf(10L, 0L, 0L), list.map { it.size })
        assertEquals(listOf(false, true, false), list.map { it.dir })
        if (dates) assertEquals(1_600_000_000_000, list[0].time)
        val path = "dossier à moi/s/$name"
        assertEquals(10L, drive.stat(path)!!.size)
        assertTrue(drive.stat("dossier à moi")!!.dir)
        assertNull(drive.stat("dossier à moi/absent"))
        assertNull(drive.stat("nulle part/absent"))
        assertEquals("789", drive.read(path, 7).use { it.readBytes().decodeToString() })
        // Leaving a big file halfway must not upset what follows.
        drive.read("dossier à moi/s/sub/gros.bin").use { it.read() }
        assertThrows(java.io.IOException::class.java) { drive.read("absent").use { it.read() } }

        // Never replaces by renaming, never deletes a folder that is not empty.
        assertThrows(java.io.IOException::class.java) { drive.rename(path, "dossier à moi/s/vide") }
        assertThrows(java.io.IOException::class.java) { drive.delete("dossier à moi") }
        assertEquals("0123456789", drive.read(path).use { it.readBytes().decodeToString() })
        assertEquals(0L, drive.stat("dossier à moi/s/vide")!!.size)

        // A stopped copy leaves nothing behind.
        var n = 0L
        assertThrows(java.util.concurrent.CancellationException::class.java) { Transfer(here, listOf("s/sub/gros.bin"), drive, "", false, null, { n > 500_000 }) { n = it.bytesDone }.run() }
        assertEquals(listOf("dossier à moi"), drive.list("").map { it.name })

        here.file("s/$name").writeText("nouveau")
        assertEquals(1, Transfer(here, listOf("s/$name"), drive, "dossier à moi/s", true, Clash.REPLACE).run().done)
        assertEquals("nouveau", drive.read(path).use { it.readBytes().decodeToString() })
        assertEquals(3, drive.list("dossier à moi/s").size)

        drive.rename("dossier à moi", "autre")
        assertEquals(Report(1, 0, emptyList()), Transfer(drive, listOf("autre/s"), here, "", true, Clash.BOTH).run())
        assertTrue(here.file("s/sub/gros.bin").readBytes().contentEquals(here.file("s (2)/sub/gros.bin").readBytes()))
        assertEquals(emptyList<String>(), drive.list("autre").map { it.name })
        Transfer(here, listOf("s"), drive, "autre", false).run()
        drive.deleteTree("autre")
        assertEquals(emptyList<String>(), drive.list("").map { it.name })
        assertEquals(emptyList<String>(), served.list()!!.toList())
        (drive as java.io.Closeable).close()
    }

    private fun wrongPassword(make: () -> Drive) = assertEquals(Trouble.LOGIN, assertThrows(java.io.IOException::class.java) { make().list("") }.trouble())

    @Test fun sftp() {
        serve("rclone", "serve", "sftp", served.path, "--addr", "127.0.0.1:$port", "--user", "moi", "--pass", "secret", "--vfs-cache-mode", "writes", "--vfs-write-back", "0")
        wrongPassword { SftpDrive(server(Protocol.SFTP), "faux") }
        var print = ""
        check(SftpDrive(server(Protocol.SFTP), "secret") { print = it })
        assertTrue(print.isNotEmpty())
        SftpDrive(server(Protocol.SFTP, print = print), "secret").use { assertEquals(0, it.list("").size) }
        assertTrue("identité" in assertThrows(FilesException::class.java) { SftpDrive(server(Protocol.SFTP, print = "AA"), "secret").list("") }.message!!)
    }

    @Test fun ftp() {
        assumeTrue("pyftpdlib absent", runCatching { ProcessBuilder("python3", "-c", "import pyftpdlib").start().waitFor() }.getOrDefault(1) == 0)
        serve("python3", "-m", "pyftpdlib", "-i", "127.0.0.1", "-p", "$port", "-w", "-d", served.path, "-u", "moi", "-P", "secret")
        wrongPassword { FtpDrive(server(Protocol.FTP), "faux") }
        check(FtpDrive(server(Protocol.FTP), "secret"))
    }

    @Test fun dav() {
        serve("rclone", "serve", "webdav", served.path, "--addr", "127.0.0.1:$port", "--user", "moi", "--pass", "secret", "--baseurl", "/mes fichiers", "--vfs-cache-mode", "writes", "--vfs-write-back", "0")
        wrongPassword { DavDrive(server(Protocol.DAV, "mes fichiers"), "faux") }
        check(DavDrive(server(Protocol.DAV, "mes fichiers"), "secret"), dates = false)
        // Asked in https, it must be recognised as a plain server.
        val e = assertThrows(java.io.IOException::class.java) { DavDrive(server(Protocol.DAV, "mes fichiers", secure = true), "secret").list("") }
        assertTrue("$e", e is javax.net.ssl.SSLException && Trust.reason(e) == null && speaksPlainHttp("127.0.0.1", port))
    }

    @Test fun davWithItsOwnCertificate() {
        val made = runCatching { ProcessBuilder("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "${folder.root}/k", "-out", "${folder.root}/c", "-days", "2", "-subj", "/CN=nas").start().waitFor() }.getOrDefault(1)
        assumeTrue(made == 0)
        serve("rclone", "serve", "webdav", served.path, "--addr", "127.0.0.1:$port", "--user", "moi", "--pass", "secret", "--cert", "${folder.root}/c", "--key", "${folder.root}/k", "--vfs-cache-mode", "writes", "--vfs-write-back", "0")
        val e = assertThrows(java.io.IOException::class.java) { DavDrive(server(Protocol.DAV, secure = true), "secret").list("") }
        val print = (Trust.reason(e) as UnknownServer).print
        assertEquals(false, speaksPlainHttp("127.0.0.1", ServerSocket(0).use { it.localPort }))
        check(DavDrive(server(Protocol.DAV, secure = true, print = print), "secret"), dates = false)
        assertTrue("identité" in assertThrows(FilesException::class.java) { DavDrive(server(Protocol.DAV, secure = true, print = "AA"), "secret").list("") }.message!!)
    }

    private fun samba(): Boolean {
        val conf = folder.root.resolve("smb.conf")
        val dir = folder.newFolder("samba")
        val me = System.getProperty("user.name")
        conf.writeText(
            """
            [global]
            smb ports = $port
            interfaces = 127.0.0.1
            bind interfaces only = yes
            private dir = $dir
            state directory = $dir
            cache directory = $dir
            lock directory = $dir
            pid directory = $dir
            ncalrpc dir = $dir
            log file = $dir/log
            disable netbios = yes
            load printers = no
            [Mes fichiers]
            path = $served
            read only = no
            [Lecture]
            path = $served
            [Caché$]
            path = $served
            """.trimIndent(),
        )
        val added = runCatching { ProcessBuilder("sh", "-c", "printf 'secret\\nsecret\\n' | smbpasswd -c $conf -s -a $me").redirectErrorStream(true).start().run { inputStream.readBytes(); waitFor() } }.getOrDefault(1)
        assumeTrue("samba absent", added == 0)
        // Never "--no-process-group": on its way out smbd would stop everything around it.
        serve("smbd", "-F", "-s", conf.path)
        return true
    }

    @Test fun smb() {
        samba()
        val me = System.getProperty("user.name")
        wrongPassword { SmbDrive(server(Protocol.SMB, user = me), "faux") }
        SmbDrive(server(Protocol.SMB, user = me), "secret").use { all ->
            assertEquals(listOf("Lecture", "Mes fichiers"), all.list("").map { it.name }.sorted())
            assertEquals(Trouble.DENIED, assertThrows(FilesException::class.java) { all.makeDir("Lecture/x") }.trouble)
            assertNull(all.stat("Absent"))
            all.makeDir("Mes fichiers/d"); assertTrue(all.stat("Mes fichiers/d")!!.dir); all.delete("Mes fichiers/d")
        }
        check(SmbDrive(server(Protocol.SMB, "Mes fichiers", me), "secret"))
    }

    @Test fun offline() {
        for (p in Protocol.entries) assertEquals(p.name, Trouble.OFFLINE, assertThrows(java.io.IOException::class.java) { server(p, "x").drive("secret").list("") }.trouble())
    }
}
