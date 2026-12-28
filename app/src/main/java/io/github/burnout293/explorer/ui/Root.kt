package io.github.burnout293.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.ExplorerApp
import io.github.burnout293.explorer.MainActivity
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.LookStyle
import io.github.burnout293.explorer.view.ViewPage
import kotlinx.coroutines.delay

@Composable
fun Root(activity: MainActivity, app: ExplorerApp) {
    val config by app.store.config.collectAsState()
    val wallpaper by app.wallpaper.accent.collectAsState()
    val shared by app.shared.collectAsState()
    val style = shared?.style ?: config.style
    val accent = shared?.color ?: wallpaper
    val canBlur by activity.canBlur.collectAsState()
    val allowed by activity.allowed.collectAsState()
    val locked by activity.locked.collectAsState()
    val shell = activity.shell
    val actions = remember { Actions(activity, app, shell) }
    val look = remember(style, accent, canBlur) { Look.of(style, accent, canBlur) }

    LaunchedEffect(style, canBlur) { activity.blur(style == LookStyle.GLASS && canBlur) }
    val wish by activity.wish.collectAsState()
    LaunchedEffect(wish, locked, allowed, shell.page) {
        val asked = wish
        if (asked == null || locked || !allowed) return@LaunchedEffect
        // Android may start the page behind the lock screen: nothing must turn on there.
        while (activity.phoneLocked()) delay(250)
        val late = System.currentTimeMillis() > asked.until
        // A text not saved yet is asked about first; the wish goes on when its page is left.
        if (!late && shell.stay?.invoke() == true) return@LaunchedEffect
        activity.wish.value = null
        if (!late) actions.grant(asked)
    }
    BackHandler { if (shell.frame.drawer) shell.frame.drawer = false else if (!shell.back()) activity.moveTaskToBack(true) }

    CompositionLocalProvider(LocalConfig provides config, LocalLook provides look, LocalActions provides actions) {
        MaterialTheme(darkColorScheme(primary = look.accent, onPrimary = look.onAccent, surface = look.sheet)) {
            BoxWithConstraints(Modifier.fillMaxSize().background(look.veil).background(look.page)) {
                val height = maxHeight
                // Long lists need a darker veil over the wallpaper to stay readable.
                if (style == LookStyle.GLASS && canBlur && shell.frame.shown.any { it.page != Page.Home }) Box(Modifier.fillMaxSize().background(Color(0xFF080B14).copy(alpha = .41f)))
                when {
                    locked -> Gate("Explorer est verrouillé", "Ton empreinte ou ton code ouvre tes fichiers.", "Déverrouiller", R.drawable.g_lock, activity::unlock)
                    !allowed -> Gate(
                        "Accès aux fichiers",
                        "Explorer doit voir tous les fichiers du téléphone pour les ranger. Android ouvre une page de réglages : active « Autoriser l’accès à la gestion de tous les fichiers », puis reviens.",
                        "Autoriser", R.drawable.g_folder_open, activity::askStorage,
                    )
                    else -> Column(Modifier.fillMaxSize().imePadding()) {
                        // Held sideways, the phone may have its buttons or its camera on a side. A photo goes under them.
                        val sides = if (shell.frame.split || shell.page !is Page.View) Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)) else Modifier
                        Box(Modifier.weight(1f).then(sides)) {
                            FrameView { page ->
                                when (page) {
                                    Page.Home -> HomePage()
                                    Page.HomeEdit -> HomeEditPage()
                                    Page.Updates -> UpdatesPage()
                                    Page.Idle -> IdlePage()
                                    Page.Browse -> BrowsePage()
                                    is Page.Find -> FindPage(page)
                                    Page.Settings -> SettingsPage()
                                    is Page.Group -> GroupPage(page.what)
                                    Page.Seek -> SeekPage()
                                    Page.Net -> io.github.burnout293.explorer.net.NetPage()
                                    Page.Access -> io.github.burnout293.explorer.web.AccessPage()
                                    Page.Devices -> io.github.burnout293.explorer.web.DevicesPage()
                                    Page.Give -> io.github.burnout293.explorer.web.GivePage()
                                    Page.Apps -> AppsPage()
                                    Page.Clean -> CleanPage()
                                    is Page.Sweep -> SweepPage(page.what)
                                    Page.Cloud -> io.github.burnout293.explorer.cloud.CloudPage()
                                    Page.Tiles -> io.github.burnout293.explorer.tiles.TilesPage()
                                    Page.Licences -> LicencesPage()
                                    Page.Usb -> io.github.burnout293.explorer.usb.UsbPage()
                                    Page.Trash -> TrashPage()
                                    is Page.View -> ViewPage(page)
                                }
                            }
                        }
                    }
                }
                if (!locked && allowed) Drawer()
                JobStrip(Modifier.align(Alignment.TopCenter))
                Sheets(shell, height)
                MessageBar(shell, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun Gate(title: String, text: String, button: String, glyph: Int, onClick: () -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
) {
    Glyph(glyph, null, size = 44.dp)
    Text(title, Modifier.padding(top = 18.dp, bottom = 8.dp), style = Type.title)
    Text(text, Modifier.widthIn(max = 420.dp).padding(bottom = 22.dp), style = Type.body, color = LocalLook.current.dim)
    PillButton(button, main = true, onClick = onClick)
}

/** The copies in progress, over every page. */
@Composable
private fun JobStrip(modifier: Modifier) {
    val jobs by LocalActions.current.app.jobs.running.collectAsState()
    val look = LocalLook.current
    val job = jobs.firstOrNull() ?: return
    // Quick jobs end before they would be read.
    var late by remember(job.id) { mutableStateOf(false) }
    LaunchedEffect(job.id) { delay(350); late = true }
    if (!late) return
    val progress by job.progress.collectAsState()
    Column(modifier.statusBarsPadding().padding(8.dp).widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(look.sheet).padding(start = 15.dp, top = 6.dp, bottom = 12.dp, end = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (jobs.size > 1) "${job.title}, et ${jobs.size - 1} de plus" else job.title, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        progress.checking -> "Vérification de la copie"
                        progress.bytes > 0 -> "${io.github.burnout293.explorer.files.Texts.size(progress.bytesDone)} sur ${io.github.burnout293.explorer.files.Texts.size(progress.bytes)}, ${progress.name}"
                        else -> progress.name.ifEmpty { "En cours" }
                    },
                    style = Type.small, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            GlyphButton(R.drawable.g_x, "Arrêter", onClick = job::cancel)
        }
        Meter(listOf(if (progress.bytes > 0) progress.bytesDone.toFloat() / progress.bytes else 0f), Modifier.padding(top = 6.dp, end = 9.dp))
    }
}

@Composable
private fun Sheets(shell: Shell, height: Dp) {
    val look = LocalLook.current
    val top = shell.sheets.lastOrNull()
    // Still shown while it slides away.
    var last by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    if (top != null) last = top
    AnimatedVisibility(top != null, enter = fadeIn(tween(140)), exit = fadeOut(tween(140))) {
        Box(Modifier.fillMaxSize().background(Color(0xFF05080E).copy(alpha = .5f)).clickable(remember { MutableInteractionSource() }, null) { shell.closeSheet() })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(top != null, enter = slideInVertically(tween(220)) { it }, exit = slideOutVertically(tween(180)) { it }) {
            Box(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = height * .84f).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(look.sheet)
                    // Touches between the controls must not close the sheet.
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .navigationBarsPadding().imePadding(),
            ) { last?.let { content -> key(content) { content() } } }
        }
    }
}

@Composable
private fun MessageBar(shell: Shell, modifier: Modifier) {
    var last by remember { mutableStateOf(Message("")) }
    val message = shell.frame.message
    if (message != null) last = message
    LaunchedEffect(message) {
        if (message != null) {
            delay(if (message.action != null) 6000 else 3200)
            shell.frame.message = null
        }
    }
    AnimatedVisibility(message != null, modifier.navigationBarsPadding().padding(bottom = 84.dp, start = 24.dp, end = 24.dp), enter = fadeIn(), exit = fadeOut()) {
        Row(Modifier.background(Color(0xFFF4F6F8), RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
            Text(last.text, Modifier.weight(1f, fill = false).padding(horizontal = 16.dp, vertical = 11.dp), style = Type.label, color = Color(0xFF16202B))
            last.action?.let {
                Text(it, Modifier.clip(RoundedCornerShape(10.dp)).clickable { last.run(); shell.frame.message = null }.padding(horizontal = 16.dp, vertical = 12.dp), style = Type.label, color = Color(0xFF2B4FC4))
            }
        }
    }
}
