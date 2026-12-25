package io.github.burnout293.explorer.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.cached
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Progress
import io.github.burnout293.explorer.files.Texts
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.arranged
import io.github.burnout293.explorer.files.trouble
import io.github.burnout293.explorer.ui.DetailsSheet
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.GlyphButton
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalConfig
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.Meter
import io.github.burnout293.explorer.ui.Page
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.TopBar
import io.github.burnout293.explorer.ui.Type
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** A file shown by the app. */
@Composable
fun ViewPage(page: Page.View) {
    val actions = LocalActions.current
    val shell = actions.shell
    when (Kind.of(page.entry)) {
        Kind.IMAGE, Kind.VIDEO, Kind.AUDIO -> Series(page)
        Kind.TEXT -> TextView(page.place, page.entry)
        Kind.FLASH -> FlashView(page.place, page.entry)
        Kind.PDF -> ViewFrame(page.place, page.entry) { WithFile(page.place, page.entry) { PdfView(it) } }
        else -> ViewFrame(page.place, page.entry) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Empty(R.drawable.g_file, "Explorer ne lit pas ce format.")
                PillButton("Ouvrir avec une autre appli", main = true, glyph = R.drawable.g_external_link) { actions.openWith(page.place, page.entry); shell.back() }
            }
        }
    }
}

@Composable
fun ViewFrame(place: Place, entry: Entry, controls: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    val shell = LocalActions.current.shell
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(entry.name, { shell.back() }) { GlyphButton(R.drawable.g_info, "Détails") { shell.sheet { DetailsSheet(place, entry) } } }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        if (controls != null) Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { controls() }
    }
}

/** The file on the phone, brought there first when it is elsewhere. */
@Composable
fun WithFile(place: Place, entry: Entry, content: @Composable (File) -> Unit) {
    val actions = LocalActions.current
    val drive = actions.app.drives[place.drive]
    var progress by remember { mutableStateOf(Progress()) }
    val got by produceState<Result<File>?>((drive as? LocalDrive)?.let { Result.success(it.file(place.path)) }, place) {
        if (value == null) value = withContext(Dispatchers.IO) {
            try {
                Result.success(actions.app.cached(drive ?: throw FilesException(Trouble.OFFLINE), place.path, entry, { !isActive }) { progress = it })
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: CancellationException) {
                Result.failure(e)
            }
        }
    }
    got?.onSuccess { content(it) }?.onFailure { Empty(R.drawable.g_circle_alert, it.trouble().text + ".") }
        ?: Column(Modifier.fillMaxSize().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Réception de ${Texts.size(entry.size)}", Modifier.padding(bottom = 12.dp), style = Type.small, color = LocalLook.current.dim)
            Meter(listOf(if (progress.bytes > 0) progress.bytesDone.toFloat() / progress.bytes else 0f))
        }
}

/** Pictures, or films, or songs of the same folder, one after the other. */
@Composable
private fun Series(page: Page.View) {
    val actions = LocalActions.current
    val config = LocalConfig.current
    val kind = Kind.of(page.entry)
    val dir = Paths.parent(page.place.path)
    var all by remember { mutableStateOf<List<Entry>?>(null) }
    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) {
            try {
                actions.app.drives[page.place.drive]?.list(dir).orEmpty().arranged(config.sort, config.down, config.hidden).filter { Kind.of(it) == kind }
            } catch (_: IOException) {
                emptyList()
            }
        }
        all = if (found.any { it.name == page.entry.name }) found else listOf(page.entry)
    }
    val list = all ?: return
    val start = list.indexOfFirst { it.name == page.entry.name }
    if (kind == Kind.IMAGE) PictureView(page.place.drive, dir, list, start) else PlayerView(page.place.drive, dir, list, start)
}
