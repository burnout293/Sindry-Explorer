package io.github.burnout293.explorer.files

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/** A folder of the phone: its storage, or a USB key that Android has mounted. */
class LocalDrive(
    override val id: String,
    override val name: String,
    val root: File,
    override val readOnly: Boolean = false,
    override val hasBin: Boolean = true,
) : Drive {
    fun file(path: String): File = if (path.isEmpty()) root else File(root, path)

    override fun list(path: String): List<Entry> {
        val dir = file(path)
        val names = dir.list() ?: throw FilesException(if (dir.exists()) Trouble.DENIED else Trouble.MISSING)
        return names.filterNot { path.isEmpty() && it == Bin.FOLDER }.mapNotNull { entry(File(dir, it).toPath()) }
    }

    override fun stat(path: String): Entry? = entry(file(path).toPath())

    private fun entry(path: Path): Entry? {
        val own = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: java.io.IOException) {
            return null
        }
        val shown = if (!own.isSymbolicLink) own else try {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } catch (_: java.io.IOException) {
            own
        }
        return Entry(path.fileName?.toString().orEmpty(), shown.isDirectory, if (shown.isDirectory) 0 else shown.size(), shown.lastModifiedTime().toMillis(), own.isSymbolicLink)
    }

    override fun read(path: String, from: Long): InputStream {
        val stream = FileInputStream(file(path))
        if (from > 0) stream.channel.position(from)
        return stream
    }

    override fun write(path: String, size: Long): OutputStream = object : FileOutputStream(guard(path)) {
        // On a USB key, "copied" must mean written: it may be pulled out right after.
        override fun close() {
            try {
                if (channel.isOpen) fd.sync()
            } catch (_: java.io.SyncFailedException) {
                // Some file systems cannot promise it.
            }
            super.close()
        }
    }

    override fun makeDir(path: String) {
        Files.createDirectory(guard(path).toPath())
    }

    override fun rename(from: String, to: String) {
        val source = guard(from)
        val target = guard(to)
        // "photo" to "Photo" is the same file on a storage that ignores case.
        val same = target.exists() && runCatching { Files.isSameFile(source.toPath(), target.toPath()) }.getOrDefault(false)
        if (!same && Files.exists(target.toPath(), NOFOLLOW_LINKS)) throw FilesException(Trouble.EXISTS)
        if (!source.renameTo(target)) throw FilesException(if (source.exists()) Trouble.DENIED else Trouble.MISSING)
    }

    override fun delete(path: String) {
        require(path.isNotEmpty())
        Files.delete(guard(path).toPath())
    }

    override fun setTime(path: String, time: Long) {
        if (time > 0) file(path).setLastModified(time)
    }

    override fun space(): Space = Space(root.totalSpace, root.usableSpace)

    private fun guard(path: String): File = if (readOnly) throw FilesException(Trouble.DENIED) else file(path)
}
