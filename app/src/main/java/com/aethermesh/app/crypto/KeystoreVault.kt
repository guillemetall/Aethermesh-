package com.aethermesh.app.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.aethermesh.app.util.ErrorLogStore
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed Android Keystore envelope encryption for local SharedPreferences
 * (channel passphrases and recent message history).
 * Falls back to an app-private AES-256 key file (never plaintext) if Keystore is unavailable.
 */
object KeystoreVault {
    private const val TAG = "KeystoreVault"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "aethermesh_local_vault_key_v1"
    private const val SW_KEY_FILE = ".aether_sw_vault.key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_NONCE_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val ENC_PREFIX = "enc:"
    private const val SW_PREFIX = "sw:"

    @Volatile
    private var keyReadyCached: Boolean? = null

    @Volatile
    private var swKeyFile: File? = null

    private val secureRandom = SecureRandom()

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        swKeyFile = File(appCtx.filesDir, SW_KEY_FILE)
    }

    fun isAvailable(): Boolean {
        keyReadyCached?.let { return it }
        val ok = runCatching { getOrCreateKey() != null }.getOrDefault(false)
        keyReadyCached = ok
        return ok
    }

    fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val hwKey = getOrCreateKey()
        if (hwKey != null) {
            runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, hwKey)
                val iv = cipher.iv
                val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
                val combined = ByteBuffer.allocate(iv.size + ciphertext.size)
                    .put(iv)
                    .put(ciphertext)
                    .array()
                return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
            }.onFailure { err ->
                Log.w(TAG, "HW encrypt failed: ${err.message}")
                ErrorLogStore.recordWarn(TAG, "Keystore encrypt fallback", err)
            }
        }

        val swKey = getOrCreateSoftwareKey() ?: return ""
        return runCatching {
            val nonce = ByteArray(GCM_NONCE_BYTES)
            secureRandom.nextBytes(nonce)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, swKey, GCMParameterSpec(GCM_TAG_BITS, nonce))
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteBuffer.allocate(nonce.size + ciphertext.size)
                .put(nonce)
                .put(ciphertext)
                .array()
            SW_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse { err ->
            Log.w(TAG, "SW encrypt failed: ${err.message}")
            ErrorLogStore.recordError(TAG, "Vault encrypt failed", err)
            ""
        }
    }

    fun decrypt(stored: String?): String? {
        if (stored.isNullOrEmpty()) return stored
        if (stored.startsWith(ENC_PREFIX)) {
            return runCatching {
                val key = getOrCreateKey() ?: return null
                val raw = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
                if (raw.size <= GCM_NONCE_BYTES + (GCM_TAG_BITS / 8)) return null
                val iv = raw.copyOfRange(0, GCM_NONCE_BYTES)
                val ciphertext = raw.copyOfRange(GCM_NONCE_BYTES, raw.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }.getOrElse { err ->
                Log.w(TAG, "Decrypt failed: ${err.message}")
                ErrorLogStore.recordWarn(TAG, "HW decrypt failed", err)
                null
            }
        }
        if (stored.startsWith(SW_PREFIX)) {
            return runCatching {
                val key = getOrCreateSoftwareKey() ?: return null
                val raw = Base64.decode(stored.removePrefix(SW_PREFIX), Base64.NO_WRAP)
                if (raw.size <= GCM_NONCE_BYTES + (GCM_TAG_BITS / 8)) return null
                val iv = raw.copyOfRange(0, GCM_NONCE_BYTES)
                val ciphertext = raw.copyOfRange(GCM_NONCE_BYTES, raw.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }.getOrElse { err ->
                Log.w(TAG, "SW decrypt failed: ${err.message}")
                ErrorLogStore.recordWarn(TAG, "SW decrypt failed", err)
                null
            }
        }
        // Legacy plaintext value from pre-hardening build — caller upgrades on next write.
        return stored
    }

    private fun getOrCreateKey(): SecretKey? {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }.getOrElse { err ->
            Log.w(TAG, "Keystore unavailable: ${err.message}")
            ErrorLogStore.recordWarn(TAG, "Keystore unavailable", err)
            null
        }
    }

    private fun getOrCreateSoftwareKey(): SecretKey? {
        val target = swKeyFile ?: return null
        return runCatching {
            val keyBytes = if (target.exists() && target.length() == 32L) {
                target.readBytes()
            } else {
                ByteArray(32).also { bytes ->
                    secureRandom.nextBytes(bytes)
                    target.writeBytes(bytes)
                }
            }
            SecretKeySpec(keyBytes, "AES")
        }.getOrElse { err ->
            ErrorLogStore.recordError(TAG, "Software vault key failed", err)
            null
        }
    }
}
