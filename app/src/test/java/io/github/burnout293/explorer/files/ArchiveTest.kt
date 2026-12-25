package io.github.burnout293.explorer.files

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var home: LocalDrive
    private lateinit var out: LocalDrive

    @Before fun setUp() {
        home = LocalDrive("h", "H", folder.newFolder("h"))
        out = LocalDrive("o", "O", folder.newFolder("o"))
        home.file("d/été").mkdirs()
        home.file("d/été/a.txt").writeText("bonjour ".repeat(5000))
        home.file("d/b.bin").writeBytes(ByteArray(300_000) { (it * 31 % 251).toByte() })
        home.file("d/vide.txt").writeText("")
    }

    private fun sh(vararg command: String) {
        val process = try { ProcessBuilder(*command).directory(home.root).redirectErrorStream(true).start() } catch (_: java.io.IOException) { null }
        assumeTrue("${command[0]} absent", process != null)
        val text = process!!.inputStream.bufferedReader().readText()
        assertEquals(text, 0, process.waitFor())
    }

    private fun check(name: String, password: String? = null) {
        ArchiveDrive.open(home.file(name), folder.root.resolve("temp"), password).use { archive ->
            assertEquals(listOf("d"), archive.list("").map { it.name })
            assertEquals("bonjour", archive.read("d/été/a.txt", 39_992).use { it.readBytes().decodeToString() }.trim())
            val report = Transfer(archive, listOf("d"), out, "", false).run()
            assertEquals(Report(1, 0, emptyList()), report)
        }
        for (path in listOf("d/été/a.txt", "d/b.bin", "d/vide.txt")) assertTrue(path, home.file(path).readBytes().contentEquals(out.file(path).readBytes()))
    }

    @Test fun ownZip() {
        zip(home, listOf("d"), home, "x.zip")
        check("x.zip")
        assertThrows(FilesException::class.java) { zip(home, listOf("d"), home, "x.zip") }
        assertEquals(listOf("d", "x.zip"), home.list("").map { it.name }.sorted())
    }

    @Test fun seven() { sh("7z", "a", "x.7z", "d"); check("x.7z") }
    @Test fun rars() {
        for (version in listOf("5")) {
            sh("rar", "a", "v$version.rar", "d"); check("v$version.rar"); out.deleteTree("d")
            for (lock in listOf("-psecret", "-hpsecret")) {
                sh("rar", "a", lock, "v$version$lock.rar", "d")
                assertEquals(lock, false, assertThrows(LockedException::class.java) { check("v$version$lock.rar") }.wrong)
                assertEquals(lock, true, assertThrows(LockedException::class.java) { check("v$version$lock.rar", "faux") }.wrong)
                check("v$version$lock.rar", "secret"); out.deleteTree("d")
            }
        }
    }
    @Test fun lockedSeven() {
        sh("7z", "a", "-psecret", "-mhe=on", "x.7z", "d")
        assertEquals(false, assertThrows(LockedException::class.java) { check("x.7z") }.wrong)
        assertEquals(true, assertThrows(LockedException::class.java) { check("x.7z", "faux") }.wrong)
        check("x.7z", "secret")
    }
    @Test fun lockedSevenWithVisibleNames() {
        sh("7z", "a", "-psecret", "x.7z", "d")
        assertEquals(false, assertThrows(LockedException::class.java) { check("x.7z") }.wrong)
        assertEquals(true, assertThrows(LockedException::class.java) { check("x.7z", "faux") }.wrong)
        check("x.7z", "secret")
    }
    @Test fun lockedZips() {
        for (method in listOf("ZipCrypto", "AES256")) {
            sh("7z", "a", "-tzip", "-psecret", "-mem=$method", "$method.zip", "d")
            assertEquals(false, assertThrows(LockedException::class.java) { check("$method.zip") }.wrong)
            assertEquals(true, assertThrows(LockedException::class.java) { check("$method.zip", "faux") }.wrong)
            check("$method.zip", "secret")
            out.deleteTree("d")
        }
    }
    @Test fun tars() {
        for ((flag, end) in listOf("cf" to "tar", "czf" to "tar.gz", "cJf" to "txz", "cjf" to "tar.bz2")) {
            sh("tar", flag, "x.$end", "d")
            check("x.$end")
            out.deleteTree("d")
        }
        assertTrue(folder.root.resolve("temp").let { !it.exists() })
    }
    @Test fun singleGz() {
        sh("sh", "-c", "gzip -k d/b.bin")
        ArchiveDrive.open(home.file("d/b.bin.gz"), folder.root.resolve("temp")).use { assertEquals(300_000, it.list("").single { e -> e.name == "b.bin" }.size) }
    }

    @Test fun aHostileZipStaysInItsFolder() {
        ZipOutputStream(home.file("bad.zip").outputStream()).use { z ->
            for (name in listOf("../dehors.txt", "a/../../dehors.txt", "/abs.txt", "ok.txt", "ok.txt/x")) { z.putNextEntry(ZipEntry(name)); z.write(1); z.closeEntry() }
        }
        ArchiveDrive.open(home.file("bad.zip"), folder.root.resolve("temp")).use { a ->
            assertEquals(listOf("abs.txt", "ok.txt"), a.list("").map { it.name }.sorted())
            assertNull(a.stat("../dehors.txt"))
            Transfer(a, a.list("").map { it.name }, out, "", false).run()
        }
        assertEquals(setOf("h", "o"), folder.root.list()!!.toSet())
    }

    @Test fun brokenArchivesSaySo() {
        for (end in listOf("zip", "7z", "rar", "tar.gz", "xz")) {
            home.file("x.$end").writeText("pas une archive ".repeat(100))
            assertThrows(end, java.io.IOException::class.java) { ArchiveDrive.open(home.file("x.$end"), folder.root.resolve("temp")) }
        }
    }

    @Test fun rootShell() {
        val root = RootDrive("sh", readOnly = false, root = home.root.path)
        val nasty = "l'été \$(touch raté) \"x\".txt"
        home.file(nasty).writeText("contenu")
        java.nio.file.Files.createSymbolicLink(home.file("lien").toPath(), home.file("d").toPath())
        java.nio.file.Files.createSymbolicLink(home.file("mort").toPath(), File("/nulle/part").toPath())
        assertEquals(home.list("").sortedBy { it.name }.map { listOf(it.name, it.dir, it.link) }, root.list("").sortedBy { it.name }.map { listOf(it.name, it.dir, it.link) })
        assertEquals("tenu", root.read(nasty, 3).use { it.readBytes().decodeToString() })
        assertNull(root.stat("absent"))
        // The same folder seen two ways: the copy ends all the same.
        assertEquals(1, Transfer(home, listOf("d"), root, "lien", false).run().done)
        assertTrue(home.file("d/d/b.bin").exists())
        root.makeDir("copie")
        assertEquals(1, Transfer(home, listOf(nasty), root, "copie", true).run().done)
        assertEquals("contenu", home.file("copie/$nasty").readText())
        root.deleteTree("lien")
        assertTrue(home.file("d/b.bin").exists())
        assertThrows(FilesException::class.java) { root.rename("copie", "d") }
        assertThrows(FilesException::class.java) { RootDrive("sh", root = home.root.path).delete("d") }
        root.deleteTree("d")
        assertNull(root.stat("d"))
    }

    @Test fun textKeepsItsShape() {
        fun again(bytes: ByteArray) = TextFile.of(bytes)!!.let { it.bytes(it.text) }!!
        for (b in listOf("é\r\nb\r\n".toByteArray(), "é\nb".toByteArray(Charsets.ISO_8859_1), byteArrayOf(-1, -2) + "aé\r\n".toByteArray(Charsets.UTF_16LE), "a\r\nb\n".toByteArray(), ByteArray(0))) assertTrue(b.contentEquals(again(b)))
        assertNull(TextFile.of(byteArrayOf(1, 0, 2)))
        assertNull(TextFile.of("é".toByteArray(Charsets.ISO_8859_1))!!.bytes("日本"))
        home.replace("d/vide.txt", "x".toByteArray())
        assertEquals("x", home.file("d/vide.txt").readText()); assertEquals(3, home.list("d").size)
    }
}
