package io.github.burnout293.explorer

import io.github.burnout293.explorer.data.Backup
import io.github.burnout293.explorer.link.AppLink

/** What Sindry Core can ask: see link/README.md. Never the name of a file, a folder, a server nor a Wi-Fi: the report is made to be copied. */
class CoreLink : AppLink() {
    private val app get() = context!!.applicationContext as ExplorerApp

    override fun busy() = if (app.shown) "l’appli est ouverte" else app.doing()

    override fun lines(): List<String> {
        val config = app.store.config.value
        val web = app.web.state.value
        val missing = if (config.pc.auto) app.arrival.missing().size else 0
        return listOf(
            "Accès aux fichiers : " + if (app.storage.allowed()) "accordé" else "refusé par Android",
            "Accès PC : " + (if (web.full) "allumé" else "éteint") + if (config.pc.https) ", chiffré" else ", non chiffré",
            "Allumage automatique : " + if (!config.pc.auto) "désactivé" else if (missing == 0) "activé" else "activé, accords d’Android manquants : $missing",
            "Serveurs et clouds ajoutés : ${config.servers.size + config.clouds.size}",
        )
    }

    override fun export() = Backup.write(app.store.config.value)

    override fun restore(text: String) = app.restore(text)
}
