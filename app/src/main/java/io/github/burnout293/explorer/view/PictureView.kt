package io.github.burnout293.explorer.view

import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.Pictures
import io.github.burnout293.explorer.ui.PillButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PictureView(drive: String, dir: String, all: List<Entry>, start: Int) {
    val actions = LocalActions.current
    val list = remember { mutableStateListOf<Entry>().apply { addAll(all) } }
    val pager = rememberPagerState(start) { list.size }
    if (list.isEmpty()) {
        LaunchedEffect(Unit) { actions.shell.back() }
        return
    }
    val entry = list[pager.currentPage.coerceAtMost(list.lastIndex)]
    val place = Place(drive, Paths.join(dir, entry.name))
    ViewFrame(place, entry, controls = {
        PillButton("Partager", glyph = R.drawable.g_share_2) { actions.share(place, listOf(place.path)) }
        if (actions.app.drives[drive]?.readOnly == false) PillButton("Supprimer", glyph = R.drawable.g_trash_2) { actions.delete(place, listOf(place.path)) { list -= entry } }
    }) {
        var zoomed by remember { mutableStateOf(false) }
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { list.getOrNull(it)?.name ?: it }) { i ->
            val one = list.getOrNull(i) ?: return@HorizontalPager
            WithFile(Place(drive, Paths.join(dir, one.name)), one) { file -> Zoomable({ if (i == pager.currentPage) zoomed = it }) { Picture(file) } }
        }
    }
}

@Composable
private fun Picture(file: File) {
    if (Build.VERSION.SDK_INT >= 28 && file.extension.lowercase() in setOf("gif", "webp")) return Moving(file)
    val picture by produceState<Result<androidx.compose.ui.graphics.ImageBitmap>?>(null, file) {
        value = withContext(Dispatchers.IO) { Pictures.load(file, 1600)?.let { Result.success(it.asImageBitmap()) } ?: Result.failure(java.io.IOException()) }
    }
    picture?.onSuccess { Image(it, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }?.onFailure { Empty(R.drawable.g_image, "Cette image est illisible.") }
}

@androidx.annotation.RequiresApi(28)
@Composable
private fun Moving(file: File) {
    val drawable by produceState<Result<android.graphics.drawable.Drawable>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { d, info, _ -> d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 1600)) } } }
    }
    drawable?.onSuccess { d -> AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }, Modifier.fillMaxSize()) { it.setImageDrawable(d); (d as? Animatable)?.start() } }
        ?.onFailure { Empty(R.drawable.g_image, "Cette image est illisible.") }
}

/** Two fingers enlarge, one moves, a double tap switches. */
@Composable
private fun Zoomable(onZoom: (Boolean) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) {
                fun move(zoom: Float, pan: Offset, at: Offset) {
                    val next = (scale * zoom).coerceIn(1f, 8f)
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    val from = at - middle
                    val target = from + pan - (from - shift) * (next / scale)
                    val limit = Offset(size.width * (next - 1) / 2, size.height * (next - 1) / 2)
                    shift = Offset(target.x.coerceIn(-limit.x, limit.x), target.y.coerceIn(-limit.y, limit.y))
                    scale = next
                    onZoom(next > 1f)
                }
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        // One finger on a picture at its normal size turns the page.
                        if (event.changes.size > 1 || scale > 1f) {
                            move(event.calculateZoom(), event.calculatePan(), event.calculateCentroid().takeIf { it != Offset.Unspecified } ?: Offset.Zero)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { at ->
                    if (scale > 1f) {
                        scale = 1f
                        shift = Offset.Zero
                    } else {
                        scale = 3f
                        shift = (Offset(size.width / 2f, size.height / 2f) - at) * 2f
                    }
                    onZoom(scale > 1f)
                })
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y },
    ) { content() }
}
