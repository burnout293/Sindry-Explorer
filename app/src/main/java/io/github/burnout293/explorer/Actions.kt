package io.github.burnout293.explorer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Bin
import io.github.burnout293.explorer.files.Clash
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Report
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.Transfer
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.deleteTree
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.files.walk
import io.github.burnout293.explorer.jobs.Outcome
import io.github.burnout293.explorer.ui.ClashSheet
import io.github.burnout293.explorer.ui.Clip
import io.github.burnout293.explorer.ui.ConfirmSheet
import io.github.burnout293.explorer.ui.NameSheet
import io.github.burnout293.explorer.ui.Page
import io.github.burnout293.explorer.ui.Shell
import io.github.burnout293.explorer.view.InstallSheet
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the user can do with files. */
class Actions(val activity: MainActivity, val app: ExplorerApp, val shell: Shell) {
    private fun drive(id: String): Drive = app.drives[id] ?: throw FilesException(Trouble.OFFLINE)

    /** Runs [work] away from the screen, and says what went wrong. */
    fun <T> quietly(work: () -> T, then: (T) -> Unit) {
        app.scope.launch(Dispatchers.Main) {
            try {
                then(withContext(Dispatchers.IO) { work() })
            } catch (e: IOException) {
                shell.say(e.trouble().text)
            }
        }
    }

    fun selected(): List<String> = shell.pane.run { selection.map { Paths.join(place.path, it) } }

    /* Copy and move */

    fun take(move: Boolean) {
        shell.clip = Clip(shell.pane.place.drive, selected(), move)
        shell.pane.selection.clear()
        shell.say("Va dans le dossier d’arrivée, puis Coller")
    }

    fun paste() {
        val clip = shell.clip ?: return
        val to = shell.pane.place
        send(clip, to) { shell.clip = null }
    }

    fun send(clip: Clip, to: Place, accepted: () -> Unit = {}) {
        quietly({ Transfer(drive(clip.drive), clip.paths, drive(to.drive), to.path, clip.move).clashes() }) { taken ->
            if (taken.isEmpty()) {
                accepted()
                transfer(clip, to, null)
            } else shell.sheet { ClashSheet(taken) { clash -> shell.closeSheet(); accepted(); transfer(clip, to, clash) } }
        }
    }

    private fun transfer(clip: Clip, to: Place, clash: Clash?) {
        val verb = if (clip.move) "Déplacement" else "Copie"
        val title = "$verb de ${if (clip.paths.size == 1) Paths.name(clip.paths[0]) else Texts.items(clip.paths.size)}"
        app.jobs.start(title, { outcome -> announce(clip, to); tell(outcome, if (clip.move) "déplacé" else "copié") }) { job ->
            Transfer(drive(clip.drive), clip.paths, drive(to.drive), to.path, clip.move, clash, job::cancelled, job::show).run()
        }
    }

    private fun announce(clip: Clip, to: Place) {
        val files = mutableListOf<File>()
        (app.drives[to.drive] as? LocalDrive)?.let { d -> clip.paths.forEach { files += d.file(Paths.join(to.path, Paths.name(it))) } }
        if (clip.move) (app.drives[clip.drive] as? LocalDrive)?.let { d -> clip.paths.forEach { files += d.file(it) } }
        app.scope.launch(Dispatchers.IO) { app.storage.announce(files) }
    }

    private fun tell(outcome: Outcome, done: String) = shell.say(
        when (outcome) {
            Outcome.Cancelled -> "Arrêté"
            is Outcome.Failed -> outcome.trouble.text
            is Outcome.Done -> outcome.report.run {
                when {
                    failed.size == 1 -> "${Paths.name(failed[0].first)} : ${failed[0].second.text}"
                    failed.isNotEmpty() -> "${Texts.items(failed.size)} en échec. ${failed[0].second.text}"
                    this.done == 0 -> "Rien à faire"
                    else -> "${Texts.items(this.done)} $done${if (this.done > 1) "s" else ""}"
                }
            }
        },
    )

    /* Delete */

    fun delete(place: Place, paths: List<String>, after: () -> Unit = {}) = quietly({ drive(place.drive) }) { drive ->
        val what = if (paths.size == 1) Paths.name(paths[0]) else Texts.items(paths.size)
        val days = app.store.config.value.binDays
        shell.sheet {
            ConfirmSheet(
                "Supprimer $what ?",
                if (!drive.hasBin) "Il n’y a pas de corbeille ici : ce sera définitif." else if (days > 0) "Récupérable dans la corbeille pendant $days jours." else "Récupérable dans la corbeille.",
                if (drive.hasBin) "Supprimer" else "Supprimer pour toujours",
            ) {
                shell.closeSheet()
                after()
                throwAway(drive, paths)
            }
        }
    }

    private fun throwAway(drive: Drive, paths: List<String>) {
        val kept = mutableListOf<String>()
        shell.pane.selection.clear()
        app.jobs.start("Suppression", { outcome ->
            (drive as? LocalDrive)?.let { d -> app.scope.launch(Dispatchers.IO) { app.storage.announce(paths.map(d::file)) } }
            if (outcome is Outcome.Done && outcome.report.failed.isEmpty() && kept.isNotEmpty()) shell.say("Mis à la corbeille", "Annuler") { restore(drive, kept) }
            else tell(outcome, "supprimé")
        }) { job -> each(paths, job::cancelled) { if (drive.hasBin) kept += Bin(drive).put(it) else drive.deleteTree(it, job::cancelled) } }
    }

