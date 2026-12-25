package io.github.burnout293.explorer.files

import com.github.junrar.Archive as Rar
import com.github.junrar.rarfile.FileHeader as RarHeader
import java.io.Closeable
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarFile
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.CompressorStreamFactory

/** The archive is locked, or the password given is wrong. */
class LockedException(val wrong: Boolean) : IOException(if (wrong) "Mot de passe refusé" else "Mot de passe demandé")

/** An archive, seen as a folder that cannot change: to extract is to copy from it. */
class ArchiveDrive(val file: File, override val name: String, private val source: Source) : Drive, Closeable {
    /** What a format must give: its files, and how to read one. */
    interface Source : Closeable {
        /** Path in the archive, what it is, and how to open it. */
        val items: List<Item>
    }

    class Item(val path: String, val dir: Boolean, val size: Long, val time: Long, val open: () -> InputStream)

    override val id = "archive:${file.path}"
    override val readOnly get() = true
    private val folders = LinkedHashMap<String, LinkedHashMap<String, Entry>>().apply { put("", LinkedHashMap()) }
    private val openers = HashMap<String, Item>()

    init {
        for (item in source.items) {
            // A path that tries to leave the archive is an attack: it is left out.
            val path = Paths.clean(item.path)?.takeIf { it.isNotEmpty() } ?: continue
            folder(Paths.parent(path), item.time) ?: continue
            if (item.dir) folder(path, item.time) else if (path !in folders) {
                folders.getValue(Paths.parent(path))[Paths.name(path)] = Entry(Paths.name(path), false, item.size, item.time)
                openers[path] = item
            }
        }
    }

    /** Many archives do not list their folders. Null when a file already has this name. */
    private fun folder(path: String, time: Long): MutableMap<String, Entry>? {
        folders[path]?.let { return it }
        if (path in openers) return null
        val parent = folder(Paths.parent(path), time) ?: return null
        parent[Paths.name(path)] = Entry(Paths.name(path), true, 0, time)
        return LinkedHashMap<String, Entry>().also { folders[path] = it }
    }

    override fun list(path: String) = folders[path]?.values?.toList() ?: throw FilesException(Trouble.MISSING)

    override fun stat(path: String): Entry? = if (path.isEmpty()) Entry(name, true) else folders[Paths.parent(path)]?.get(Paths.name(path))

    override fun read(path: String, from: Long): InputStream {
        val item = openers[path] ?: throw FilesException(Trouble.MISSING)
        val input = item.open()
        var left = from
        while (left > 0) left -= input.skip(left).takeIf { it > 0 } ?: if (input.read() < 0) break else 1
        return input
    }

    override fun write(path: String, size: Long): OutputStream = throw FilesException(Trouble.DENIED)
    override fun makeDir(path: String) = throw FilesException(Trouble.DENIED)
    override fun rename(from: String, to: String) = throw FilesException(Trouble.DENIED)
    override fun delete(path: String) = throw FilesException(Trouble.DENIED)
    override fun close() = source.close()

