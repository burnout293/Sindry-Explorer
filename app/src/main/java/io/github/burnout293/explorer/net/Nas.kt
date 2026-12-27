package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Paths
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.files.trouble
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.internal.tls.OkHostnameVerifier

/** One way in. */
data class Way(val protocol: Protocol, val port: Int, val secure: Boolean = true, val path: String = "")

private fun dav(vararg ports: Int) = ports.map { Way(Protocol.DAV, it) }
private val Sftp = Way(Protocol.SFTP, 22, false)
private val Smb = Way(Protocol.SMB, 445, false)
private val Ftps = Way(Protocol.FTP, 21)

/** What the user may have at home or elsewhere, and where it usually answers. Only ways that never send the password in clear. */
enum class Brand(val label: String, val note: String, val ways: List<Way>, val steps: List<String>) {
    SYNOLOGY(
        "Synology", "NAS, chez toi ou à distance", dav(5006, 443) + Sftp + Smb,
        listOf("Sur ton NAS, ouvre le Centre de paquets et installe « WebDAV Server ».", "Dans WebDAV Server, coche « Activer HTTPS » (port 5006).", "Écris ici l’adresse du NAS, et l’identifiant que tu utilises dessus."),
    ),
    NEXTCLOUD("Nextcloud, ownCloud", "Identification dans ton navigateur", emptyList(), listOf("Écris l’adresse que tu ouvres dans ton navigateur.", "Ton navigateur te demande ensuite d’autoriser Explorer.")),
    QNAP(
        "QNAP", "NAS, chez toi ou à distance", dav(5001, 443, 8081) + Sftp + Smb,
        listOf("Sur ton NAS, ouvre Panneau de configuration, Applications, Serveur Web, puis WebDAV.", "Active WebDAV et la connexion sécurisée.", "Écris ici l’adresse du NAS, et l’identifiant que tu utilises dessus."),
    ),
    ASUSTOR(
        "Asustor", "NAS, chez toi ou à distance", dav(9802, 443) + Sftp + Smb,
        listOf("Sur ton NAS, ouvre Services, puis WebDAV.", "Active WebDAV en version sécurisée (port 9802).", "Écris ici l’adresse du NAS, et l’identifiant que tu utilises dessus."),
    ),
    TRUENAS("TrueNAS", "Partage Windows, SFTP ou WebDAV", listOf(Smb, Sftp) + dav(443, 8081), listOf("Sur TrueNAS, crée un partage SMB, ou active le service SSH.", "Écris ici son adresse et ton identifiant.")),
    OTHER(
        "Autre", "pCloud, kDrive, Koofr, box, serveur", dav(443, 5006, 9802, 5001, 8443) + Sftp + Smb + Ftps,
        listOf("Colle l’adresse WebDAV donnée par ton service, ou écris l’adresse de ton appareil.", "Explorer essaie WebDAV, SFTP, SMB et FTPS, dans cet ordre."),
    ),
}

/** An address as typed, or pasted from a browser. */
data class Address(val scheme: String, val host: String, val port: Int?, val path: String) {
    companion object {
        fun of(text: String): Address? {
            val found = Regex("^(?:(\\w+)://)?(?:[^/@]*@)?([^/:\\s]+)(?::(\\d{1,5}))?(/\\S*)?$").find(text.trim()) ?: return null
            val (scheme, host, port, path) = found.destructured
            if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
            return Address(scheme.lowercase(), host, port.toIntOrNull(), Paths.parts(path.substringBefore('?').substringBefore('#')).joinToString("/"))
        }
    }
}

/** What to try, in order. A whole address leaves no choice. */
fun Brand.ways(address: Address): List<Way> {
    fun one(protocol: Protocol, port: Int, secure: Boolean) = listOf(Way(protocol, address.port ?: port, secure, address.path))
    return when (address.scheme) {
        "https", "davs" -> one(Protocol.DAV, 443, true)
        "http", "dav" -> one(Protocol.DAV, 80, false)
        "smb" -> one(Protocol.SMB, 445, false)
        "sftp", "ssh" -> one(Protocol.SFTP, 22, false)
        "ftps", "ftp" -> one(Protocol.FTP, 21, true)
        else -> if (address.port != null) ways.map { it.protocol to it.secure }.distinct().map { (protocol, secure) -> Way(protocol, address.port, secure, address.path) }
        else ways.map { if (it.protocol == Protocol.DAV || it.protocol == Protocol.SMB) it.copy(path = address.path) else it }
    }
}

sealed interface Tried {
    /** [server] answered and showed its files. */
    class In(val server: Server) : Tried
    /** Nobody vouches for the certificate of [way]: the user must decide. */
    class Ask(val way: Way, val print: String) : Tried
    class No(val why: String) : Tried
}

