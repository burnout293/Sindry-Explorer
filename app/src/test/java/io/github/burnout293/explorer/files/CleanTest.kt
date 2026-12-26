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
        assertEquals(setOf("Vide/seul", "Vide/parent"), found.empty.map { it.first }.toSet())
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
            assertEquals(emptyList<String>(), Clean.scan(LocalDrive("t", "Test", folder.root), { false }).empty.map { it.first })
        } finally {
            closed.setReadable(true)
        }
    }
}
