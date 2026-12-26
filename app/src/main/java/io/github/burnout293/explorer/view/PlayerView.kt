package io.github.burnout293.explorer.view

import android.net.Uri
import android.view.TextureView
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Drive
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.ui.DetailsSheet
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.Face
import io.github.burnout293.explorer.ui.Glyph
import io.github.burnout293.explorer.ui.GlyphButton
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.Meter
import io.github.burnout293.explorer.ui.TopBar
import io.github.burnout293.explorer.ui.Type
import java.io.InputStream
import kotlinx.coroutines.delay

/** Plays straight from any drive, without copying the file first. */
@UnstableApi
private class DriveSource(private val drive: Drive) : BaseDataSource(true) {
    private var stream: InputStream? = null
    private var uri: Uri? = null
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        val path = spec.uri.path.orEmpty().trimStart('/')
        val size = drive.stat(path)?.size ?: throw FilesException(Trouble.MISSING)
        stream = drive.read(path, spec.position)
        left = if (spec.length != C.LENGTH_UNSET.toLong()) spec.length else size - spec.position
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = stream!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val open = stream ?: return
        stream = null
        try {
            open.close()
        } finally {
            transferEnded()
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerView(drive: String, dir: String, list: List<Entry>, start: Int) {
    val actions = LocalActions.current
    val context = LocalContext.current
    val source = actions.app.drives[drive] ?: return Empty(R.drawable.g_circle_alert, Trouble.OFFLINE.text + ".")
    var entry by remember { mutableStateOf(list[start]) }
    var playing by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(0f) }
    var wrong by remember { mutableStateOf(false) }
    var bare by remember { mutableStateOf(false) }
    val player = remember {
        ExoPlayer.Builder(context, DefaultMediaSourceFactory { DriveSource(source) }).setHandleAudioBecomingNoisy(true).build().apply {
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setMediaItems(list.map { MediaItem.fromUri(Uri.Builder().scheme("drive").path("/" + Paths.join(dir, it.name)).build()) }, start, 0)
            addListener(object : Player.Listener {
                override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                    entry = list[currentMediaItemIndex]
                    ratio = 0f
                    wrong = false
                }
                override fun onIsPlayingChanged(now: Boolean) { playing = now }
                override fun onVideoSizeChanged(size: VideoSize) { ratio = if (size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f }
                override fun onPlayerError(error: PlaybackException) { wrong = true }
            })
            prepare()
            play()
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LifecycleStartEffect(Unit) { onStopOrDispose { player.pause() } }
    val film = Kind.of(entry) == Kind.VIDEO
    DisposableEffect(playing && film) {
        val window = actions.activity.window
        if (playing && film) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val place = Place(drive, Paths.join(dir, entry.name))

    Column(Modifier.fillMaxSize().then(if (bare) Modifier.background(androidx.compose.ui.graphics.Color.Black) else Modifier.statusBarsPadding())) {
        if (!bare) TopBar(entry.name, { actions.shell.back() }) { GlyphButton(R.drawable.g_info, "Détails") { actions.shell.sheet { DetailsSheet(place, entry) } } }
        // A tap on the film leaves only the film.
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(film) { detectTapGestures { if (film) bare = !bare } }, Alignment.Center) {
            when {
                wrong -> Empty(R.drawable.g_circle_alert, "Ce fichier est abîmé, ou son format n’est pas lu par ce téléphone.")
                film -> AndroidView({ TextureView(it).also(player::setVideoTextureView) }, if (ratio > 0) Modifier.aspectRatio(ratio) else Modifier.size(1.dp))
                else -> Face(place, entry, Modifier.size(220.dp), glyph = 60.dp, round = 20.dp)
            }
        }
        if (!bare) Timeline(player)
        if (!bare) Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).navigationBarsPadding(), Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            GlyphButton(R.drawable.g_skip_back, "Précédent") { player.seekToPrevious() }
            val look = LocalLook.current
            Box(
                Modifier.size(60.dp).clip(CircleShape).background(look.accent).clickable(role = Role.Button) {
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                    if (playing) player.pause() else player.play()
                }, Alignment.Center,
            ) { Glyph(if (playing) R.drawable.g_pause else R.drawable.g_play, if (playing) "Pause" else "Lecture", size = 26.dp, tint = look.onAccent) }
            GlyphButton(R.drawable.g_skip_forward, "Suivant") { player.seekToNext() }
        }
    }
}

@Composable
private fun Timeline(player: Player) {
    var at by remember { mutableLongStateOf(0) }
    var length by remember { mutableLongStateOf(0) }
    // Where the finger is, while it drags.
    var held by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(player) {
        while (true) {
            at = player.currentPosition
            length = player.duration.coerceAtLeast(0)
            delay(250)
        }
    }
    val part = if (held >= 0) held else if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f
    Column(Modifier.padding(horizontal = 18.dp)) {
        Box(
            Modifier.fillMaxWidth().height(44.dp)
                .pointerInput(Unit) { detectTapGestures { player.seekTo((it.x / size.width * player.duration.coerceAtLeast(0)).toLong()) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(onDragEnd = { player.seekTo((held * player.duration.coerceAtLeast(0)).toLong()); held = -1f }, onDragCancel = { held = -1f }) { change, _ -> held = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
            Alignment.Center,
        ) { Meter(listOf(part)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(clock(if (held >= 0) (held * length).toLong() else at.coerceAtMost(length)), style = Type.small, color = LocalLook.current.dim)
            Text(clock(length), style = Type.small, color = LocalLook.current.dim)
        }
    }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
