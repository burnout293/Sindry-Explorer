package io.github.burnout293.explorer.system

import android.content.Context
import android.content.pm.ApplicationInfo
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Trouble
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The apps of the phone, and their APK files. */
class Apps(private val context: Context) {
    class App(val id: String, val name: String, val version: String, val files: List<File>, val size: Long, val system: Boolean, val opens: Boolean)

    private val packages = context.packageManager

    fun list(): List<App> = packages.getInstalledPackages(0).mapNotNull { info ->
        val app = info.applicationInfo ?: return@mapNotNull null
        val files = (listOf(app.sourceDir) + app.splitSourceDirs.orEmpty()).filterNotNull().map(::File)
        App(
            info.packageName, app.loadLabel(packages).toString(), info.versionName.orEmpty(), files, files.sumOf { it.length() },
            app.flags and ApplicationInfo.FLAG_SYSTEM != 0, packages.getLaunchIntentForPackage(info.packageName) != null,
        )
    }

    /** Copies the APK to [drive]; an app in several parts becomes one .apks file, which Explorer can install again. Gives its path. */
    fun extract(app: App, drive: Drive, dir: String): String {
        val name = "${app.name} ${app.version}".map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trim().take(100)
        Paths.parts(dir).runningReduce { a, b -> "$a/$b" }.forEach { if (drive.stat(it) == null) drive.makeDir(it) }
        val taken = drive.list(dir).mapTo(HashSet()) { it.name.lowercase() }
        val path = Paths.join(dir, Paths.free("$name.${if (app.files.size > 1) "apks" else "apk"}", false) { it.lowercase() in taken })
        try {
            drive.write(path).use { out ->
                if (app.files.size == 1) app.files[0].inputStream().use { it.copyTo(out, 256 * 1024) } else {
                    val zip = ZipOutputStream(out)
                    app.files.forEach { file ->
                        // An APK is already compressed: stored as it is, it can be read at once.
                        val crc = CRC32()
                        file.inputStream().use { input -> val b = ByteArray(256 * 1024); while (true) { val n = input.read(b); if (n < 0) break; crc.update(b, 0, n) } }
                        zip.putNextEntry(ZipEntry(file.name).apply { method = ZipEntry.STORED; size = file.length(); compressedSize = size; this.crc = crc.value })
                        file.inputStream().use { it.copyTo(zip, 256 * 1024) }
                        zip.closeEntry()
                    }
                    zip.finish()
                }
            }
            if (app.files.size == 1 && drive.stat(path)?.size != app.files[0].length()) throw FilesException(Trouble.DIFFERENT)
        } catch (e: Exception) {
            runCatching { drive.delete(path) }
            throw e
        }
        return path
    }

    companion object {
        const val FOLDER = "Download/Applis"
    }
}
