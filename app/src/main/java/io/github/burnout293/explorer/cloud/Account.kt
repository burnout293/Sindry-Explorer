package io.github.burnout293.explorer.cloud

import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Trouble
import io.github.burnout293.explorer.web.Site
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class Service(val label: String, val auth: String, val token: String, val scope: String, val extra: Map<String, String>) {
    GOOGLE(
        "Google Drive", "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", "https://www.googleapis.com/auth/drive",
        mapOf("access_type" to "offline", "prompt" to "consent"),
    ),
    ONEDRIVE(
        "OneDrive", "https://login.microsoftonline.com/common/oauth2/v2.0/authorize", "https://login.microsoftonline.com/common/oauth2/v2.0/token", "Files.ReadWrite offline_access",
        mapOf("prompt" to "select_account"),
    ),
    DROPBOX("Dropbox", "https://www.dropbox.com/oauth2/authorize", "https://api.dropboxapi.com/oauth2/token", "", mapOf("token_access_type" to "offline")),
}

/** What the service calls Explorer. Typed by the user, who registered it: the public source holds none. */
@Serializable
data class Key(val id: String, /** Encrypted by the phone. Google wants one even though it hides nothing. */ val secret: String = "")

@Serializable
data class Cloud(val id: String, val service: Service, val name: String, /** Permission to come back, encrypted by the phone. */ val pass: String) {
    val driveId: String get() = "cloud:$id"
}

private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()

internal fun JsonElement?.obj(name: String): JsonObject? = (this as? JsonObject)?.get(name) as? JsonObject
internal fun JsonElement?.text(name: String): String? = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.number(name: String): Long? = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

/** The page where the user agrees, in their own browser: Explorer never sees the password. */
class SignIn(private val service: Service, private val key: String, private val secret: String, private val tokenUrl: String = service.token) {
    private val proof = Site.random() + Site.random()
    val state = Site.random()

    val page: String = service.auth.toHttpUrl().newBuilder().apply {
        addQueryParameter("client_id", key)
        addQueryParameter("redirect_uri", BACK)
        addQueryParameter("response_type", "code")
        if (service.scope.isNotEmpty()) addQueryParameter("scope", service.scope)
        addQueryParameter("state", state)
        // Whoever steals the answer of the browser can do nothing without the proof, which never left the app.
        addQueryParameter("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(proof.encodeToByteArray())))
        addQueryParameter("code_challenge_method", "S256")
        service.extra.forEach { (k, v) -> addQueryParameter(k, v) }
    }.build().toString()

    /** Gives the permission to come back. */
    fun finish(code: String): String {
        val answer = exchange(tokenUrl, buildMap {
            put("client_id", key)
            if (secret.isNotEmpty()) put("client_secret", secret)
            put("grant_type", "authorization_code")
            put("code", code)
            put("redirect_uri", BACK)
            put("code_verifier", proof)
        })
        return answer.text("refresh_token") ?: throw FilesException(Trouble.LOGIN, detail = "Le service n’a pas donné d’accès durable")
    }

    companion object {
        const val PORT = 53682
        const val BACK = "http://localhost:$PORT/"
    }
}

internal fun exchange(url: String, form: Map<String, String>): JsonObject {
    val body = FormBody.Builder().apply { form.forEach(::add) }.build()
    return http.newCall(Request.Builder().url(url).post(body).build()).execute().use { response ->
        val json = runCatching { Json.parseToJsonElement(response.body.string()).jsonObject }.getOrNull()
        if (!response.isSuccessful || json == null) {
            val why = json.text("error")
            throw if (response.code >= 500) FilesException(Trouble.OFFLINE) else FilesException(
                Trouble.LOGIN,
                detail = when (why) {
                    "invalid_grant" -> "La connexion a expiré : reconnecte-toi dans Cloud"
                    "invalid_client", "unauthorized_client" -> "Le service ne reconnaît pas l’identifiant d’Explorer : vérifie-le dans Cloud"
                    else -> "Le service refuse la connexion" + if (why != null) " ($why)" else ""
                },
            )
        }
        json
    }
}

/** Talks to a service, with a pass that is renewed when it expires. */
class Account(private val service: Service, private val key: String, private val secret: String, private var pass: String, private val tokenUrl: String = service.token, private val onPass: (String) -> Unit = {}) {
    private var token = ""
    private var until = 0L