    companion object {
        /** [temp] receives the unpacked tar when it is compressed. Throws [LockedException] when a password is needed. */
        fun open(file: File, temp: File, password: String? = null, cancelled: () -> Boolean = { false }): ArchiveDrive {
            val name = file.name.lowercase()
            val source = when {
                name.endsWith(".zip") || name.endsWith(".jar") || name.endsWith(".cbz") || name.endsWith(".apk") -> zip(file, password)
                name.endsWith(".7z") -> seven(file, password)
                name.endsWith(".rar") -> rar(file, password)
                name.endsWith(".tar") -> tar(file, null)
                else -> packed(file, temp, cancelled)
            }
            return ArchiveDrive(file, file.name, source)
        }

        private fun zip(file: File, password: String?): Source {
            val zip = try { ZipFile.builder().setFile(file).get() } catch (e: java.util.zip.ZipException) { throw broken(e) }
            val all = zip.entries.toList()
            if (all.none { it.generalPurposeBit.usesEncryption() }) return object : Source {
                override val items = all.map { e -> Item(e.name, e.isDirectory, e.size, e.time) { zip.getInputStream(e) } }
                override fun close() = zip.close()
            }
            zip.close()
            return lockedZip(file, password ?: throw LockedException(false))
        }

        private fun lockedZip(file: File, password: String): Source {
            val zip = net.lingala.zip4j.ZipFile(file, password.toCharArray())
            fun open(header: net.lingala.zip4j.model.FileHeader): InputStream = try {
                zip.getInputStream(header)
            } catch (e: net.lingala.zip4j.exception.ZipException) {
                throw if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) LockedException(true) else broken(e)
            }
            // The password is only checked when a file is read, down to its end for the oldest encryption.
            zip.fileHeaders.filter { it.isEncrypted && !it.isDirectory }.minByOrNull { it.uncompressedSize }?.let { header ->
                try {
                    open(header).use { if (header.uncompressedSize < 20_000_000) it.copyTo(Nowhere) else it.read() }
                } catch (e: LockedException) {
                    throw e
                } catch (_: IOException) {
                    throw LockedException(true)
                }
            }
            return object : Source {
                override val items = zip.fileHeaders.map { h -> Item(h.fileName, h.isDirectory, h.uncompressedSize, h.lastModifiedTimeEpoch) { open(h) } }
                override fun close() = zip.close()
            }
        }

        private fun seven(file: File, password: String?): Source {
            fun open(): SevenZFile = try {
                SevenZFile.builder().setFile(file).apply { if (password != null) setPassword(password.toCharArray()) }.get()
            } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                throw LockedException(false)
            } catch (e: IOException) {
                throw if (password != null) LockedException(true) else broken(e)
            }
            val seven = open()
            val all = seven.entries.toList()
            val smallest = all.filter { it.hasStream() }.minByOrNull { it.size }
            if (smallest != null && smallest.size < 20_000_000) try {
                seven.getInputStream(smallest).use { it.copyTo(Nowhere) }
            } catch (_: org.apache.commons.compress.PasswordRequiredException) {
                throw LockedException(false)
            } catch (e: IOException) {
                throw if (password != null) LockedException(true) else broken(e)
            }
            return object : Source {
                override val items = all.filterNot { it.isAntiItem }.map { e -> Item(e.name, e.isDirectory, e.size, if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0) { stream(e) } }
                private fun stream(e: SevenZArchiveEntry): InputStream = if (!e.hasStream()) java.io.ByteArrayInputStream(ByteArray(0)) else synchronized(seven) { seven.getInputStream(e) }
                override fun close() = seven.close()
            }
        }

        private fun rar(file: File, password: String?): Source {
            fun open(): Rar = try {
                Rar(file, password)
            } catch (e: com.github.junrar.exception.WrongPasswordException) {
                throw LockedException(password != null)
            } catch (e: com.github.junrar.exception.RarException) {
                throw if (password != null) LockedException(true) else broken(e)
            }
            val rar = open()
            if ((rar.isPasswordProtected || rar.isEncrypted) && password == null) {
                rar.close()
                throw LockedException(false)
            }
            // Reading the smallest file tells whether the password is the right one.
            if (password != null) rar.fileHeaders.filter { !it.isDirectory && it.isEncrypted }.minByOrNull { it.fullUnpackSize }?.let { h ->
                try {
                    rar.extractFile(h, Nowhere)
                } catch (e: com.github.junrar.exception.RarException) {
                    rar.close()
                    throw LockedException(true)
                }
            }
            return object : Source {
                override val items = rar.fileHeaders.map { h -> Item(h.fileName, h.isDirectory, h.fullUnpackSize, h.lastModifiedTime?.toMillis() ?: 0) { stream(h) } }
                // One reader for each file: this one is not made for two at a time.
                private fun stream(header: RarHeader): InputStream {
                    val own = open()
                    val same = own.fileHeaders.first { it.fileName == header.fileName }
                    return object : FilterInputStream(own.getInputStream(same)) {
                        override fun close() { super.close(); own.close() }
                    }
                }
                override fun close() = rar.close()
            }
        }

        private fun tar(file: File, temp: File?): Source {
            val tar = try { TarFile(file) } catch (e: Exception) { temp?.delete(); throw broken(e) }
            return object : Source {
                override val items = tar.entries.filter { it.isFile || it.isDirectory }.map { e: TarArchiveEntry -> Item(e.name, e.isDirectory, e.size, e.lastModifiedDate.time) { tar.getInputStream(e) } }
                override fun close() { tar.close(); temp?.delete() }
            }
        }

        /** .gz, .xz, .bz2: a compressed tar, or a single file. */
        private fun packed(file: File, temp: File, cancelled: () -> Boolean): Source {
            temp.parentFile?.mkdirs()
            try {
                file.inputStream().buffered().use { raw ->
                    CompressorStreamFactory(true).createCompressorInputStream(raw).use { input ->
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                if (cancelled()) throw CancellationException()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                temp.delete()
                throw if (e is CancellationException || e.trouble() == Trouble.FULL) e else broken(e)
            }
            val name = file.name.lowercase()
            if (name.endsWith(".tgz") || name.endsWith(".txz") || ".tar." in name) return tar(temp, temp)
            return object : Source {
                override val items = listOf(Item(file.name.substringBeforeLast('.'), false, temp.length(), file.lastModified()) { temp.inputStream() })
                override fun close() { temp.delete() }
            }
        }

        private fun broken(e: Throwable) = FilesException(Trouble.FAILED, e, "Cette archive est abîmée ou n’est pas lue par l’appli")
    }
}

