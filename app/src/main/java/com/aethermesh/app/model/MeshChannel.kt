package com.aethermesh.app.model

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.aethermesh.app.crypto.AetherCrypto
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class MeshChannel(
    val channelHash: Short,
    val name: String,
    val passphrase: String,
    val isPublic: Boolean = false
) {
    val keyBytes: ByteArray = AetherCrypto.deriveChannelKey(passphrase)

    val channelHashHex: String
        get() = String.format("%04X", channelHash.toInt() and 0xFFFF)

    val fingerprintHex: String
        get() = AetherCrypto.fingerprintForKey(keyBytes)

    fun displayTitle(): String = if (isPublic) "🌐 $name" else "🔒 $name"

    fun toQrPayload(): String = "aethermesh://ch?n=${Uri.encode(name)}&p=${Uri.encode(passphrase)}&h=$channelHashHex"

    fun toJson(): JSONObject = JSONObject().apply {
        put("h", channelHash.toInt() and 0xFFFF)
        put("name", name)
        put("pass", passphrase)
        put("pub", isPublic)
    }

    companion object {
        fun publicDefault(): MeshChannel = MeshChannel(
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            name = "Público",
            passphrase = AetherCrypto.DEFAULT_PUBLIC_PASSPHRASE,
            isPublic = true
        )

        fun createPrivate(name: String, passphrase: String): MeshChannel {
            val cleanName = name.trim().ifEmpty { "Privado" }.take(20)
            val cleanPass = passphrase.trim()
            return MeshChannel(
                channelHash = AetherCrypto.deriveChannelHash(cleanPass, isPublic = false),
                name = cleanName,
                passphrase = cleanPass,
                isPublic = false
            )
        }

        fun fromQrPayload(raw: String): MeshChannel? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("aethermesh://ch")) return null
            return runCatching {
                val uri = Uri.parse(trimmed)
                val name = uri.getQueryParameter("n")?.trim().orEmpty().ifEmpty { "Canal QR" }
                val pass = uri.getQueryParameter("p")?.trim().orEmpty()
                if (pass.length < 4) return null
                createPrivate(name, pass)
            }.getOrNull()
        }

        fun encodeList(channels: List<MeshChannel>): String {
            val arr = JSONArray()
            channels.filter { !it.isPublic }.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(jsonStr: String?): List<MeshChannel> {
            val list = mutableListOf(publicDefault())
            if (jsonStr.isNullOrBlank()) return list
            runCatching {
                val arr = JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val pass = obj.optString("pass", "")
                    val name = obj.optString("name", "Privado")
                    if (pass.length >= 4) {
                        val ch = createPrivate(name, pass)
                        if (list.none { it.channelHash == ch.channelHash }) list.add(ch)
                    }
                }
            }
            return list
        }
    }
}