/**
 * Tries each way until one shows the files. Stops at a wrong password: insisting could lock the user out of their own server.
 * [make] gives the server for a way.
 */
fun attempt(ways: List<Way>, password: String, make: (Way) -> Server, onStep: (Way) -> Unit = {}): Tried {
    var why = "Aucune réponse. Vérifie l’adresse, et que l’appareil est allumé sur le même réseau ou accessible d’Internet."
    for (way in ways) {
        onStep(way)
        var server = make(way)
        val open = try { Socket().use { it.connect(InetSocketAddress(server.host, way.port), 4000) }; true } catch (_: IOException) { false }
        if (!open) continue
        try {
            val drive = server.drive(password) { server = server.copy(print = it) }
            try { drive.list("") } finally { (drive as? Closeable)?.runCatching { close() } }
            return Tried.In(server)
        } catch (e: IOException) {
            val unknown = Trust.reason(e)
            if (unknown is UnknownServer) return Tried.Ask(way, unknown.print)
            why = when {
                e.trouble() == Trouble.LOGIN -> return Tried.No(if (e is FilesException && e.message != Trouble.LOGIN.text) e.message!! else "Nom d’utilisateur ou mot de passe refusé")
                e is FilesException && e.message != e.trouble.text -> e.message!!
                e.trouble() == Trouble.MISSING -> "L’appareil répond, mais pas à cette adresse"
                else -> "L’appareil répond, mais n’ouvre pas ses fichiers par ${way.protocol.label}"
            }
        }
    }
    return Tried.No(why)
}

/** The sign-in of Nextcloud in the browser: it gives Explorer a password of its own, that can be taken back there. */
class NextLogin(private val base: HttpUrl, print: String) {
    private val trust = Trust(print)
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        // It carries a password: it must not be led elsewhere.
        .followRedirects(false)
        .sslSocketFactory(trust.sockets, trust)
        .hostnameVerifier { host, session -> print.isNotEmpty() && Trust.of(session.peerCertificates[0].encoded) == print || OkHostnameVerifier.verify(host, session) }.build()
    private var token = ""
    private lateinit var poll: HttpUrl

    class Login(val user: String, val password: String)

    /** Null when this server does not know this way, such as ownCloud. Gives the page to open. */
    fun start(): String? {
        val url = base.newBuilder().addPathSegments("index.php/login/v2").build()
        val json = client.newCall(Request.Builder().url(url).header("User-Agent", AGENT).post(ByteArray(0).toRequestBody()).build()).execute().use { response ->
            if (response.code >= 500) throw FilesException(Trouble.OFFLINE)
            if (!response.isSuccessful) return null
            read(response.body.string())
        } ?: return null
        token = json["poll"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull ?: return null
        poll = own(json["poll"]?.jsonObject?.get("endpoint")?.jsonPrimitive?.contentOrNull) ?: return null
        return own(json["login"]?.jsonPrimitive?.contentOrNull)?.toString()
    }

    /** Null as long as the user has not agreed. */
    fun ask(): Login? = client.newCall(Request.Builder().url(poll).header("User-Agent", AGENT).post(FormBody.Builder().add("token", token).build()).build()).execute().use { response ->
        if (!response.isSuccessful) return null
        val json = read(response.body.string()) ?: return null
        Login(json["loginName"]?.jsonPrimitive?.contentOrNull ?: return null, json["appPassword"]?.jsonPrimitive?.contentOrNull ?: return null)
    }

    private fun read(text: String): JsonObject? = try { Json.parseToJsonElement(text).jsonObject } catch (_: IllegalArgumentException) { null }

    /** Behind a proxy, Nextcloud often gives its inner address: only the path is believed. */
    private fun own(url: String?): HttpUrl? = url?.toHttpUrlOrNull()?.newBuilder()?.scheme(base.scheme)?.host(base.host)?.port(base.port)?.build()

    companion object {
        /** Shown by Nextcloud in its list of devices. */
        private const val AGENT = "Sindry Explorer"

        fun base(address: Address): HttpUrl? = try {
            HttpUrl.Builder().scheme(if (address.scheme == "http") "http" else "https").host(address.host).apply {
                if (address.port != null) port(address.port)
                // Pasted from the browser, it may end inside a page of Nextcloud.
                Paths.parts(address.path).takeWhile { it != "index.php" && it != "apps" && it != "remote.php" && it != "login" && it != "s" }.forEach(::addPathSegment)
            }.build()
        } catch (_: IllegalArgumentException) {
            null
        }

        fun server(base: HttpUrl, id: String, name: String, user: String, secret: String, print: String) = Server(
            id, Protocol.DAV, name, base.host, base.port, user, secret, (base.pathSegments.filter { it.isNotEmpty() } + listOf("remote.php", "webdav")).joinToString("/"), base.isHttps, print, cloud = true,
        )
    }
}