private object Nowhere : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

/** Compresses files and folders into a zip, which only gets its name once complete. */
fun zip(from: Drive, paths: List<String>, to: Drive, target: String, cancelled: () -> Boolean = { false }, onProgress: (Progress) -> Unit = {}): Report {
    if (to.stat(target) != null) throw FilesException(Trouble.EXISTS)
    val all = mutableListOf<Triple<String, String, Entry>>()
    for (path in paths) {
        val entry = from.stat(path) ?: throw FilesException(Trouble.MISSING)
        val base = Paths.parent(path)
        all += Triple(path, entry.name, entry)
        if (entry.dir && !entry.link) from.walk(path) { p, e -> all += Triple(p, if (base.isEmpty()) p else p.removePrefix("$base/"), e); !cancelled() }
    }
    var progress = Progress(files = all.count { !it.third.dir }, bytes = all.sumOf { it.third.size.coerceAtLeast(0) })
    val temp = Paths.join(Paths.parent(target), Transfer.PART + java.lang.Long.toHexString(System.nanoTime()) + ".part")
    val buffer = ByteArray(256 * 1024)
    try {
        ZipOutputStream(to.write(temp).buffered(256 * 1024)).use { zip ->
            for ((path, name, entry) in all) {
                if (cancelled()) throw CancellationException()
                progress = progress.copy(name = entry.name)
                // Pictures, films and archives are already as small as they get.
                val packed = Kind.of(entry) in setOf(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.ARCHIVE, Kind.APP)
                zip.setLevel(if (packed) Deflater.NO_COMPRESSION else Deflater.DEFAULT_COMPRESSION)
                zip.putNextEntry(ZipEntry(if (entry.dir) "$name/" else name).apply { if (entry.time > 0) time = entry.time })
                if (!entry.dir) from.read(path).use { input ->
                    while (true) {
                        if (cancelled()) throw CancellationException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        zip.write(buffer, 0, n)
                        progress = progress.copy(bytesDone = progress.bytesDone + n)
                        onProgress(progress)
                    }
                }
                zip.closeEntry()
                if (!entry.dir) progress = progress.copy(filesDone = progress.filesDone + 1)
            }
        }
        to.rename(temp, target)
    } catch (e: Throwable) {
        runCatching { to.delete(temp) }
        throw e
    }
    return Report(paths.size, 0, emptyList())
}
