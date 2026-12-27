package io.github.burnout293.explorer.system

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.burnout293.explorer.files.LocalDrive
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The storage of the phone, and the keys and cards that Android has mounted. */
class Storage(private val context: Context) {
    private val manager = context.getSystemService(StorageManager::class.java)
    private val _drives = MutableStateFlow<List<LocalDrive>>(emptyList())
    val drives: StateFlow<List<LocalDrive>> = _drives.asStateFlow()

    init {
        refresh()
        val watcher = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL).forEach(::addAction)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(context, watcher, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    /** Whether Android lets this app see all files. */
    fun allowed(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Android 11 and later: a page of the settings. Before: a usual permission question, so null. */
    fun request(): Intent? = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")) else null

    fun refresh() {
        val old = _drives.value.associateBy { it.id }
        _drives.value = manager.storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }.mapNotNull { volume ->
            val root = volume.root() ?: return@mapNotNull null
            val id = if (volume.isPrimary) PHONE else "usb-${volume.uuid ?: root.name}"
            val name = if (volume.isPrimary) "Stockage principal" else volume.getDescription(context)
            val readOnly = volume.state == Environment.MEDIA_MOUNTED_READ_ONLY
            // The same drive must stay the same object: a transfer compares them.
            old[id]?.takeIf { it.root == root && it.readOnly == readOnly && it.name == name } ?: LocalDrive(id, name, root, readOnly, hasBin = !readOnly)
        }
    }

    private fun StorageVolume.root(): File? = when {
        Build.VERSION.SDK_INT >= 30 -> directory
        isPrimary -> @Suppress("DEPRECATION") Environment.getExternalStorageDirectory()
        // Before Android 11, no official way: the folder is named after the volume.
        else -> uuid?.let { File("/storage/$it") }?.takeIf { it.canRead() }
    }

    /** Tells the gallery and the music players what changed. */
    fun announce(files: List<File>) {
        val all = files.asSequence().flatMap { if (it.isDirectory) it.walkTopDown().filter(File::isFile) else sequenceOf(it) }.take(3000).map { it.path }.toList()
        if (all.isNotEmpty()) MediaScannerConnection.scanFile(context, all.toTypedArray(), null, null)
    }

    companion object {
        const val PHONE = "phone"
    }
}
