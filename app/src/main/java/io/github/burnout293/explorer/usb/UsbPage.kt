package io.github.burnout293.explorer.usb

import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.system.Storage
import io.github.burnout293.explorer.ui.ConfirmSheet
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.GlyphButton
import io.github.burnout293.explorer.ui.Heading
import io.github.burnout293.explorer.ui.Line
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.SimplePage
import io.github.burnout293.explorer.ui.Type

@Composable
fun UsbPage() {
    val actions = LocalActions.current
    val shell = actions.shell
    val app = actions.app
    val state by app.usb.state.collectAsState()
    val keys by app.storage.drives.collectAsState()
    LaunchedEffect(Unit) { app.usb.refresh() }
    val mounted = keys.filter { it.id != Storage.PHONE }

    fun open(disk: UsbDevice) {
        app.usb.ask(disk) { yes ->
            if (!yes) shell.say("Android n’a pas donné l’accès à ce disque") else actions.quietly({ app.usb.open(disk) }) { other ->
                if (other == null) app.usb.state.value.open[disk.deviceName]?.firstOrNull()?.let { shell.open(Place(it.id)) }
                else shell.say("Pas de volume NTFS sur ce disque ($other)")
            }
        }
    }

    SimplePage("Clés et disques USB") {
        if (mounted.isEmpty() && state.disks.isEmpty()) Empty(R.drawable.g_usb, "Rien n’est branché. Il faut souvent un petit adaptateur USB-C, et activer l’OTG dans les réglages du téléphone.")
        if (mounted.isNotEmpty()) {
            Heading("Ouverts par Android")
            mounted.forEach { d -> Line(R.drawable.g_usb, d.name, if (d.readOnly) "Lecture seule" else "Lecture et écriture") { shell.open(Place(d.id)) } }
            Line(R.drawable.g_log_out, "Retirer sans risque", "Android le fait dans ses réglages de stockage") { actions.launch(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
        }
        if (state.disks.isNotEmpty()) {
            Heading("Disques de Windows (NTFS)")
            state.disks.forEach { disk ->
                val volumes = state.open[disk.deviceName]
                if (volumes != null) volumes.forEach { v ->
                    Line(R.drawable.g_hard_drive, v.name, "NTFS, lecture seule", trailing = { GlyphButton(R.drawable.g_x, "Fermer") { app.usb.close(disk) } }) { shell.open(Place(v.id)) }
                } else Line(R.drawable.g_hard_drive, app.usb.name(disk), "Toucher pour lire ce disque en NTFS") {
                    // Android does not say which disk is which: taking one that it uses would cut it off.
                    val used = app.getSystemService(StorageManager::class.java).storageVolumes.any { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
                    if (!used) open(disk) else shell.sheet {
                        ConfirmSheet("Lire ce disque directement ?", "Android a déjà ouvert une clé ou un disque. Si c’est celui-ci, il serait coupé sans prévenir : ouvre-le plutôt par la liste du dessus.", "C’est un autre disque") { shell.closeSheet(); open(disk) }
                    }
                }
            }
            Text("Explorer lit ces disques sans jamais y écrire : tu peux les débrancher quand rien n’est en cours de copie.", Modifier.padding(top = 14.dp), style = Type.small, color = LocalLook.current.dim)
        }
    }
}
