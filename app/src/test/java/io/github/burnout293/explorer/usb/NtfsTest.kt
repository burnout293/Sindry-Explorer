package io.github.burnout293.explorer.usb

import io.github.burnout293.explorer.files.FilesException
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class Image(file: File) : Blocks {
    private val bytes = RandomAccessFile(file, "r")
    override val size = bytes.length()
    override fun read(at: Long, into: ByteArray, off: Int, len: Int) { bytes.seek(at); bytes.readFully(into, off, len) }
    override fun close() = bytes.close()
}

/** Against volumes made and filled by ntfs-3g, when this machine has it and lets it mount one. */
class NtfsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun run(vararg command: String): Boolean = try {
        ProcessBuilder(*command).redirectErrorStream(true).start().run { inputStream.readBytes(); waitFor() == 0 }
    } catch (_: java.io.IOException) {
        false
    }

    private fun <T> filled(megas: Long, options: List<String>, fill: (File) -> T): Pair<File, T> {
        val image = File(folder.root, "image")
        RandomAccessFile(image, "rw").use { it.setLength(megas shl 20) }
        assumeTrue("mkntfs absent", run("/usr/sbin/mkntfs", "-F", "-f", "-q", "-L", "Disque é", *options.toTypedArray(), image.path))
        val at = folder.newFolder("mnt")
        assumeTrue("montage refusé", run("ntfs-3g", "-o", "compression,streams_interface=xattr", image.path, at.path))
        val value = try { fill(at) } finally { run("umount", at.path); run("fusermount", "-u", at.path) }
        return image to value
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** What the real driver sees, and what the app sees, of everything there is. */
    private fun tree(root: File): Map<String, String> = root.walkTopDown().filter { it != root && it.toRelativeString(root).split('/')[0] != "System Volume Information" }.associate { it.toRelativeString(root) to if (it.isDirectory) "d" else hash(it.readBytes()) }
    private fun tree(drive: NtfsDrive, path: String = ""): Map<String, String> = drive.list(path).filter { it.name != "System Volume Information" }.flatMap { e ->
        val p = if (path.isEmpty()) e.name else "$path/${e.name}"
        if (e.dir) listOf(p to "d") + tree(drive, p).toList() else listOf(p to drive.read(p).use { hash(it.readBytes()) }).also { assertEquals(p, drive.stat(p)!!.size, drive.read(p).use { s -> s.readBytes().size.toLong() }) }
    }.toMap()

    private fun fill(at: File): Map<String, String> {
        val random = java.util.Random(7)
        File(at, "petit é.txt").writeText("dedans")
        File(at, "vide").createNewFile()
        File(at, "gros.bin").writeBytes(ByteArray(9_000_001).also(random::nextBytes))
        // Enough names to spread the folder over many pages.
        File(at, "plein").mkdir()
        for (i in 1..1500) File(at, "plein/Un nom assez long pour remplir numéro $i.txt").writeText("n$i")
        for (i in 1..1500 step 3) File(at, "plein/Un nom assez long pour remplir numéro $i.txt").delete()
        File(at, "a/b/c/d").mkdirs()
        File(at, "a/b/c/d/fond.txt").writeText("fond")
        // A hole in the middle.
        RandomAccessFile(File(at, "troué.bin"), "rw").use { it.write(ByteArray(5000) { 1 }); it.seek(3_000_000); it.write(ByteArray(5000) { 2 }) }
        // Written in turn, so that both are in many pieces.
        RandomAccessFile(File(at, "morceaux 1.bin"), "rw").use { x -> RandomAccessFile(File(at, "morceaux 2.bin"), "rw").use { y ->
            val b = ByteArray(4096)
            for (i in 0 until 1200) { random.nextBytes(b); x.write(b); x.fd.sync(); random.nextBytes(b); y.write(b); y.fd.sync() }
        } }
        // Compressed as Windows does when asked to save space.
        File(at, "serré").mkdir()
        run("setfattr", "-n", "system.ntfs_attrib", "-v", "0x10080000", File(at, "serré").path)
        File(at, "serré/texte.txt").writeText((1..60_000).joinToString("\n") { "ligne $it du texte qui se répète ${it % 17}" })
        File(at, "serré/hasard.bin").writeBytes(ByteArray(500_000).also(random::nextBytes))
        File(at, "serré/mixte.bin").writeBytes(ByteArray(900_000) { if (it / 70_000 % 2 == 0) 5 else random.nextInt().toByte() })
        return tree(at)
    }

    @Test fun reads_what_the_real_driver_wrote() {
        val (image, wanted) = filled(96, emptyList(), ::fill)
        NtfsDrive("n", "Disque", Cached(Image(image))).use { drive ->
            assertEquals("Disque é", drive.name)
            assertEquals(wanted, tree(drive))
            assertTrue(wanted.size > 1000)
            val gros = drive.read("gros.bin").use { it.readBytes() }
            assertArrayEquals(gros.copyOfRange(5_000_123, 9_000_001), drive.read("gros.bin", 5_000_123).use { it.readBytes() })
            assertEquals(0, drive.read("gros.bin", 9_000_001).use { it.readBytes() }.size)
            assertEquals("fond", drive.read("A/B/c/D/fond.TXT").use { it.readBytes().decodeToString() })
            assertEquals(null, drive.stat("a/rien"))
            val space = drive.space()!!
            assertTrue(space.free in 1 until space.total)
            assertTrue(runCatching { drive.delete("vide") }.exceptionOrNull() is FilesException)
            assertTrue(kotlin.math.abs(drive.stat("vide")!!.time - System.currentTimeMillis()) < 600_000)
        }
    }

    @Test fun compressed_files_were_really_compressed() {
        assumeTrue("setfattr absent", runCatching { ProcessBuilder("setfattr", "--version").start().waitFor() }.getOrDefault(1) == 0)
        val (image, used) = filled(32, emptyList()) { at ->
            File(at, "serré").mkdir()
            run("setfattr", "-n", "system.ntfs_attrib", "-v", "0x10080000", File(at, "serré").path)
            File(at, "serré/zeros.txt").writeText("abc".repeat(700_000))
            ProcessBuilder("stat", "-c", "%b", File(at, "serré/zeros.txt").path).start().inputStream.readBytes().decodeToString().trim().toLong() * 512
        }
        assertTrue("$used", used < 1_000_000)
        NtfsDrive("n", "x", Image(image)).use { assertEquals("abc".repeat(700_000), it.read("serré/zeros.txt").use { s -> s.readBytes().decodeToString() }) }
    }

    @Test fun small_and_big_clusters() {
        for (cluster in listOf("512", "65536")) {
            val (image, wanted) = filled(64, listOf("-c", cluster)) { at ->
                for (i in 1..200) File(at, "fichier $i.txt").writeText("x".repeat(i * 37))
                File(at, "d").mkdir()
                File(at, "d/e.bin").writeBytes(ByteArray(2_000_000) { (it % 251).toByte() })
                tree(at)
            }
            NtfsDrive("n", "x", Cached(Image(image))).use { assertEquals(wanted, tree(it)) }
            File(folder.root, "mnt").delete()
        }
    }

    @Test fun finds_the_partitions() {
        val disk = File(folder.root, "disque")
        for (label in listOf("dos", "gpt")) {
            disk.delete()
            RandomAccessFile(disk, "rw").use { it.setLength(64L shl 20) }
            val script = if (label == "dos") "label: dos\nstart=2048,size=20480,type=7\nstart=30000,size=80000,type=5\nstart=32048,size=20480,type=c\nstart=60000,size=20480,type=7\n" else "label: gpt\nstart=2048,size=20480\nstart=30000,size=20480\n"
            val p = try { ProcessBuilder("sfdisk", "-q", disk.path).redirectErrorStream(true).start() } catch (_: java.io.IOException) { assumeTrue("sfdisk absent", false); return }
            p.outputStream.use { it.write(script.encodeToByteArray()) }
            assumeTrue(p.inputStream.readBytes().decodeToString(), p.waitFor() == 0)
            val part = File(folder.root, "part")
            RandomAccessFile(part, "rw").use { it.setLength(20480L * 512) }
            assumeTrue(run("/usr/sbin/mkntfs", "-F", "-f", "-q", "-L", label, "-p", "2048", part.path))
            RandomAccessFile(disk, "rw").use { it.seek(2048L * 512); it.write(part.readBytes()) }
            val found = Partitions.find(Image(disk))
            assertEquals(if (label == "dos") listOf("NTFS", "autre", "autre") else listOf("NTFS", "autre"), found.map { it.format })
            assertEquals(20480L * 512, found[0].blocks.size)
            assertEquals(label, NtfsDrive("n", "x", found[0].blocks).name)
        }
    }

    @Test(timeout = 30_000) fun a_damaged_volume_gives_an_error_and_nothing_else() {
        val (image, _) = filled(16, emptyList()) { at -> for (i in 1..50) File(at, "f$i").writeText("a".repeat(i * 100)) }
        val good = image.readBytes()
        val random = java.util.Random(3)
        repeat(60) {
            val bad = good.copyOf()
            repeat(400) { bad[random.nextInt(300_000)] = random.nextInt().toByte() }
            image.writeBytes(bad)
            try {
                NtfsDrive("n", "x", Image(image)).use { d -> d.list("").take(60).forEach { e -> runCatching { d.read(e.name).use { it.read(ByteArray(100_000)) } }.exceptionOrNull()?.let { x -> if (x !is java.io.IOException) throw x } } }
            } catch (_: java.io.IOException) {
            }
        }
    }
}
