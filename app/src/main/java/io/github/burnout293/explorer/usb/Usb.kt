package io.github.burnout293.explorer.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.burnout293.explorer.system.Drives
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UsbState(val disks: List<UsbDevice> = emptyList(), val open: Map<String, List<NtfsDrive>> = emptyMap())

/** The USB disks that Android does not open by itself: those of Windows, in NTFS. */
class Usb(private val context: Context, private val drives: Drives) {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val _state = MutableStateFlow(UsbState())
    val state: StateFlow<UsbState> = _state.asStateFlow()

    init {
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }, filter, ContextCompat.RECEIVER_EXPORTED)
        refresh()
    }

    private fun UsbDevice.storage(): UsbInterface? = (0 until interfaceCount).map(::getInterface).firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && it.interfaceSubclass == 6 && it.interfaceProtocol == 0x50 }

    fun refresh() {
        val disks = runCatching { manager?.deviceList?.values?.filter { it.storage() != null } }.getOrNull().orEmpty().sortedBy { it.deviceName }
        val gone = _state.value.open.filterKeys { name -> disks.none { it.deviceName == name } }
        gone.values.flatten().forEach { drives.remove(it.id) }
        _state.value = UsbState(disks, _state.value.open - gone.keys)
    }

    fun name(disk: UsbDevice): String {
        val maker = disk.manufacturerName?.trim().orEmpty()
        val model = disk.productName?.trim().orEmpty()
        return (if (model.startsWith(maker, true)) model else "$maker $model").trim().ifEmpty { "Disque USB" }
    }

    /** Android asks the user, then [then] is told. */
    fun ask(disk: UsbDevice, then: (Boolean) -> Unit) {
        val manager = manager ?: return then(false)
        if (manager.hasPermission(disk)) return then(true)
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                context.unregisterReceiver(this)
                then(manager.hasPermission(disk))
            }
        }, IntentFilter(ASKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Android writes its answer in the intent: it must be allowed to.
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        manager.requestPermission(disk, PendingIntent.getBroadcast(context, 0, Intent(ASKED).setPackage(context.packageName), flags or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Opens the NTFS volumes of a disk. Gives what was found when there is none. */
    fun open(disk: UsbDevice): String? {
        _state.value.open[disk.deviceName]?.let { return null }
        val face = disk.storage() ?: throw IOException("Pas un disque")
        val line = manager?.openDevice(disk) ?: throw IOException("Android refuse l’accès à ce disque")
        val raw = try {
            if (!line.claimInterface(face, true)) throw IOException("Android refuse l’accès à ce disque")
            UsbDisk(Bulk(line, face))
        } catch (e: IOException) {
            line.close()
            throw e
        }
        val volumes = try { Partitions.find(raw) } catch (e: IOException) { raw.close(); throw e }
        val found = volumes.filter { it.format == "NTFS" }.mapIndexed { i, v -> NtfsDrive("usb-ntfs-${disk.deviceId}-$i", name(disk), Cached(v.blocks)) }
        if (found.isEmpty()) {
            raw.close()
            return volumes.map { it.format }.distinct().joinToString(", ").ifEmpty { "format inconnu" }
        }
        found.forEach(drives::add)
        _state.value = _state.value.copy(open = _state.value.open + (disk.deviceName to found))
        return null
    }

    fun close(disk: UsbDevice) {
        _state.value.open[disk.deviceName]?.forEach { drives.remove(it.id) }
        _state.value = _state.value.copy(open = _state.value.open - disk.deviceName)
    }

    private class Bulk(private val line: UsbDeviceConnection, private val face: UsbInterface) : Pipe {
        private fun end(way: Int): UsbEndpoint = (0 until face.endpointCount).map(face::getEndpoint).firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == way } ?: throw IOException("Pas un disque")
        private val into = end(UsbConstants.USB_DIR_IN)
        private val out = end(UsbConstants.USB_DIR_OUT)

        override fun send(from: ByteArray, off: Int, len: Int) = line.bulkTransfer(out, from, off, len, WAIT)
        override fun receive(into: ByteArray, off: Int, len: Int) = line.bulkTransfer(this.into, into, off, len, WAIT)

        override fun recover() {
            // Starts the conversation again, then frees both channels.
            line.controlTransfer(0x21, 0xFF, 0, face.id, null, 0, 2000)
            line.controlTransfer(0x02, 1, 0, into.address, null, 0, 2000)
            line.controlTransfer(0x02, 1, 0, out.address, null, 0, 2000)
        }

        override fun close() {
            line.releaseInterface(face)
            line.close()
        }
    }

    private companion object {
        const val ASKED = "io.github.burnout293.explorer.USB"
        const val WAIT = 10_000
    }
}
