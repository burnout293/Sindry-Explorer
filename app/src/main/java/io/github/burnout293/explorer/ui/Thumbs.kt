package io.github.burnout293.explorer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.files.Kind
import io.github.burnout293.explorer.files.LocalDrive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

val Kind.glyph: Int
    get() = when (this) {
        Kind.FOLDER -> R.drawable.g_folder
        Kind.IMAGE -> R.drawable.g_image
        Kind.VIDEO -> R.drawable.g_film
        Kind.AUDIO -> R.drawable.g_music
        Kind.PDF, Kind.DOCUMENT -> R.drawable.g_file_text
        Kind.TEXT -> R.drawable.g_file_code
        Kind.ARCHIVE -> R.drawable.g_file_archive
        Kind.APP -> R.drawable.g_package
        Kind.FLASH -> R.drawable.g_zap
        Kind.OTHER -> R.drawable.g_file
    }

/** Decodes pictures at about the size they are shown. */
object Pictures {
    fun load(file: File, target: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val scale = maxOf(1, minOf(info.size.width, info.size.height) / target)
            decoder.setTargetSampleSize(scale)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        } else old(file, target)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun old(file: File, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / target) }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        @Suppress("DEPRECATION")
        val turn = when (android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        return if (turn == 0f) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(turn) }, true)
    }

    private fun frame(file: File, target: Int): Bitmap? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(file.path)
            val picture = if (Kind.of(file.name) == Kind.AUDIO) reader.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } else reader.getFrameAtTime(1_000_000) ?: reader.frameAtTime
            picture?.let { val part = target.toFloat() / minOf(it.width, it.height); if (part < 1) Bitmap.createScaledBitmap(it, (it.width * part).toInt().coerceAtLeast(1), (it.height * part).toInt().coerceAtLeast(1), true) else it }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { reader.release() }
        }
    }

    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }
    private val lanes = Semaphore(3)

    fun cached(key: String): ImageBitmap? = cache[key]

    suspend fun thumb(context: android.content.Context, key: String, file: File, kind: Kind): ImageBitmap? = lanes.withPermit {
        withContext(Dispatchers.IO) {
            val bitmap = when (kind) {
                Kind.IMAGE -> load(file, 192)
                Kind.VIDEO, Kind.AUDIO -> frame(file, 192)
                Kind.APP -> try {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageArchiveInfo(file.path, 0)?.applicationInfo?.let { info ->
                        info.sourceDir = file.path
                        info.publicSourceDir = file.path
                        val icon = info.loadIcon(context.packageManager)
                        Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also { icon.setBounds(0, 0, 144, 144); icon.draw(android.graphics.Canvas(it)) }
                    }
                } catch (_: Exception) {
                    null
                }
                else -> null
            }
            bitmap?.asImageBitmap()?.also { cache.put(key, it) }
        }
    }
}

/** What stands for a file: its picture when it has one, else the icon of its kind. */
@Composable
fun Face(place: Place, entry: Entry, modifier: Modifier = Modifier, glyph: Dp = 22.dp, round: Dp = 13.dp, back: Boolean = true) {
    val app = LocalActions.current.app
    val context = LocalContext.current
    val kind = Kind.of(entry)
    val file = if (kind == Kind.IMAGE || kind == Kind.VIDEO || kind == Kind.AUDIO || kind == Kind.APP) (app.drives[place.drive] as? LocalDrive)?.file(place.path) else null
    val key = "${place.drive}/${place.path}/${entry.time}"
    val picture by produceState(if (file == null) null else Pictures.cached(key), key) { if (value == null && file != null) value = Pictures.thumb(context, key, file, kind) }
    Box(modifier.clip(RoundedCornerShape(round)).background(if (back && picture == null) LocalLook.current.card else androidx.compose.ui.graphics.Color.Transparent), contentAlignment = Alignment.Center) {
        val shown = picture
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = if (kind == Kind.APP) ContentScale.Fit else ContentScale.Crop)
        else Glyph(kind.glyph, null, size = glyph)
    }
}
