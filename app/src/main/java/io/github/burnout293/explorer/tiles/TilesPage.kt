package io.github.burnout293.explorer.tiles

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.Actions
import io.github.burnout293.explorer.ui.Flow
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
    SimplePage("Tuiles rapides") {
        Text("Des boutons pour le volet d’Android, à côté du Wi-Fi et du mode avion. Un appui long ouvre l’écran de la tuile.", Modifier.padding(bottom = 10.dp), style = Type.small, color = LocalLook.current.dim)
        Quick.entries.forEach { quick ->
            Line(quick.glyph, quick.title, quick.phrase, trailing = {
                if (quick.name in added) Text("Ajoutée", Modifier.padding(horizontal = 16.dp), style = Type.label, color = LocalLook.current.dim)
                else PillButton("Ajouter") { if (Build.VERSION.SDK_INT >= 33) actions.addTile(quick) else actions.explainTiles(quick) }
            }, onClick = null)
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
