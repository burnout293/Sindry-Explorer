package io.github.burnout293.explorer.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Trouble
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Reads and installs APK files, alone or in a bundle (.apks, .xapk). */
class Installer(private val context: Context) {
    enum class Signer { NEW, SAME, OTHER, UNKNOWN }

    class About(
        val name: String, val id: String, val version: String, val code: Long, val size: Long, val icon: android.graphics.drawable.Drawable?,
        val installed: String?, val installedCode: Long, val signer: Signer, val tooRecent: Boolean, val permissions: List<String>,
    )

    private val packages = context.packageManager

    /** Null when the file is not an app. */
    fun read(file: File): About? {
        if (file.extension.lowercase() == "apk") return about(file, file.length())
        val base = File.createTempFile("base", ".apk", context.cacheDir)
        return try {
            ZipFile(file).use { zip ->
                val parts = zip.entries().asSequence().filter { it.name.endsWith(".apk") }.toList()
                // The main part is "base.apk", or named after the app; the others are named after a language or a processor.
                val main = parts.firstOrNull { it.name.substringAfterLast('/') == "base.apk" } ?: parts.filterNot { "config." in it.name || "split" in it.name }.maxByOrNull { it.size } ?: return null
                zip.getInputStream(main).use { input -> base.outputStream().use { input.copyTo(it) } }
            }
            about(base, file.length())
        } catch (_: java.util.zip.ZipException) {
            null
        } finally {
            base.delete()
        }
    }

    @Suppress("DEPRECATION")
    private val signing = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    private fun about(file: File, size: Long): About? {
        val info = packages.getPackageArchiveInfo(file.path, signing or PackageManager.GET_PERMISSIONS) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        val old = try { packages.getPackageInfo(info.packageName, signing) } catch (_: PackageManager.NameNotFoundException) { null }
        val signer = if (old == null) Signer.NEW else {
            val new = signers(info)
            val was = signers(old)
            if (new.isEmpty() || was.isEmpty()) Signer.UNKNOWN else if (new.any { it in was }) Signer.SAME else Signer.OTHER
        }
        return About(
            app.loadLabel(packages).toString(), info.packageName, info.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(info), size, runCatching { app.loadIcon(packages) }.getOrNull(),
            old?.versionName, old?.let(PackageInfoCompat::getLongVersionCode) ?: 0, signer, app.minSdkVersion > Build.VERSION.SDK_INT, info.requestedPermissions?.toList().orEmpty(),
        )
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val all = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.run { if (hasMultipleSigners()) apkContentsSigners else signingCertificateHistory } else info.signatures
        return all.orEmpty().mapTo(HashSet()) { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    /** The same app, of this version or a later one, is already here: the file is of no more use. */
    fun isInstalled(file: File): Boolean = try { read(file)?.run { installed != null && installedCode >= code && signer != Signer.OTHER } == true } catch (_: Exception) { false }

    fun allowed(): Boolean = packages.canRequestPackageInstalls()

    /** Hands the app over to Android, which asks for the user's agreement. [onEnd] gets null when it went well. */
    fun install(file: File, onEnd: (String?) -> Unit) {
        val installer = packages.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 26) params.setInstallReason(PackageManager.INSTALL_REASON_USER)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                fun add(name: String, size: Long, input: InputStream) = session.openWrite(name, 0, size).use { out -> input.copyTo(out, 256 * 1024); session.fsync(out) }
                if (file.extension.lowercase() == "apk") file.inputStream().use { add("base.apk", file.length(), it) }
                else ZipFile(file).use { zip ->
                    var n = 0
                    zip.entries().asSequence().filter { it.name.endsWith(".apk") && fits(it.name) }.forEach { part -> zip.getInputStream(part).use { add("${n++}.apk", part.size, it) } }
                    if (n == 0) throw FilesException(Trouble.UNSUPPORTED)
                }
                val action = "${context.packageName}.INSTALLED.$id"
                val listener = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return
                        }
                        context.unregisterReceiver(this)
                        onEnd(if (status == PackageInstaller.STATUS_SUCCESS) null else reason(status))
                    }
                }
                ContextCompat.registerReceiver(context, listener, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Leaves out the parts made for another processor: Android would refuse the whole. */
    private fun fits(name: String): Boolean {
        val processors = mapOf("arm64_v8a" to "arm64-v8a", "armeabi_v7a" to "armeabi-v7a", "armeabi" to "armeabi", "x86_64" to "x86_64", "x86" to "x86")
        val part = name.substringAfterLast('/').removeSuffix(".apk").replace('-', '_')
        val made = processors.entries.firstOrNull { part.endsWith(it.key) } ?: return true
        return made.value == Build.SUPPORTED_ABIS.firstOrNull { abi -> abi in processors.values }
    }

    private fun reason(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation annulée"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installation bloquée par le téléphone"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Une version signée par un autre éditeur est déjà installée"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Cette appli n’est pas faite pour ce téléphone"
        PackageInstaller.STATUS_FAILURE_INVALID -> "Ce fichier d’installation est abîmé"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Il n’y a pas assez de place"
        else -> "L’installation a échoué"
    }
}
