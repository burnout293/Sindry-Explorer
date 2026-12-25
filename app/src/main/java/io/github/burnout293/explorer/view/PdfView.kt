package io.github.burnout293.explorer.view

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.ui.Empty
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Android's own PDF reader, which draws one page at a time. */
private class Pdf(file: File) {
    private val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    private var closed = false
    val ratios: List<Float> = (0 until renderer.pageCount).map { i -> renderer.openPage(i).use { it.width.toFloat() / it.height } }

    @Synchronized
    fun draw(index: Int, width: Int): Bitmap? {
        if (closed) return null
        return renderer.openPage(index).use { page ->
            val bitmap = Bitmap.createBitmap(width, (width / ratios[index]).toInt().coerceIn(1, 6000), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    @Synchronized
    fun close() {
        closed = true
        renderer.close()
    }
}

@Composable
fun PdfView(file: File) {
    val opened by produceState<Result<Pdf>?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { Pdf(file) } } }
    DisposableEffect(opened) { onDispose { opened?.getOrNull()?.close() } }
    val pdf = opened?.getOrElse { return Empty(R.drawable.g_file_text, if (it is SecurityException) "Ce PDF est protégé par un mot de passe." else "Ce PDF est illisible.") } ?: return
    var zoom by remember { mutableFloatStateOf(1f) }
    val list = rememberLazyListState()
    val fingers = rememberTransformableState { change, _, _ -> zoom = (zoom * change).coerceIn(1f, 4f) }
    val page by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
    BoxWithConstraints(Modifier.fillMaxSize().transformable(fingers, canPan = { false })) {
        val width = (maxWidth - 24.dp) * zoom
        val pixels = with(LocalDensity.current) { width.roundToPx() }.coerceAtMost(3000)
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width(width + 24.dp), list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 70.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(pdf.ratios.size) { i ->
                    val drawn by produceState<ImageBitmap?>(null, pixels) {
                        // The size changes many times while two fingers move.
                        if (value != null) delay(200)
                        withContext(Dispatchers.IO) { runCatching { pdf.draw(i, pixels) }.getOrNull() }?.let { value = it.asImageBitmap() }
                    }
                    Box(Modifier.width(width).aspectRatio(pdf.ratios[i]).background(androidx.compose.ui.graphics.Color.White)) { drawn?.let { Image(it, "Page ${i + 1}", Modifier.fillMaxSize()) } }
                }
            }
        }
        Text(
            "Page $page sur ${pdf.ratios.size}",
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp).background(LocalLook.current.sheet, RoundedCornerShape(22.dp)).padding(horizontal = 14.dp, vertical = 8.dp), style = Type.small,
        )
    }
}
