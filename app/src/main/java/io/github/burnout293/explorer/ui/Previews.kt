package io.github.burnout293.explorer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.data.HomeStyle
import io.github.burnout293.explorer.data.ViewAs

private const val WIDE = 120f
private val CROSS = listOf(58f, 40f, 66f, 48f, 54f, 36f, 62f, 44f)

/** Choices shown by what they do. The drawings say nothing to a screen reader: the names do. */
@Composable
fun <T> Previews(options: List<Pair<T, String>>, chosen: T, tall: Float, draw: Sketch.(T) -> Unit, onChoose: (T) -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().selectableGroup().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
        options.forEach { (value, name) ->
            val on = value == chosen
            val shape = RoundedCornerShape(14.dp)
            Column(Modifier.weight(1f, fill = false).widthIn(max = 150.dp).selectable(on, role = Role.RadioButton) { onChoose(value) }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(WIDE / tall).border(if (on) 3.dp else 1.dp, if (on) look.accent else look.rule, shape).padding(if (on) 5.dp else 1.dp).clip(RoundedCornerShape(if (on) 10.dp else 13.dp))) {
                    scale(size.width / WIDE, Offset.Zero) { Sketch(this, tall).draw(value) }
                }
                Text(name, style = if (on) Type.strong.copy(fontSize = Type.small.fontSize) else Type.small, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Small screens of the app, on a sheet [WIDE] wide and [tall] high. */
class Sketch(private val scope: DrawScope, private val tall: Float) {
    private fun bar(x: Float, y: Float, w: Float, h: Float, color: Color, round: Float = 2f) = scope.drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(round))

    /** What is behind a page. Glass lets a wallpaper through: drawn in the colours of the one of the phone, that apps may not read. */
    private fun ground(look: Look, wallpaper: Int?) {
        if (look.page.alpha > 0f) return scope.drawRect(look.page, Offset.Zero, Size(WIDE, tall))
        val (hue, strength) = Look.tint(wallpaper ?: 0xFF5B6CF0.toInt())
        fun tone(shift: Float, light: Float) = Color.hsl((hue + shift).mod(360f), .5f * strength, light)
        scope.drawRect(tone(0f, .26f), Offset.Zero, Size(WIDE, tall))
        listOf(.40f to tone(10f, .46f), .56f to tone(-40f, .40f), .72f to tone(-30f, .20f)).forEach { (at, color) ->
            scope.drawPath(
                Path().apply {
                    moveTo(0f, tall * at)
                    cubicTo(22f, tall * (at - .12f), 40f, tall * (at + .07f), 64f, tall * (at - .02f))
                    cubicTo(84f, tall * (at - .1f), 102f, tall * (at - .12f), WIDE, tall * (at - .07f))
                    lineTo(WIDE, tall)
                    lineTo(0f, tall)
                    close()
                },
                color,
            )
        }
        scope.drawRect(look.veil, Offset.Zero, Size(WIDE, tall))
    }

    /** The first page: three tools on a line, or one. */
    fun home(look: Look, wallpaper: Int?, style: HomeStyle, gauge: Boolean) {
        ground(look, wallpaper)
        bar(9f, 11f, 44f, 7f, Color.White)
        var y = 28f
        if (gauge) {
            bar(8f, y, 104f, 26f, look.card, 6f)
            bar(14f, y + 7, 40f, 4f, Color.White)
            bar(14f, y + 16, 92f, 3f, look.rule)
            bar(14f, y + 16, 36f, 3f, look.accent)
            y += 34
        }
        var n = 0
        while (y < tall) {
            if (style == HomeStyle.GRID) {
                repeat(3) { i ->
                    val x = 8f + i * 36
                    bar(x + 6, y, 20f, 20f, look.card, 6f)
                    scope.drawCircle(Color.White, 3.5f, Offset(x + 16, y + 10))
                    bar(x + 4, y + 25, 24f, 3f, look.dim)
                }
                y += 38
            } else {
                bar(9f, y, 14f, 14f, look.card, 4f)
                scope.drawCircle(Color.White, 2.6f, Offset(16f, y + 7))
                bar(30f, y + 2, CROSS[n % CROSS.size], 4f, Color.White)
                bar(30f, y + 9, 28f, 3f, look.dim)
                y += 21
            }
            n++
        }
    }

    fun folder(look: Look, wallpaper: Int?, view: ViewAs) {
        ground(look, wallpaper)
        when (view) {
            ViewAs.LIST -> repeat(7) { i ->
                val y = 11f + i * 20
                bar(9f, y, 14f, 14f, look.card, 4f)
                bar(30f, y + 2, CROSS[i], 4f, Color.White)
                bar(30f, y + 9, 34f, 3f, look.dim)
            }
            ViewAs.GRID -> repeat(9) { i ->
                val x = 8f + i % 3 * 36
                val y = 10f + i / 3 * 46
                bar(x, y, 32f, 30f, look.card, 5f)
                bar(x + 4, y + 35, 24f, 4f, Color.White)
            }
            ViewAs.COLUMNS -> {
                listOf(8f to 22f, 62f to 16f, 97f to 15f).forEach { (x, w) -> bar(x, 11f, w, 4f, Color.White) }
                bar(8f, 21f, 104f, 1f, look.rule, 0f)
                repeat(8) { i ->
                    val y = 28f + i * 15
                    bar(8f, y, 8f, 8f, look.card)
                    bar(20f, y + 2, CROSS[i] * .55f, 4f, Color.White)
                    bar(62f, y + 2, 26f, 4f, look.dim)
                    bar(98f, y + 2, 14f, 4f, look.dim)
                }
            }
        }
    }
}
