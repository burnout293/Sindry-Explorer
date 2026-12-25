package io.github.burnout293.explorer.system

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts passwords with a key that never leaves the phone's own safe. */
object Safe {
    private const val KEY = "explorer-secrets"
    private const val WAY = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized
    fun lock(text: String): String {
        if (text.isEmpty()) return ""
        val cipher = Cipher.getInstance(WAY).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.encodeToByteArray()), Base64.NO_WRAP)
    }

    /** Empty when it can no longer be read: the user is then asked again. */
    @Synchronized
    fun unlock(locked: String): String {
        if (locked.isEmpty()) return ""
        return try {
            val bytes = Base64.decode(locked, Base64.NO_WRAP)
            Cipher.getInstance(WAY).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        } catch (_: GeneralSecurityException) {
            ""
        } catch (_: IllegalArgumentException) {
            ""
        }
    }
}
