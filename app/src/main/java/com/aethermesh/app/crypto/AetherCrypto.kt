package com.aethermesh.app.crypto

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic engine for AetherMesh:
 * - Authenticated AES/GCM/NoPadding (128-bit key, 12-byte nonce, 128-bit auth tag)
 * - SHA-256 derived AES-128 key + 2-byte ChannelHash per group channel
 * - Ephemeral ECDH (P-256 / secp256r1) key exchange for private 1-to-1 chats
 * - Persistent ECDSA (P-256) identity keypair + rotating pairwise HMAC-SHA256 beacon proofs
 *   (prevents alias/MitM spoofing without exposing a trackable static ID in cleartext BLE)
 * - Fast FNV-1a 32-bit hash for LRU packet deduplication
 * - Ephemeral node ID rotation every 10 minutes
 */
class AetherCrypto(
    initialPassphrase: String = DEFAULT_PUBLIC_PASSPHRASE,
    persistedIdentityEncoded: Pair<String, String>? = null
) {

    data class ParsedContactQr(
        val alias: String,
        val publicKeyB64: String,
        val fingerprint: String
    )

    companion object {
        private const val AES_ALGORITHM = "AES"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val AES_KEY_BYTES = 16 // 128-bit
        private const val ECDSA_SIGNATURE_ALG = "SHA256withECDSA"
        private const val HMAC_ALG = "HmacSHA256"
        private const val BEACON_TAG_BYTES = 6

        const val ROTATION_INTERVAL_MS = 10L * 60L * 1000L // 10 minutes
        const val ROTATION_GRACE_MS = 2L * 60L * 1000L // 2 minutes grace for in-flight DMs
        const val DEFAULT_PUBLIC_PASSPHRASE = "AetherMesh-Public-Open-Channel"
        const val PUBLIC_CHANNEL_HASH: Short = 0x0000

        private val FNV_OFFSET_BASIS = 0x811c9dc5.toInt()
        private const val FNV_PRIME = 0x01000193

        fun fnv1aHash32(data: ByteArray): Int {
            var hash = FNV_OFFSET_BASIS
            for (b in data) {
                hash = hash xor (b.toInt() and 0xFF)
                hash *= FNV_PRIME
            }
            return hash
        }

        fun deriveChannelKey(passphrase: String): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(passphrase.trim().toByteArray(Charsets.UTF_8)).copyOf(AES_KEY_BYTES)
        }

        /**
         * Derives a 2-byte ChannelHash from SHA-256(passphrase).
         * 0x0000 is reserved for the open Public channel.
         */
        fun deriveChannelHash(passphrase: String, isPublic: Boolean = false): Short {
            if (isPublic) return PUBLIC_CHANNEL_HASH
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("aether:ch:${passphrase.trim()}".toByteArray(Charsets.UTF_8))
            val raw = ((digest[0].toInt() and 0xFF) shl 8) or (digest[1].toInt() and 0xFF)
            return (if (raw == 0) 0x0001 else raw).toShort()
        }

        fun fingerprintForKey(keyBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(keyBytes)
            return digest.take(4).joinToString(":") { "%02X".format(it) }
        }

        fun identityFingerprintForKey(publicKeyBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(publicKeyBytes)
            return (0 until 8 step 2).joinToString(":") { i ->
                "%02X%02X".format(digest[i], digest[i + 1])
            }
        }

        fun identityFingerprintForB64(publicKeyB64: String): String? {
            return runCatching {
                val bytes = Base64.getDecoder().decode(publicKeyB64.trim())
                if (bytes.size < 32) return null
                identityFingerprintForKey(bytes)
            }.getOrNull()
        }

        fun isValidEcPublicKeyB64(publicKeyB64: String): Boolean {
            return runCatching {
                val bytes = Base64.getDecoder().decode(publicKeyB64.trim())
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
                true
            }.getOrDefault(false)
        }

        fun formatShortId(nodeId: Int): String = String.format("%08X", nodeId)

        fun generateEphemeralNodeId(rng: SecureRandom = SecureRandom()): Int {
            var id = rng.nextInt()
            while (id == 0) {
                id = rng.nextInt()
            }
            return id
        }

        fun buildCanonicalAuthBytes(
            typeCode: Byte,
            channelHash: Short,
            msgId: Int,
            srcId: Int,
            dstId: Int,
            contentText: String
        ): ByteArray {
            val contentDigest = MessageDigest.getInstance("SHA-256")
                .digest(contentText.toByteArray(Charsets.UTF_8))
            return ByteBuffer.allocate(15 + contentDigest.size)
                .order(ByteOrder.BIG_ENDIAN)
                .put(typeCode)
                .putShort(channelHash)
                .putInt(msgId)
                .putInt(srcId)
                .putInt(dstId)
                .put(contentDigest)
                .array()
        }

        fun verifyIdentitySignature(publicKeyB64: String, data: ByteArray, signatureB64: String): Boolean {
            if (publicKeyB64.isBlank() || signatureB64.isBlank()) return false
            return runCatching {
                val pubBytes = Base64.getDecoder().decode(publicKeyB64.trim())
                val sigBytes = Base64.getDecoder().decode(signatureB64.trim())
                val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pubBytes))
                val sig = Signature.getInstance(ECDSA_SIGNATURE_ALG)
                sig.initVerify(pubKey)
                sig.update(data)
                sig.verify(sigBytes)
            }.getOrDefault(false)
        }

        fun parseContactQrPayload(raw: String): ParsedContactQr? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("aether://contact", ignoreCase = true)) return null
            val query = trimmed.substringAfter('?', "")
            if (query.isEmpty()) return null
            val params = query.split('&').mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) null
                else {
                    val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                    val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                    k to v
                }
            }.toMap()
            val pubUrl = params["pub"] ?: return null
            val pubStd = runCatching {
                val bytes = Base64.getUrlDecoder().decode(pubUrl)
                Base64.getEncoder().encodeToString(bytes)
            }.getOrNull() ?: return null
            if (!isValidEcPublicKeyB64(pubStd)) return null
            val fp = identityFingerprintForB64(pubStd) ?: return null
            val alias = params["alias"].orEmpty().trim().replace(Regex("[\\p{Cntrl}]+"), " ").take(24)
                .ifEmpty { "Peer-${fp.take(4)}" }
            return ParsedContactQr(alias = alias, publicKeyB64 = pubStd, fingerprint = fp)
        }
    }

    private val secureRandom = SecureRandom()
    private val keyLock = Any()

    @Volatile
    private var defaultKey: ByteArray = deriveChannelKey(initialPassphrase)

    @Volatile
    var defaultPassphrase: String = initialPassphrase
        private set

    private val identityKeyPair: KeyPair = restoreOrGenerateIdentityKeyPair(persistedIdentityEncoded)
    private var ecKeyPair: KeyPair = generateEcdhKeyPair()
    private val peerSharedKeys = mutableMapOf<Int, ByteArray>()
    private val previousPeerSharedKeys = mutableMapOf<Int, ByteArray>()

    @Volatile
    var ephemeralNodeId: Int = generateEphemeralNodeId(secureRandom)
        private set

    @Volatile
    var previousNodeId: Int? = null
        private set

    @Volatile
    var lastRotationMs: Long = System.currentTimeMillis()
        private set

    private fun restoreOrGenerateIdentityKeyPair(encoded: Pair<String, String>?): KeyPair {
        if (encoded != null && encoded.first.isNotBlank() && encoded.second.isNotBlank()) {
            val restored = runCatching {
                val kf = KeyFactory.getInstance("EC")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded.first)))
                val pub = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(encoded.second)))
                KeyPair(pub, priv)
            }.getOrNull()
            if (restored != null) return restored
        }
        return generateEcdhKeyPair()
    }

    private fun generateEcdhKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return generator.generateKeyPair()
    }

    fun exportIdentityKeyPairEncoded(): Pair<String, String> {
        val enc = Base64.getEncoder()
        return enc.encodeToString(identityKeyPair.private.encoded) to enc.encodeToString(identityKeyPair.public.encoded)
    }

    fun identityPublicKeyBytes(): ByteArray = identityKeyPair.public.encoded

    fun identityPublicKeyB64(): String = Base64.getEncoder().encodeToString(identityKeyPair.public.encoded)

    fun identityFingerprint(): String = identityFingerprintForKey(identityKeyPair.public.encoded)

    fun toContactQrPayload(alias: String): String {
        val cleanAlias = alias.trim().take(24).ifEmpty { "Aether-Node" }
        val pubUrl = Base64.getUrlEncoder().withoutPadding().encodeToString(identityKeyPair.public.encoded)
        return "aether://contact?v=1&alias=${URLEncoder.encode(cleanAlias, "UTF-8")}&pub=${URLEncoder.encode(pubUrl, "UTF-8")}"
    }

    fun signIdentityPayload(data: ByteArray): String {
        val sig = Signature.getInstance(ECDSA_SIGNATURE_ALG)
        sig.initSign(identityKeyPair.private, secureRandom)
        sig.update(data)
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    fun computePairwiseBeaconKey(peerIdentityPublicKeyB64: String): ByteArray? {
        return runCatching {
            val remoteBytes = Base64.getDecoder().decode(peerIdentityPublicKeyB64.trim())
            val remotePub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(remoteBytes))
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(identityKeyPair.private)
            agreement.doPhase(remotePub, true)
            val secret = agreement.generateSecret()
            val prefix = "aether:beacon-hmac:v1".toByteArray(Charsets.UTF_8)
            MessageDigest.getInstance("SHA-256").digest(prefix + secret)
        }.getOrNull()
    }

    fun computeRotatingBeaconTag(
        pairwiseBeaconKey: ByteArray,
        ephemeralNodeId: Int,
        ephemeralEcdhPubBytes: ByteArray
    ): String {
        val mac = Mac.getInstance(HMAC_ALG)
        mac.init(SecretKeySpec(pairwiseBeaconKey, HMAC_ALG))
        val idBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(ephemeralNodeId).array()
        mac.update(idBuf)
        mac.update(ephemeralEcdhPubBytes)
        val full = mac.doFinal()
        return Base64.getEncoder().encodeToString(full.copyOf(BEACON_TAG_BYTES))
    }

    fun verifyRotatingBeaconTag(
        pairwiseBeaconKey: ByteArray,
        ephemeralNodeId: Int,
        ephemeralEcdhPubBytes: ByteArray,
        candidateTagB64: String
    ): Boolean {
        val candidateBytes = runCatching { Base64.getDecoder().decode(candidateTagB64.trim()) }.getOrNull()
            ?: return false
        if (candidateBytes.size != BEACON_TAG_BYTES) return false
        val expected = runCatching {
            Base64.getDecoder().decode(computeRotatingBeaconTag(pairwiseBeaconKey, ephemeralNodeId, ephemeralEcdhPubBytes))
        }.getOrNull() ?: return false
        return MessageDigest.isEqual(candidateBytes, expected)
    }

    fun updateDefaultPassphrase(passphrase: String) {
        val clean = passphrase.trim()
        if (clean.length < 6) return
        synchronized(keyLock) {
            defaultPassphrase = clean
            defaultKey = deriveChannelKey(clean)
        }
    }

    fun rotateIdentity(): Int {
        synchronized(keyLock) {
            previousNodeId = ephemeralNodeId
            previousPeerSharedKeys.clear()
            previousPeerSharedKeys.putAll(peerSharedKeys)
            ephemeralNodeId = generateEphemeralNodeId(secureRandom)
            ecKeyPair = generateEcdhKeyPair()
            peerSharedKeys.clear()
            lastRotationMs = System.currentTimeMillis()
            return ephemeralNodeId
        }
    }

    fun matchesLocalId(nodeId: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (nodeId == ephemeralNodeId) return true
        val prev = previousNodeId ?: return false
        return nodeId == prev && (nowMs - lastRotationMs) <= ROTATION_GRACE_MS
    }

    fun checkAndRotateIfExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        return if (nowMs - lastRotationMs >= ROTATION_INTERVAL_MS) {
            rotateIdentity()
            true
        } else {
            false
        }
    }

    fun msUntilNextRotation(nowMs: Long = System.currentTimeMillis()): Long {
        val elapsed = (nowMs - lastRotationMs).coerceAtLeast(0L)
        return (ROTATION_INTERVAL_MS - elapsed).coerceAtLeast(0L)
    }

    fun getPublicKeyEncoded(): ByteArray = synchronized(keyLock) { ecKeyPair.public.encoded }

    fun registerPeerPublicKey(peerId: Int, encodedPublicKey: ByteArray): Boolean {
        return runCatching {
            val keyFactory = KeyFactory.getInstance("EC")
            val remotePubKey: PublicKey = keyFactory.generatePublic(X509EncodedKeySpec(encodedPublicKey))
            val secret = synchronized(keyLock) {
                val agreement = KeyAgreement.getInstance("ECDH")
                agreement.init(ecKeyPair.private)
                agreement.doPhase(remotePubKey, true)
                val derived = MessageDigest.getInstance("SHA-256")
                    .digest(agreement.generateSecret())
                    .copyOf(AES_KEY_BYTES)
                peerSharedKeys[peerId] = derived
                derived
            }
            secret.isNotEmpty()
        }.getOrDefault(false)
    }

    fun hasSharedKeyForPeer(peerId: Int): Boolean = synchronized(keyLock) { peerSharedKeys.containsKey(peerId) }

    fun encryptWithKey(plaintext: ByteArray, keyBytes: ByteArray, aad: ByteArray? = null): ByteArray =
        encryptAesGcm(plaintext, keyBytes, aad)

    fun decryptWithKey(ciphertextWithNonce: ByteArray, keyBytes: ByteArray, aad: ByteArray? = null): ByteArray? =
        decryptAesGcm(ciphertextWithNonce, keyBytes, aad)

    fun encryptPrivate(peerId: Int, plaintext: ByteArray, aad: ByteArray? = null): Pair<ByteArray, Boolean> {
        val shared = synchronized(keyLock) { peerSharedKeys[peerId] }
        return if (shared != null) {
            encryptAesGcm(plaintext, shared, aad) to true
        } else {
            val fallback = synchronized(keyLock) { defaultKey }
            encryptAesGcm(plaintext, fallback, aad) to false
        }
    }

    fun decryptPrivate(peerId: Int, ciphertextWithNonce: ByteArray, aad: ByteArray? = null): ByteArray? {
        val shared = synchronized(keyLock) { peerSharedKeys[peerId] }
        if (shared != null) {
            decryptAesGcm(ciphertextWithNonce, shared, aad)?.let { return it }
        }
        val prevShared = synchronized(keyLock) {
            if (System.currentTimeMillis() - lastRotationMs <= ROTATION_GRACE_MS) {
                previousPeerSharedKeys[peerId]
            } else {
                null
            }
        }
        if (prevShared != null) {
            decryptAesGcm(ciphertextWithNonce, prevShared, aad)?.let { return it }
        }
        val fallback = synchronized(keyLock) { defaultKey }
        return decryptAesGcm(ciphertextWithNonce, fallback, aad)
    }

    private fun encryptAesGcm(plaintext: ByteArray, keyBytes: ByteArray, aad: ByteArray? = null): ByteArray {
        val nonce = ByteArray(GCM_NONCE_BYTES)
        secureRandom.nextBytes(nonce)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, AES_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, nonce))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(GCM_NONCE_BYTES + ciphertext.size)
            .put(nonce)
            .put(ciphertext)
            .array()
    }

    private fun decryptAesGcm(data: ByteArray, keyBytes: ByteArray, aad: ByteArray? = null): ByteArray? {
        if (data.size <= GCM_NONCE_BYTES + (GCM_TAG_BITS / 8)) return null
        return runCatching {
            val nonce = data.copyOfRange(0, GCM_NONCE_BYTES)
            val ciphertext = data.copyOfRange(GCM_NONCE_BYTES, data.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, AES_ALGORITHM), GCMParameterSpec(GCM_TAG_BITS, nonce))
            if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
            cipher.doFinal(ciphertext)
        }.getOrNull()
    }

    fun keyFingerprintHex(): String = fingerprintForKey(synchronized(keyLock) { defaultKey })
}
