package io.github.burnout293.explorer.files

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** The whole system, through the shell of a rooted phone. [shell] is "su", or "sh" in the tests. */
class RootDrive(private val shell: String = "su", override val readOnly: Boolean = true, private val root: String = "") : Drive {
    override val id = "root"
    override val name = "Système"

    private fun full(path: String) = quote("$root/$path")
    private fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"

    private fun start(command: String): Process = try {
        ProcessBuilder(shell, "-c", command).start()
    } catch (e: IOException) {
        throw FilesException(Trouble.DENIED, e, "Ce téléphone n’a pas d’accès root")
    }

    private fun run(command: String): String {
        val process = start(command)
        process.outputStream.close()
        // Read apart: a full error pipe would stop the command.
        val errors = StringBuilder()
        val reader = Thread { errors.append(process.errorStream.bufferedReader().readText()) }.apply { start() }
        val text = process.inputStream.bufferedReader().readText()
        reader.join()
        if (process.waitFor() != 0) throw failure(errors.toString())
        return text
    }

    private fun failure(text: String) = FilesException(
        when {
            "No such file" in text -> Trouble.MISSING
            "exists" in text -> Trouble.EXISTS
            "No space" in text -> Trouble.FULL
            else -> Trouble.DENIED
        },
    )

    /** Whether the phone gives this access. The user may have to answer a question. */
    fun works(): Boolean = try {
        val process = start("id -u")
        process.outputStream.close()
        process.waitFor(60, TimeUnit.SECONDS) && process.inputStream.bufferedReader().readText().trim() == "0"
    } catch (_: IOException) {
        false
    }

    override fun list(path: String): List<Entry> {
        val dir = full(path)
        // A link is described by itself, then by what it leads to.
        val text = run("cd $dir && for f in .* *; do case \"\$f\" in .|..) ;; *) if [ -L \"\$f\" ]; then printf 'l '; stat -L -c '%f %s %Y ' \"\$f\" 2>/dev/null || echo '8000 0 0 '; printf '%s\\n' \"\$f\"; elif [ -e \"\$f\" ]; then printf '. '; stat -c '%f %s %Y ' \"\$f\"; printf '%s\\n' \"\$f\"; fi;; esac; done")
        val lines = text.split('\n')
        return lines.chunked(2).filter { it.size == 2 && it[0].isNotBlank() }.mapNotNull { (facts, name) -> parse(facts, name) }
    }

    override fun stat(path: String): Entry? {
        val f = full(path)
        val text = run("if [ -L $f ]; then printf 'l '; stat -L -c '%f %s %Y ' $f 2>/dev/null || echo '8000 0 0 '; elif [ -e $f ]; then printf '. '; stat -c '%f %s %Y ' $f; fi")
        return if (text.isBlank()) null else parse(text.trim('\n'), Paths.name(path))
    }

    private fun parse(facts: String, name: String): Entry? {
        val parts = facts.trim().split(' ')
        if (parts.size < 4) return null
        val dir = (parts[1].toIntOrNull(16) ?: return null) and 0xF000 == 0x4000
        return Entry(name, dir, if (dir) 0 else parts[2].toLong(), parts[3].toLong() * 1000, parts[0] == "l")
    }

    override fun read(path: String, from: Long): InputStream {
        val process = start(if (from > 0) "tail -c +${from + 1} ${full(path)}" else "cat ${full(path)}")
        process.outputStream.close()
        return object : FilterInputStream(process.inputStream) {
            private var ended = false
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) end() }
            override fun read(): Int = super.read().also { if (it < 0) end() }
            private fun end() {
                if (ended) return
                ended = true
                if (process.waitFor() != 0) throw failure(process.errorStream.bufferedReader().readText())
            }
            override fun close() = process.destroy()
        }
    }

    override fun write(path: String, size: Long): OutputStream {
        guard()
        val process = start("cat > ${full(path)}")
        return object : FilterOutputStream(process.outputStream) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                super.close()
                if (process.waitFor() != 0) throw failure(process.errorStream.bufferedReader().readText())
            }
        }
    }

    override fun makeDir(path: String) { guard(); run("mkdir ${full(path)}") }

    override fun rename(from: String, to: String) {
        guard()
        if (stat(to) != null) throw FilesException(Trouble.EXISTS)
        run("mv ${full(from)} ${full(to)}")
    }

    override fun delete(path: String) {
        guard()
        require(path.isNotEmpty())
        val f = full(path)
        run("if [ -d $f ] && [ ! -L $f ]; then rmdir $f; else rm $f; fi")
    }

    override fun setTime(path: String, time: Long) {
        if (time > 0) run("touch -d @${time / 1000} ${full(path)}")
    }

    private fun guard() {
        if (readOnly) throw FilesException(Trouble.DENIED)
    }
}