    fun restore(drive: Drive, ids: List<String>) = quietly({
        val bin = Bin(drive)
        val back = bin.list().filter { it.id in ids }.map(bin::restore)
        (drive as? LocalDrive)?.let { d -> app.storage.announce(back.map(d::file)) }
    }) {
        app.jobs.changed()
        shell.say("Remis à sa place")
    }

    fun erase(items: List<Pair<Drive, Bin.Item>>) {
        app.jobs.start("Corbeille", { tell(it, "effacé") }) { job -> each(items, job::cancelled, { it.second.entry.name }) { (drive, item) -> Bin(drive).erase(item) } }
    }

    private fun <T> each(all: List<T>, cancelled: () -> Boolean, name: (T) -> String = { it.toString() }, work: (T) -> Unit): Report {
        var done = 0
        val failed = mutableListOf<Pair<String, Trouble>>()
        for (one in all) {
            if (cancelled()) throw CancellationException()
            try {
                work(one)
                done++
            } catch (e: IOException) {
                failed += name(one) to e.trouble()
            }
        }
        return Report(done, 0, failed)
    }

    /* Names */

    fun rename() {
        val pane = shell.pane
        val name = pane.selection.singleOrNull() ?: return shell.say("Choisis un seul élément à renommer")
        val place = pane.place
        shell.sheet {
            NameSheet("Renommer", name) { new, wrong ->
                if (new == name) return@NameSheet shell.closeSheet()
                attempt(wrong, {
                    drive(place.drive).rename(Paths.join(place.path, name), Paths.join(place.path, new))
                    (drive(place.drive) as? LocalDrive)?.let { app.storage.announce(listOf(it.file(Paths.join(place.path, name)), it.file(Paths.join(place.path, new)))) }
                }) { pane.selection.clear() }
            }
        }
    }

    fun newFolder() {
        val place = shell.pane.place
        shell.sheet { NameSheet("Nouveau dossier", "") { name, wrong -> attempt(wrong, { drive(place.drive).run { val p = Paths.join(place.path, name); if (stat(p) != null) throw FilesException(Trouble.EXISTS); makeDir(p) } }) } }
    }

    private fun attempt(wrong: (String) -> Unit, work: () -> Unit, then: () -> Unit = {}) {
        app.scope.launch(Dispatchers.Main) {
            try {
                withContext(Dispatchers.IO) { work() }
                shell.closeSheet()
                app.jobs.changed()
                then()
            } catch (e: IOException) {
                wrong(e.trouble().text)
            }
        }
    }

    /* Open */

    fun open(place: Place, entry: Entry) {
        when (Kind.of(entry)) {
            Kind.FOLDER -> shell.open(place)
            Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.PDF, Kind.TEXT -> shell.go(Page.View(place, entry))
            Kind.APP -> withFile(place, entry) { file -> shell.sheet { InstallSheet(file) } }
            else -> openWith(place, entry)
        }
    }

    /** Gives [then] a real file: the file itself on the phone, a copy in the cache for one that is elsewhere. */
    fun withFile(place: Place, entry: Entry, then: (File) -> Unit) {
        val drive = app.drives[place.drive]
        if (drive is LocalDrive) return then(drive.file(place.path))
        var file: File? = null
        app.jobs.start("Ouverture de ${entry.name}", { outcome -> val ready = file; if (outcome is Outcome.Done && ready != null) then(ready) else tell(outcome, "ouvert") }) { job ->
            file = app.cached(drive(place.drive), place.path, entry, job::cancelled, job::show)
            Report(1, 0, emptyList())
        }
    }

    fun uri(file: File): Uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)

    fun type(name: String): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    fun openWith(place: Place, entry: Entry) = withFile(place, entry) { file ->
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), type(entry.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(Intent.createChooser(view, entry.name))
    }

    /** Through Android's own share menu. */
    fun share(place: Place, paths: List<String>) {
        val drive = app.drives[place.drive] as? LocalDrive ?: return shell.say("Copie d’abord ces fichiers sur le téléphone")
        quietly({
            val files = mutableListOf<File>()
            paths.forEach { path ->
                if (drive.stat(path)?.dir == true) drive.walk(path) { p, e -> if (!e.dir) files += drive.file(p); files.size < 500 } else files += drive.file(path)
            }
            files
        }) { files ->
            if (files.isEmpty()) return@quietly shell.say("Rien à envoyer")
            val uris = ArrayList(files.map(::uri))
            val kind = files.map { type(it.name) }.distinct().singleOrNull() ?: "*/*"
            val send = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)).setType(kind)
            send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            launch(Intent.createChooser(send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }
    }

    fun launch(intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        shell.say("Aucune application ne sait faire ça sur ce téléphone")
        false
    }

    fun favourite(place: Place) = app.store.edit { it.copy(favourites = if (place in it.favourites) it.favourites - place else it.favourites + place) }
}
