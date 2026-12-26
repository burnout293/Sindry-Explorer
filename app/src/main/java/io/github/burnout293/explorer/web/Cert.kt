package io.github.burnout293.explorer.web

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * The identity of the phone for encrypted pages. It signs itself: nobody else vouches for a phone on a home
 * network, so a browser warns once. It cannot sign for others: installed on a computer, it only opens this phone.
 */
class Cert(val certificate: X509Certificate, val key: PrivateKey) {
    /** What the browser shows too, to compare. */
    val print: String get() = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(" ") { "%02X".format(it) }

    fun context(): SSLContext {
        val none = CharArray(0)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("explorer", key, none, arrayOf(certificate))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, none) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
    }

    companion object {
        fun read(certificate: ByteArray, key: ByteArray) = Cert(
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certificate)) as X509Certificate,
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key)),
        )

        fun make(names: List<String>, addresses: List<InetAddress>, from: Instant = Instant.now()): Cert {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val way = seq(oid("1.2.840.10045.4.3.2"))
            val name = seq(tlv(0x31, seq(oid("2.5.4.3"), tlv(0x0C, "Sindry Explorer".encodeToByteArray()))))
            val alternatives = seq(*(names.map { tlv(0x82, it.encodeToByteArray()) } + addresses.map { tlv(0x87, it.address) }).toTypedArray())
            val yes = tlv(1, byteArrayOf(-1))
            val more = seq(
                seq(oid("2.5.29.19"), yes, tlv(4, seq())),
                seq(oid("2.5.29.15"), yes, tlv(4, tlv(3, byteArrayOf(7, 0x80.toByte())))),
                seq(oid("2.5.29.37"), tlv(4, seq(oid("1.3.6.1.5.5.7.3.1")))),
                seq(oid("2.5.29.17"), tlv(4, alternatives)),
            )
            val body = seq(
                tlv(0xA0, tlv(2, byteArrayOf(2))), tlv(2, BigInteger(120, SecureRandom()).setBit(120).toByteArray()), way, name,
                seq(date(from.minus(1, ChronoUnit.DAYS)), date(from.plus(3650, ChronoUnit.DAYS))), name, pair.public.encoded, tlv(0xA3, more),
            )
            val sign = Signature.getInstance("SHA256withECDSA").apply { initSign(pair.private); update(body) }.sign()
            return read(seq(body, way, tlv(3, byteArrayOf(0) + sign)), pair.private.encoded)
        }

        // DER, the way certificates are written: a kind, a length, a content.
        private fun tlv(kind: Int, content: ByteArray): ByteArray {
            val n = content.size
            val length = when {
                n < 128 -> byteArrayOf(n.toByte())
                n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
                else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
            }
            return byteArrayOf(kind.toByte()) + length + content
        }
        private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
        private fun date(time: Instant) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC).format(time).let { if (it < "2050") tlv(0x17, it.substring(2).encodeToByteArray()) else tlv(0x18, it.encodeToByteArray()) }
        private fun oid(text: String): ByteArray {
            val parts = text.split('.').map { it.toLong() }
            val out = mutableListOf((parts[0] * 40 + parts[1]).toByte())
            for (part in parts.drop(2)) {
                val seven = generateSequence(part) { it shr 7 }.takeWhile { it > 0 }.map { (it and 127).toInt() }.toList().ifEmpty { listOf(0) }.reversed()
                seven.forEachIndexed { i, b -> out += (if (i < seven.size - 1) b or 128 else b).toByte() }
            }
            return tlv(6, out.toByteArray())
        }
    }
}
