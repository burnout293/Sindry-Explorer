package io.github.burnout293.explorer.tiles

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.ui.Facts
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.Glyph
import io.github.burnout293.explorer.ui.Heading
import io.github.burnout293.explorer.ui.Line
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalConfig
import io.github.burnout293.explorer.ui.LocalLook
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.SheetBody
import io.github.burnout293.explorer.ui.SimplePage
import io.github.burnout293.explorer.ui.Type

@Composable
fun TilesPage() {
    val actions = LocalActions.current
    val added = LocalConfig.current.tiles
    SimplePage("Tuiles rapides", find = true) {
        Text("Des boutons pour le volet d’Android, à côté du Wi-Fi et du mode avion.", Modifier.padding(bottom = 10.dp), style = Type.small, color = LocalLook.current.dim)
        Panel(added)
        Quick.entries.forEach { quick ->
            Line(quick.glyph, quick.title, if (quick.name in added) "Dans ton volet" else "Pas encore dans ton volet", trailing = {
                if (quick.name !in added) PillButton("Ajouter") { if (Build.VERSION.SDK_INT >= 33) actions.addTile(quick) else actions.explainTiles(quick) }
            }, onClick = null)
        }
        Heading("Ce qu’elles font")
        Facts(Quick.entries.map { "${it.title} : ${it.phrase.replaceFirstChar(Char::lowercase)}" } + "Un appui long ouvre l’écran de la tuile.")
    }
}

/** What the panel of Android looks like with them; those not added yet are only outlined. */
@Composable
private fun Panel(added: Set<String>) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(28.dp)
    Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF0B0F17)).padding(12.dp).clearAndSetSemantics {}, Arrangement.spacedBy(8.dp)) {
        val others = listOf(R.drawable.g_wifi to "Wi-Fi", R.drawable.g_plane to "Mode avion").map { Triple(it.first, it.second, null as Boolean?) }
        (others + Quick.entries.map { Triple(it.glyph, it.title, it.name in added) }).chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (glyph, name, mine) ->
                    val ink = when (mine) { true -> look.onAccent; false -> Color(0xFFC6CDD8); null -> Color(0xFF8D98A8) }
                    val back = when (mine) {
                        true -> Modifier.background(look.accent, shape)
                        null -> Modifier.background(Color(0xFF232A36), shape)
                        false -> Modifier.drawBehind {
                            val line = 1.5.dp.toPx()
                            drawRoundRect(Color(0xFF5B6675), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(28.dp.toPx()), Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                        }
                    }
                    Row(Modifier.weight(1f).heightIn(min = 56.dp).then(back).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Glyph(glyph, null, tint = ink)
                        Text(name, style = Type.small, color = ink)
                    }
                }
            }
        }
    }
}

@RequiresApi(33)
private fun Actions.addTile(quick: Quick) {
    val asked = SystemClock.elapsedRealtime()
    activity.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(app, quick.service), quick.title, Icon.createWithResource(app, quick.glyph), activity.mainExecutor) { result ->
        when (result) {
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED, StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> app.addedTile(quick, true)
            // Nobody answers that fast: after a few refusals, Android says no without asking any more.
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> if (SystemClock.elapsedRealtime() - asked < 700) explainTiles(quick)
            else -> explainTiles(quick)
        }
    }
}

private fun Actions.explainTiles(quick: Quick) = shell.sheet {
    SheetBody("Ajouter « ${quick.title} »", "Ouvre le volet d’Android en entier, puis touche le crayon. Fais glisser « ${quick.title} » parmi les tuiles du haut.") {
        Flow(Modifier.padding(top = 12.dp)) { PillButton("Compris", main = true, onClick = shell::closeSheet) }
    }
}
