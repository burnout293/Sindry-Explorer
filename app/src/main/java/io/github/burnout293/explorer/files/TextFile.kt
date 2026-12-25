package io.github.burnout293.explorer.files

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** A text with what must be kept to write it back as it was: its encoding, its mark, its line ends. */
class TextFile(val text: String, val charset: Charset, val mark: ByteArray, val windowsLines: Boolean) {
    /** Null when [text] has a character that the encoding of the file cannot hold. */
    fun bytes(text: String): ByteArray? {
        val full = if (windowsLines) text.replace("\n", "\r\n") else text
        return if (charset.newEncoder().canEncode(full)) mark + full.toByteArray(charset) else null
    }

    companion object {
        private val marks = listOf(byteArrayOf(-17, -69, -65) to Charsets.UTF_8, byteArrayOf(-1, -2) to Charsets.UTF_16LE, byteArrayOf(-2, -1) to Charsets.UTF_16BE)

        /** Null when this is not text. */
        fun of(bytes: ByteArray): TextFile? {
            val known = marks.firstOrNull { (mark, _) -> bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it] } }
            val mark = known?.first ?: ByteArray(0)
            if (known == null && bytes.any { it == 0.toByte() }) return null
            val body = ByteBuffer.wrap(bytes, mark.size, bytes.size - mark.size)
            var charset = known?.second ?: Charsets.UTF_8
            val raw = try {
                charset.newDecoder().decode(body).toString()
            } catch (_: CharacterCodingException) {
                if (known != null) return null
                charset = Charset.forName("windows-1252")
                String(bytes, charset)
            }
            val windows = "\r\n" in raw && raw.count { it == '\n' } == raw.windowed(2).count { it == "\r\n" }
            return TextFile(if (windows) raw.replace("\r\n", "\n") else raw, charset, mark, windows)
        }
    }
}

/** Replaces the content of a file, which stays as it was until the new one is complete. */
fun Drive.replace(path: String, bytes: ByteArray) {
    val temp = Paths.join(Paths.parent(path), Transfer.PART + java.lang.Long.toHexString(System.nanoTime()) + ".part")
    val old = temp.removeSuffix(".part") + ".old"
    try {
        write(temp, bytes.size.toLong()).use { it.write(bytes) }
        if (!read(temp).use { it.readBytes() }.contentEquals(bytes)) throw FilesException(Trouble.DIFFERENT)
        val there = stat(path) != null
        if (there) rename(path, old)
        try {
            rename(temp, path)
        } catch (e: java.io.IOException) {
            if (there) rename(old, path)
            throw e
        }
        if (there) delete(old)
    } catch (e: java.io.IOException) {
        runCatching { delete(temp) }
        throw e
    }
}
