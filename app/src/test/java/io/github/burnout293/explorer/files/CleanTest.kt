package io.github.burnout293.explorer.files

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CleanTest {
    @get:Rule val folder = TemporaryFolder()

    private fun put(path: String, bytes: ByteArray, time: Long = 0) = File(folder.root, path).run {
        parentFile!!.mkdirs()
        writeBytes(bytes)
        if (time > 0) setLastModified(time)
    }

    @Test fun finds_only_what_can_go() {
        val a = ByteArray(200_000) { (it * 7).toByte() }
        // Same size and same start, but another end: not a copy.
        val almost = a.copyOf().also { it[199_999] = 1 }
        put("Photos/a.jpg", a, 1_700_000_000_000)
        put("Download/a (1).jpg", a, 1_710_000_000_000)
        put("Download/presque.jpg", almost)
        put("Download/petit.txt", byteArrayOf(1))
        put("Documents/petit.txt", byteArrayOf(1))
        put("Android/data/x/cache.bin", a)
        put("Download/App.apk", ByteArray(10))
        put("Download/Autre.apk", ByteArray(11))
        put("Vide/point/.nomedia", ByteArray(0))
        for (d in listOf("Movies", "Vide/seul", "Vide/parent/enfant", "Android/media/z", "Vide/.cache")) File(folder.root, d).mkdirs()
        val drive = LocalDrive("t", "Test", folder.root)
        put("Download/b.jpg", a)
        Bin(drive).put("Download/b.jpg")
        val found = Clean.scan(drive, { it.endsWith("App.apk") })
        assertEquals(listOf(listOf("Photos/a.jpg", "Download/a (1).jpg")), found.twins.map { g -> g.map { it.first } })
        assertEquals(200_000, found.twinSize)
        assertEquals(setOf("Vide/seul", "Vide/parent"), found.idle.empty.map { it.path }.toSet())
        assertEquals(listOf("Download/App.apk"), found.apps.map { it.first })
        assertEquals(0, found.big.size)
    }

    @Test fun a_folder_that_cannot_be_read_is_not_called_empty() {
        put("Dossier/ferme/a.txt", byteArrayOf(1))
        val closed = File(folder.root, "Dossier/ferme")
        closed.setReadable(false)
        try {
            // Root reads everything.
            assumeTrue(closed.list() == null)
            assertEquals(emptyList<String>(), Idle.scan(LocalDrive("t", "Test", folder.root)).run { empty + old(Long.MAX_VALUE) }.map { it.path })
        } finally {
            closed.setReadable(true)
        }
    }

    @Test fun old_folders_are_known_by_their_latest_file() {
        val old = 1_400_000_000_000
        val new = 1_700_000_000_000
        val limit = 1_500_000_000_000
        val one = ByteArray(10)
        put("Vieux/a.txt", one, old)
        put("Vieux/sous/b.txt", one, old + 5000)
        put("Mixte/a.txt", one, old)
        put("Mixte/sous/recent.txt", one, new)
        put("Mixte/ancien/c.txt", one, old)
        // A hidden file counts too, and a file without a date may be from today.
        put("Cache/a.txt", one, old)
        put("Cache/.nomedia", one, new)
        put("SansDate/a.txt", one).also { File(folder.root, "SansDate/a.txt").setLastModified(0) }
        // Never offered, however old: usual folders, the camera, Android and hidden ones.
        for (path in listOf("Download/x.txt", "DCIM/Camera/p.jpg", "DCIM/Vacances/p.jpg", "Android/media/app/x", ".secret/x", "Documents/.git/x")) put(path, one, old)
        put("Documents/2014/x.txt", one, old)
        val idle = Idle.scan(LocalDrive("t", "Test", folder.root))
        assertEquals(listOf("Documents/2014", "Mixte/ancien", "Vieux"), idle.old(limit).map { it.path }.sorted())
        assertEquals(Idle.Folder("Vieux", old + 5000, 20, 2), idle.old(limit).first { it.path == "Vieux" })
        assertEquals(emptyList<Idle.Folder>(), idle.old(old))
        assertEquals(emptyList<Idle.Folder>(), idle.empty)
    }

    @Test fun months_follow_the_calendar() {
        fun day(y: Int, m: Int, d: Int) = java.util.Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }.timeInMillis
        assertEquals(day(2025, 2, 28), Idle.before(1, day(2025, 3, 31)))
        assertEquals(day(2020, 6, 15), Idle.before(60, day(2025, 6, 15)))
    }

    @Test fun a_link_is_never_an_empty_folder() {
        File(folder.root, "Loin").mkdirs()
        File(folder.root, "Loin/vide").mkdirs()
        java.nio.file.Files.createSymbolicLink(File(folder.root, "Projet").apply { mkdirs() }.toPath().resolve("lien"), File(folder.root, "Loin/vide").toPath())
        assertEquals(listOf("Loin"), Idle.scan(LocalDrive("t", "Test", folder.root)).empty.map { it.path })
    }
}
