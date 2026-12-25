package io.github.burnout293.explorer.files

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file or a folder, as its drive lists it. [size] is -1 when the drive does not know it. */
data class Entry(
    val name: String,
    val dir: Boolean,
    val size: Long = 0,
    val time: Long = 0,
    /** A symbolic link: never followed when something is deleted. */
    val link: Boolean = false,
) {
    val hidden: Boolean get() = name.startsWith(".")
}

data class Space(val total: Long, val free: Long)

/** Why something did not work, in terms the user can act on. */
enum class Trouble(val text: String) {
    MISSING("Ce fichier ou ce dossier n’existe plus"),
    DENIED("Accès refusé"),
    EXISTS("Ce nom est déjà pris ici"),
    FULL("Il n’y a pas assez de place"),
    OFFLINE("Appareil ou service injoignable"),
    LOGIN("Identifiants refusés"),
    INSIDE("Un dossier ne peut pas aller dans lui-même"),
    SAME("La source et la destination sont le même endroit"),
    DIFFERENT("La copie ne correspond pas à l’original : l’original est gardé"),
    UNSUPPORTED("Ce n’est pas possible ici"),
    FAILED("L’opération a échoué"),
}

class FilesException(val trouble: Trouble, cause: Throwable? = null, detail: String? = null) : IOException(detail ?: trouble.text, cause)

fun Throwable.trouble(): Trouble = when (this) {
    is FilesException -> trouble
    is java.nio.file.NoSuchFileException, is java.io.FileNotFoundException -> Trouble.MISSING
    is java.nio.file.AccessDeniedException, is SecurityException -> Trouble.DENIED
    is java.nio.file.FileAlreadyExistsException -> Trouble.EXISTS
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException,
    is java.net.NoRouteToHostException, is java.net.SocketException -> Trouble.OFFLINE
    else -> when {
        message?.contains("ENOSPC") == true || message?.contains("No space left") == true -> Trouble.FULL
        message?.contains("EACCES") == true || message?.contains("EPERM") == true || message?.contains("EROFS") == true -> Trouble.DENIED
        cause != null && cause !== this -> cause!!.trouble()
        else -> Trouble.FAILED
    }
}

/**
 * Somewhere files live: the phone, a USB key, a shared folder, a cloud. Paths are relative to its root, with
 * "/" between names and "" for the root itself. Every call may block and throws [IOException].
 */
interface Drive {
    val id: String
    val name: String
    val readOnly: Boolean get() = false

    /** Whether deleted files can wait in a bin here. */
    val hasBin: Boolean get() = false

    fun list(path: String): List<Entry>

    /** Null when there is nothing there. */
    fun stat(path: String): Entry?

    fun read(path: String, from: Long = 0): InputStream

    /** Creates or replaces a file. [size] is -1 when unknown. The file is complete once the stream is closed without error. */
    fun write(path: String, size: Long = -1): OutputStream

    fun makeDir(path: String)

    /** Never replaces: throws [Trouble.EXISTS] when [to] is taken. */
    fun rename(from: String, to: String)

    /** A file, a link, or an empty folder. */
    fun delete(path: String)

    fun setTime(path: String, time: Long) = Unit

    fun space(): Space? = null
}

object Paths {
    fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"
    fun parent(path: String) = path.substringBeforeLast('/', "")
    fun name(path: String) = path.substringAfterLast('/')
    fun parts(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }
    fun isInside(path: String, dir: String) = path == dir || path.startsWith("$dir/") || dir.isEmpty()

    /** A path received from outside, made safe: null when it tries to leave its root. */
    fun clean(path: String): String? {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        return if (parts.any { it == ".." || '\u0000' in it }) null else parts.joinToString("/")
    }

    /** What is wrong with a name typed by someone, or null. The rules of Windows: files travel. */
    fun problem(name: String): String? = when {
        name.isBlank() -> "Écris un nom"
        name == "." || name == ".." -> "Ce nom est réservé"
        name.any { it in "\\/:*?\"<>|" || it < ' ' } -> "Ces caractères sont interdits : \\ / : * ? \" < > |"
        name.encodeToByteArray().size > 240 -> "Ce nom est trop long"
        name.endsWith(".") || name.endsWith(" ") -> "Un nom ne finit pas par un point ni une espace"
        else -> null
    }

    /** "Photo.jpg" gives "Photo (2).jpg", then "Photo (3).jpg"... */
    fun free(name: String, dir: Boolean, taken: (String) -> Boolean): String {
        val dot = if (dir) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val end = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (taken("$stem ($n)$end")) n++
        return "$stem ($n)$end"
    }
}

/** Deletes a folder with all it holds. A link goes, never what it points to. */
fun Drive.deleteTree(path: String, cancelled: () -> Boolean = { false }) {
    val entry = stat(path) ?: return
    if (entry.dir && !entry.link) list(path).forEach {
        if (cancelled()) throw java.util.concurrent.CancellationException()
        deleteTree(Paths.join(path, it.name), cancelled)
    }
    delete(path)
}

/** Visits everything under [path], folders first. [visit] returns false to stay out of a folder. */
fun Drive.walk(path: String, visit: (String, Entry) -> Boolean) {
    for (entry in try { list(path) } catch (_: IOException) { return }) {
        val full = Paths.join(path, entry.name)
        if (visit(full, entry) && entry.dir && !entry.link) walk(full, visit)
    }
}