    @Synchronized
    private fun token(old: String? = null): String {
        if (token.isEmpty() || token == old || System.currentTimeMillis() > until) {
            if (pass.isEmpty()) throw FilesException(Trouble.LOGIN, detail = "Reconnecte-toi dans Cloud")
            val answer = exchange(tokenUrl, buildMap { put("client_id", key); if (secret.isNotEmpty()) put("client_secret", secret); put("grant_type", "refresh_token"); put("refresh_token", pass) })
            token = answer.text("access_token") ?: throw FilesException(Trouble.LOGIN)
            until = System.currentTimeMillis() + ((answer.number("expires_in") ?: 3600) - 120) * 1000
            // Microsoft gives a new one each time.
            answer.text("refresh_token")?.takeIf { it != pass }?.let { pass = it; onPass(it) }
        }
        return token
    }

    /** [accept]: answers that are not failures for the one who asks. */
    fun send(request: Request, signed: Boolean = true, accept: (Int) -> Boolean = { false }): Response {
        var used = if (signed) token() else ""
        var tries = 0
        while (true) {
            val response = http.newCall(if (signed) request.newBuilder().header("Authorization", "Bearer $used").build() else request).execute()
            if (response.isSuccessful || accept(response.code)) return response
            val body = runCatching { response.body.string() }.getOrDefault("")
            response.close()
            val slow = response.code == 429 || response.code == 503 || response.code == 403 && "ateLimitExceeded" in body
            val again = request.body?.isOneShot() != true
            when {
                response.code == 401 && signed && tries == 0 -> used = token(used)
                slow && again && tries < 4 -> Thread.sleep(((response.header("Retry-After")?.toLongOrNull() ?: (1L shl tries)) * 1000).coerceIn(500, 20_000))
                else -> throw FilesException(
                    when {
                        "insufficient_space" in body || "torageQuotaExceeded" in body || "quotaLimitReached" in body || response.code == 507 -> Trouble.FULL
                        response.code == 401 -> Trouble.LOGIN
                        "not_found" in body || response.code == 404 || response.code == 410 -> Trouble.MISSING
                        "conflict" in body || response.code == 409 && "nameAlreadyExists" in body || response.code == 412 -> Trouble.EXISTS
                        response.code == 403 -> Trouble.DENIED
                        response.code >= 500 || slow -> Trouble.OFFLINE
                        else -> Trouble.FAILED
                    },
                )
            }
            tries++
        }
    }

    fun json(request: Request, accept: (Int) -> Boolean = { false }): JsonObject = send(request, accept = accept).use { response ->
        val text = response.body.string()
        if (text.isBlank()) JsonObject(emptyMap()) else try { Json.parseToJsonElement(text).jsonObject } catch (e: IllegalArgumentException) { throw IOException(e) }
    }
}

/** Sends a file in pieces: a service forgets nothing of the previous ones when the network hiccups. */
internal abstract class Pieces(private val unit: Int) : java.io.OutputStream() {
    private var held = java.io.ByteArrayOutputStream()
    private var at = 0L
    private var closed = false
    private var broken = false

    /** [last] is only true for the piece that ends the file, which may be empty. */
    protected abstract fun piece(bytes: ByteArray, len: Int, at: Long, last: Boolean)

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        var done = 0
        while (done < len) {
            // Kept until more comes: the last piece must be known as such.
            if (held.size() == unit) flushPiece(false)
            val n = minOf(unit - held.size(), len - done)
            held.write(b, off + done, n)
            done += n
        }
    }

    private fun flushPiece(last: Boolean) {
        val bytes = held.toByteArray()
        try {
            piece(bytes, bytes.size, at, last)
        } catch (e: IOException) {
            broken = true
            throw e
        }
        at += bytes.size
        held = java.io.ByteArrayOutputStream()
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!broken) flushPiece(true)
    }
}
