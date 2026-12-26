package io.github.burnout293.explorer.web

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Codes of 6 digits that change every 30 seconds, as authenticator apps make them (RFC 6238). */
object Totp {
    const val STEP = 30_000L
    private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun newSeed(): ByteArray = ByteArray(20).also(SecureRandom()::nextBytes)

    /** The code of a turn: turns are counted from 1970. */
    fun code(seed: ByteArray, turn: Long): String {
        val hash = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(seed, "HmacSHA1")) }.doFinal(ByteArray(8) { (turn ushr (56 - 8 * it)).toByte() })
        val at = hash.last().toInt() and 15
        val number = (0..3).fold(0) { sum, i -> (sum shl 8) or (hash[at + i].toInt() and 255) } and Int.MAX_VALUE
        return "%06d".format(java.util.Locale.ROOT, number % 1_000_000)
    }

    fun turn(now: Long) = now / STEP

    /** Whole seconds before the next code, from 30 to 1. */
    fun left(now: Long) = ((STEP - now % STEP + 999) / 1000).toInt()

    /** Base32 without padding: how authenticator apps want the key. */
    fun letters(seed: ByteArray): String = buildString {
        var bits = 0
        var kept = 0
        for (b in seed) {
            bits = ((bits and 0xFF) shl 8) or (b.toInt() and 255)
            kept += 8
            while (kept >= 5) {
                kept -= 5
                append(LETTERS[(bits ushr kept) and 31])
            }
        }
        if (kept > 0) append(LETTERS[(bits shl (5 - kept)) and 31])
    }

    /** What an authenticator app reads, by a link or a QR code. */
    fun link(seed: ByteArray) = "otpauth://totp/Sindry%20Explorer:Acc%C3%A8s%20PC?secret=${letters(seed)}&issuer=Sindry%20Explorer&algorithm=SHA1&digits=6&period=30"
}
