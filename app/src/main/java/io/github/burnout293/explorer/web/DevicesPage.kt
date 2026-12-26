package io.github.burnout293.explorer.web

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.ui.Flow
import io.github.burnout293.explorer.ui.Heading
import io.github.burnout293.explorer.ui.Line
import io.github.burnout293.explorer.ui.LocalActions
import io.github.burnout293.explorer.ui.LocalConfig
import io.github.burnout293.explorer.ui.PillButton
import io.github.burnout293.explorer.ui.SimplePage
import java.text.DateFormat
import java.util.Date

private const val DAY = 86_400_000L

/** The computers that are in, known, or blocked. */
@Composable
fun DevicesPage() {
    val actions = LocalActions.current
    val web = actions.app.web
    val pc = LocalConfig.current.pc
    val people = people()
    val here = people.here
    val now = System.currentTimeMillis()
    SimplePage("Appareils") {
        Heading("Connectés")
        if (here.isEmpty()) Soft("Aucun PC connecté.", align = TextAlign.Start)
        here.forEach { one ->
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(one.since))
            Line(R.drawable.g_monitor, one.who.name, "${one.who.from}, depuis $time" + if (now - one.last > 120_000) ", page fermée ou cachée" else "", trailing = {
                PillButton("Déconnecter") {
                    web.cut(one.mark)
                    actions.shell.say(if (one.known) "Déconnecté : il devra retaper un code" else "Déconnecté")
                }
            }, onClick = null)
        }
        if (here.size > 1) Flow(Modifier.padding(top = 8.dp)) { PillButton("Tout déconnecter") { here.forEach { web.cut(it.mark) } } }
        Heading("Mémorisés")
        val known = pc.known.filter { it.until > now }
        if (known.isEmpty()) Soft("Aucun PC mémorisé.", align = TextAlign.Start)
        known.forEach { one ->
            val days = ((one.until - now + DAY - 1) / DAY).toInt()
            Line(R.drawable.g_monitor, one.name, if (days > 1) "Encore $days jours" else "Dernier jour", trailing = { PillButton("Oublier") { web.cut(one.mark); web.forget(one.mark) } }, onClick = null)
        }
        Heading("Bloqués")
        val waiting = people.waiting.filter { w -> pc.blocked.none { it.from == w.from } }
        if (pc.blocked.isEmpty() && waiting.isEmpty()) Soft("Aucun appareil bloqué.", align = TextAlign.Start)
        fun free(from: String) {
            web.forgive(from)
            actions.shell.say("Débloqué")
        }
        waiting.forEach { one ->
            val left = ((one.until - now) / 1000).coerceAtLeast(0)
            Line(R.drawable.g_clock, one.from, "${one.name}, encore ${left / 60}:${"%02d".format(left % 60)}", trailing = { PillButton("Débloquer") { free(one.from) } }, onClick = null)
        }
        pc.blocked.reversed().forEach { one ->
            Line(R.drawable.g_lock, one.from, "${one.name}, le ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(one.since))}", trailing = { PillButton("Débloquer") { free(one.from) } }, onClick = null)
        }
        Soft("5 codes faux à la suite bloquent un appareil 5 minutes. Au bout de 10, il reste bloqué jusqu’à ce que tu le débloques ici.", Modifier.padding(top = 18.dp), TextAlign.Start)
        Soft("Android cache l’adresse MAC des autres appareils : Explorer les reconnaît à leur adresse IP et à une marque dans leur navigateur.", Modifier.padding(top = 8.dp), TextAlign.Start)
    }
}
