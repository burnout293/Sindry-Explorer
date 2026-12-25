package io.github.burnout293.explorer.files

import java.util.Locale

/** What a file is, from its name. */
enum class Kind(val label: String, vararg val ends: String) {
    FOLDER("Dossier"),
    IMAGE("Image", "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif"),
    VIDEO("Vidéo", "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts"),
    AUDIO("Audio", "mp3", "flac", "ogg", "opus", "m4a", "aac", "wav", "amr"),
    PDF("PDF", "pdf"),
    TEXT("Texte", "txt", "md", "log", "json", "xml", "csv", "ini", "cfg", "conf", "yml", "yaml", "toml", "properties", "sh", "bat", "ps1", "py", "js", "ts", "css", "html", "htm", "kt", "java", "c", "h", "cpp", "sql", "srt", "gradle"),
    ARCHIVE("Archive", "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "txz", "jar", "cbz"),
    APP("Application", "apk", "apks", "xapk"),
    FLASH("Animation Flash", "swf"),
    DOCUMENT("Document", "doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "epub"),
    OTHER("Fichier"),
    ;

    companion object {
        private val byEnd = buildMap<String, Kind> { Kind.entries.forEach { kind -> kind.ends.forEach { putIfAbsent(it, kind) } } }
        fun of(entry: Entry): Kind = if (entry.dir) FOLDER else of(entry.name)
        fun of(name: String): Kind = byEnd[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}

enum class SortBy(val label: String) { NAME("Nom"), DATE("Date"), TYPE("Type"), SIZE("Taille") }

/** "Photo 2" before "Photo 10". */
object ByName : Comparator<String> {
    private val collator = java.text.Collator.getInstance(Locale.FRENCH).apply { strength = java.text.Collator.PRIMARY }

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val x = run(a, i)
            val y = run(b, j)
            val order = if (a[i].isDigit() && b[j].isDigit()) {
                val m = x.trimStart('0')
                val n = y.trimStart('0')
                if (m.length != n.length) m.length - n.length else m.compareTo(n)
            } else synchronized(collator) { collator.compare(x, y) }
            if (order != 0) return order
            i += x.length
            j += y.length
        }
        return ((a.length - i) - (b.length - j)).let { if (it != 0) it else a.compareTo(b) }
    }

    private fun run(text: String, from: Int): String {
        var end = from
        while (end < text.length && text[end].isDigit() == text[from].isDigit()) end++
        return text.substring(from, end)
    }
}

fun List<Entry>.arranged(by: SortBy, down: Boolean = false, hidden: Boolean = false): List<Entry> {
    val name = compareBy<Entry, String>(ByName) { it.name }
    val order = when (by) {
        SortBy.NAME -> name
        SortBy.DATE -> compareBy<Entry> { it.time }.then(name)
        SortBy.TYPE -> compareBy<Entry> { Kind.of(it).label }.then(name)
        SortBy.SIZE -> compareBy<Entry> { it.size }.then(name)
    }
    return filter { hidden || !it.hidden }.sortedWith(compareByDescending<Entry> { it.dir }.then(if (down) order.reversed() else order))
}

object Texts {
    fun size(bytes: Long): String {
        if (bytes < 0) return "Taille inconnue"
        if (bytes < 1000) return "$bytes o"
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 999.5 && unit < 3) {
            value /= 1000
            unit++
        }
        val digits = if (value < 9.95) 1 else 0
        return String.format(Locale.FRENCH, "%.${digits}f %s", value, listOf("Ko", "Mo", "Go", "To")[unit])
    }

    fun items(n: Int) = if (n == 0) "Vide" else if (n == 1) "1 élément" else "$n éléments"
}
