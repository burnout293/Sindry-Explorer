package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.FilesException
import io.github.burnout293.explorer.files.Trouble
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** The server shows a certificate that nobody vouches for: usual at home, but the user must decide. */
class UnknownServer(val print: String) : CertificateException("Certificat inconnu")

/** The certificate is not the one accepted before. */
class ChangedServer : CertificateException("Certificat différent")

/** Accepts what Android accepts, and the one certificate that the user accepted. */
class Trust(private val print: String) : X509TrustManager {
    private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
        init(null as KeyStore?)
        trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    /** Set when the certificate is the accepted one: its name is then not checked. */
    @Volatile var pinned = false
        private set

    val sockets by lazy { SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@Trust), null) }.socketFactory }

    override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
        val own = of(chain[0].encoded)
        if (print.isNotEmpty() && own == print) {
            pinned = true
            return
        }
        try {
            system.checkServerTrusted(chain, type)
        } catch (_: CertificateException) {
            throw if (print.isEmpty()) UnknownServer(own) else ChangedServer()
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    companion object {
        fun of(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }

        /** Digs out what went wrong with a certificate. */
        fun reason(e: Throwable): Throwable? = generateSequence(e) { it.cause.takeIf { c -> c !== it } }.firstOrNull { it is UnknownServer || it is ChangedServer }
    }
}

fun changed(e: Throwable? = null) = FilesException(Trouble.LOGIN, e, "Ce serveur n’a plus la même identité qu’avant. Si tu ne l’as pas réinstallé, ne t’y connecte pas.")
