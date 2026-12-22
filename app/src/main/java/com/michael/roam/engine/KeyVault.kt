package com.michael.roam.engine

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the crew's key with one that never leaves the phone's secure hardware. */
class KeyVault : Vault {
    override fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    override fun seal(secret: ByteArray): String {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, phoneKey(create = true))
        val iv = cipher.iv
        return Base64.getEncoder().encodeToString(byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(secret))
    }

    override fun open(sealed: String): ByteArray? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val ivSize = bytes[0].toInt()
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, phoneKey(create = false), GCMParameterSpec(128, bytes, 1, ivSize))
        cipher.doFinal(bytes, 1 + ivSize, bytes.size - 1 - ivSize)
    } catch (e: Exception) {
        Log.e("ROAM", "Couldn't open a stored key", e)
        null
    }

    @Synchronized
    private fun phoneKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "The phone's key is gone" }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run { init(spec); generateKey() }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "roam"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}
