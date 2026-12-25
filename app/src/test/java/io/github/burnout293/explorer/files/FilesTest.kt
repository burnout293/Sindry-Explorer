package io.github.burnout293.explorer.files

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilesTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var a: LocalDrive
    private lateinit var b: LocalDrive

    @Before fun setUp() {
        a = LocalDrive("a", "A", folder.newFolder("a"))
        b = LocalDrive("b", "B", folder.newFolder("b"))
    }

    private fun LocalDrive.put(path: String, text: String) = file(path).apply { parentFile!!.mkdirs() }.writeText(text)
    private fun LocalDrive.text(path: String) = file(path).readText()
    private fun LocalDrive.all() = root.walk().filter { it.isFile }.map { it.relativeTo(root).path }.sorted().toList()

    @Test fun copiesAFolderWithItsDates() {
        a.put("d/x/1.txt", "un"); a.put("d/2.txt", "deux"); a.file("d/2.txt").setLastModified(1_000_000_000_000)
        var last = Progress()
        val report = Transfer(a, listOf("d"), b, "", move = false) { last = it }.run()
        assertEquals(Report(1, 0, emptyList()), report)
        assertEquals(listOf("d/2.txt", "d/x/1.txt"), b.all())
        assertEquals(1_000_000_000_000, b.file("d/2.txt").lastModified())
        assertEquals(2, last.filesDone); assertEquals(last.bytes, last.bytesDone)
        assertEquals("un", a.text("d/x/1.txt"))
    }

    @Test fun neverReplacesWithoutAChoice() {
        a.put("f.txt", "neuf"); b.put("f.txt", "vieux")
        val transfer = Transfer(a, listOf("f.txt"), b, "", move = true)
        assertEquals(listOf("f.txt"), transfer.clashes())
        assertEquals(listOf("f.txt" to Trouble.EXISTS), transfer.run().failed)
        assertEquals("vieux", b.text("f.txt")); assertEquals("neuf", a.text("f.txt"))
    }

    @Test fun eachChoiceDoesWhatItSays() {
        a.put("f.txt", "neuf"); b.put("f.txt", "vieux")
        assertEquals(1, Transfer(a, listOf("f.txt"), b, "", false, Clash.SKIP).run().skipped)
        assertEquals("vieux", b.text("f.txt"))
        Transfer(a, listOf("f.txt"), b, "", false, Clash.BOTH).run()
        assertEquals("neuf", b.text("f (2).txt")); assertEquals("vieux", b.text("f.txt"))
        Transfer(a, listOf("f.txt"), b, "", true, Clash.REPLACE).run()
        assertEquals("neuf", b.text("f.txt")); assertNull(a.stat("f.txt"))
        assertEquals(listOf("f (2).txt", "f.txt"), b.all())
    }

    @Test fun mergesFoldersAndKeepsWhatIsSkipped() {
        a.put("d/same.txt", "neuf"); a.put("d/new.txt", "n"); b.put("d/same.txt", "vieux"); b.put("d/old.txt", "o")
        Transfer(a, listOf("d"), b, "", true, Clash.SKIP).run()
        assertEquals("vieux", b.text("d/same.txt")); assertEquals("o", b.text("d/old.txt")); assertEquals("n", b.text("d/new.txt"))
        assertEquals(listOf("d/same.txt"), a.all())
    }

    @Test fun aFileNeverReplacesAFolder() {
        a.put("x", "fichier"); b.put("x/inside.txt", "précieux")
        assertEquals(Trouble.EXISTS, Transfer(a, listOf("x"), b, "", true, Clash.REPLACE).run().failed.single().second)
        assertEquals("précieux", b.text("x/inside.txt")); assertEquals("fichier", a.text("x"))
    }

    @Test fun aFolderCannotGoIntoItself() {
        a.put("d/e/f.txt", "x")
        assertEquals(Trouble.INSIDE, Transfer(a, listOf("d"), a, "d/e", true).run().failed.single().second)
        assertEquals(Trouble.INSIDE, Transfer(a, listOf("d"), a, "d", false).run().failed.single().second)
        assertEquals(listOf("d/e/f.txt"), a.all())
        // Same beginning, but another folder.
        a.file("dd").mkdir()
        assertEquals(1, Transfer(a, listOf("d"), a, "dd", true).run().done)
    }

    @Test fun copyInPlaceMakesASecondOne() {
        a.put("f.txt", "x")
        Transfer(a, listOf("f.txt"), a, "", false).run(); Transfer(a, listOf("f.txt"), a, "", false).run()
        assertEquals(listOf("f (2).txt", "f (3).txt", "f.txt"), a.all())
        assertEquals(1, Transfer(a, listOf("f.txt"), a, "", true, Clash.REPLACE).run().skipped)
        assertEquals("x", a.text("f.txt"))
    }

    /** A drive that spoils what is written, like a failing key. */
    private class Spoiler(private val real: LocalDrive) : Drive by real {
        override fun write(path: String, size: Long): OutputStream {
            val out = real.write(path, size)
            return object : OutputStream() {
                override fun write(b: Int) = out.write(b xor 1)
                override fun close() = out.close()
            }
        }
    }

    @Test fun aSpoiledCopyKeepsTheOriginal() {
        a.put("f.txt", "important"); b.put("f.txt", "vieux")
        assertEquals(Trouble.DIFFERENT, Transfer(a, listOf("f.txt"), Spoiler(b), "", true, Clash.REPLACE).run().failed.single().second)
        assertEquals("important", a.text("f.txt")); assertEquals("vieux", b.text("f.txt")); assertEquals(listOf("f.txt"), b.all())
    }

    @Test fun twoViewsOfOnePlaceDoNotLoseTheFile() {
        a.put("f.txt", "important")
        val other = LocalDrive("root", "Vu autrement", a.root)
        assertEquals(Trouble.SAME, Transfer(a, listOf("f.txt"), other, "", true, Clash.REPLACE).run().failed.single().second)
        assertEquals("important", a.text("f.txt")); assertEquals(listOf("f.txt"), a.all())
    }

    @Test fun aCancelledMoveLeavesTheOriginalAndNoRest() {
        a.put("f.bin", "x".repeat(2_000_000))
        var read = 0L
        assertThrows(CancellationException::class.java) { Transfer(a, listOf("f.bin"), b, "", true, null, { read > 300_000 }) { read = it.bytesDone }.run() }
        assertEquals(2_000_000, a.file("f.bin").length()); assertEquals(emptyList<String>(), b.all())
    }

    @Test fun aFailingReadLeavesNoRest() {
        a.put("f.bin", "x".repeat(600_000))
        val broken = object : Drive by a {
            override fun read(path: String, from: Long): InputStream = object : InputStream() {
                var n = 0
                override fun read() = if (n++ > 1000) throw java.net.SocketException("coupé") else 1
            }
        }
        assertEquals(Trouble.OFFLINE, Transfer(broken, listOf("f.bin"), b, "", true).run().failed.single().second)
        assertEquals(emptyList<String>(), b.all()); assertTrue(a.file("f.bin").exists())
    }

    @Test fun aFullDriveIsSaidBeforeStarting() {
        a.put("f.txt", "12345")
        val full = object : Drive by b { override fun space() = Space(10, 4) }
        assertEquals(Trouble.FULL, assertThrows(FilesException::class.java) { Transfer(a, listOf("f.txt"), full, "", true).run() }.trouble)
    }

    @Test fun deletingALinkSparesItsTarget() {
        a.put("real/f.txt", "x"); a.file("d").mkdir()
        Files.createSymbolicLink(a.file("d/link").toPath(), a.file("real").toPath())
        a.deleteTree("d")
        assertEquals(listOf("real/f.txt"), a.all()); assertFalse(a.file("d").exists())
    }

    @Test fun binGivesBackAndExpires() {
        a.put("d/f.txt", "un"); val bin = Bin(a)
        bin.put("d/f.txt", now = 1000); a.put("d/f.txt", "deux")
        assertEquals(listOf("d"), a.list("").map { it.name })
        assertEquals("d/f (2).txt", bin.restore(bin.list().single())); assertEquals("un", a.text("d/f (2).txt"))
        assertEquals(emptyList<Bin.Item>(), bin.list())
        bin.put("d", now = 1000)
        assertEquals(0, bin.expire(30, 1000 + 30 * Bin.DAY)); assertEquals(0, bin.expire(0, Long.MAX_VALUE / 2))
        assertEquals("d", bin.restore(bin.list().single())); bin.put("d", now = 1000)
        assertEquals(1, bin.expire(30, 1001 + 30 * Bin.DAY))
        assertEquals(listOf(".nomedia"), File(a.root, Bin.FOLDER).list()!!.toList())
    }

    @Test fun binSurvivesALostNote() {
        a.put("d/f.txt", "un"); val bin = Bin(a); val id = bin.put("d/f.txt")
        a.file("${Bin.FOLDER}/$id.json").delete()
        assertEquals("f.txt", bin.restore(bin.list().single()))
    }

    @Test fun names() {
        assertNull(Paths.clean("../x")); assertNull(Paths.clean("a/..\\..\\b")); assertEquals("a/b", Paths.clean("//a/./b/"))
        assertNull(Paths.problem("Photo été.jpg")); assertTrue(Paths.problem("a/b") != null); assertTrue(Paths.problem("..") != null)
        assertEquals("a (2)", Paths.free("a", true) { it == "a" }); assertEquals(".nom (2)", Paths.free(".nom", false) { false })
        assertEquals("v1.2 (2)", Paths.free("v1.2", true) { false })
    }

    @Test fun ordersAndSizes() {
        val list = listOf("Photo 10.jpg", "photo 2.jpg", "Été", "ete2", "Zoo").map { Entry(it, it == "Zoo") }
        assertEquals(listOf("Zoo", "Été", "ete2", "photo 2.jpg", "Photo 10.jpg"), list.arranged(SortBy.NAME).map { it.name })
        assertEquals("999 o", Texts.size(999)); assertEquals("1,0 Ko", Texts.size(1000)); assertEquals("1,0 Mo", Texts.size(999_900)); assertEquals("15 Mo", Texts.size(14_600_000))
        assertEquals(Kind.VIDEO, Kind.of("a.TS")); assertEquals(Kind.OTHER, Kind.of("sans"))
    }
}
