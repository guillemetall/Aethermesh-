package com.aethermesh.app

import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.media.AudioVoiceCodec
import com.aethermesh.app.media.ImageCompressionConfig
import com.aethermesh.app.media.ImagePreset
import com.aethermesh.app.media.MediaCompressor
import com.aethermesh.app.media.RadioBitrateMode
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.model.NeighborNode
import com.aethermesh.app.model.PacketType
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.routing.AetherMeshRouter
import com.aethermesh.app.routing.FragmentationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherProtocolTest {

    @Test
    fun packetHeader_isExactly26BytesAndValidatesChecksum() {
        val payload = "Hola AetherMesh".toByteArray(Charsets.UTF_8)
        val packet = AetherPacket(
            type = PacketType.DATA,
            ttl = 7,
            channelHash = 0x4A2B,
            msgId = 0x12345678,
            srcId = 0x01020304,
            dstId = 0x05060708,
            nextHopId = 0x090A0B0C,
            fragIndex = 1,
            totalFrags = 3,
            batteryPct = 82,
            hopCount = 2,
            flags = (AetherPacket.FLAG_ENCRYPTED or AetherPacket.FLAG_CHANNEL_SCOPED).toByte(),
            payload = payload
        )

        val encoded = packet.toByteArray()
        assertEquals(26 + payload.size, encoded.size)

        val decoded = AetherPacket.fromByteArray(encoded)
        assertNotNull(decoded)
        assertEquals(packet.type, decoded!!.type)
        assertEquals(packet.channelHash, decoded.channelHash)
        assertEquals(packet.msgId, decoded.msgId)
        assertEquals(packet.srcId, decoded.srcId)
        assertEquals(packet.dstId, decoded.dstId)
        assertEquals(packet.batteryPct, decoded.batteryPct)
        assertEquals(packet.hopCount, decoded.hopCount)
        assertArrayEquals(payload, decoded.payload)

        // Corrupt 1 byte in header -> checksum must reject
        val corrupted = encoded.copyOf()
        corrupted[4] = (corrupted[4].toInt() xor 0xFF).toByte()
        assertNull(AetherPacket.fromByteArray(corrupted))
    }

    @Test
    fun meshFragmentFitsSingleBleExtendedAdvertisement() {
        assertTrue(
            "Fragment + 26B header must fit inside 180B BLE Extended chunk to avoid double fragmentation",
            FragmentationManager.MAX_FRAGMENT_PAYLOAD_BYTES + AetherPacket.HEADER_SIZE <= 180
        )
    }

    @Test
    fun crypto_derivesChannelHashEncryptsAndKeepsRotationGraceWindow() {
        assertEquals(0x0000.toShort(), AetherCrypto.deriveChannelHash("any", isPublic = true))
        val h1 = AetherCrypto.deriveChannelHash("Rescate-Norte-2026", isPublic = false)
        val h2 = AetherCrypto.deriveChannelHash("Rescate-Norte-2026", isPublic = false)
        assertEquals(h1, h2)
        assertNotEquals(0x0000.toShort(), h1)

        val crypto = AetherCrypto("Secret-Key-1234")
        val key = AetherCrypto.deriveChannelKey("Rescate-Norte-2026")
        val plain = "Coordenadas seguras".toByteArray(Charsets.UTF_8)
        val enc = crypto.encryptWithKey(plain, key)
        val dec = crypto.decryptWithKey(enc, key)
        assertArrayEquals(plain, dec)

        val oldId = crypto.ephemeralNodeId
        val newId = crypto.rotateIdentity()
        assertNotEquals(oldId, newId)
        assertTrue(crypto.matchesLocalId(newId))
        assertTrue(crypto.matchesLocalId(oldId)) // grace window active right after rotation
    }

    @Test
    fun relayMode_respectsAutoLowBatteryThreshold() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val router = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)
            router.setRelayMode(RelayMode.AUTO)
            router.batteryPercent = 50
            assertTrue(router.isBridgeRelayEnabled)
            assertFalse(router.isBridgePausedLowBattery)

            router.batteryPercent = 18
            assertFalse(router.isBridgeRelayEnabled)
            assertTrue(router.isBridgePausedLowBattery)

            router.setRelayMode(RelayMode.ALWAYS_ON)
            assertTrue(router.isBridgeRelayEnabled)
            assertFalse(router.isBridgePausedLowBattery)

            router.batteryPercent = 100
            router.setRelayMode(RelayMode.SOS_ONLY)
            assertFalse(router.isBridgeRelayEnabled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun neighborCompositeScoreAndFastTransportThreshold() {
        val strong = NeighborNode(nodeId = 1, alias = "Alpha", rssi = -60, pdr = 0.96f, hopCount = 1, batteryPercent = 90)
        val weak = NeighborNode(nodeId = 2, alias = "Far", rssi = -98, pdr = 0.45f, hopCount = 4, batteryPercent = 20)
        assertTrue(strong.compositeScore() > weak.compositeScore())
        assertTrue(strong.canUseFastTransport())
        assertFalse(weak.canUseFastTransport())
    }

    @Test
    fun adaptiveAdpcmEncodesAndDecodesBothBleAndWifiProfiles() {
        val pcm8k = ShortArray(800) { i -> ((Math.sin(i * 0.15) * 12000).toInt()).toShort() }
        val bleEncoded = AudioVoiceCodec.encodeAdpcm(pcm8k, AudioVoiceCodec.DECIMATE_FACTOR)
        val wifiEncoded = AudioVoiceCodec.encodeAdpcm(pcm8k, AudioVoiceCodec.DECIMATE_FACTOR_WIFI)

        assertTrue(bleEncoded.size < wifiEncoded.size)
        assertEquals(800, AudioVoiceCodec.decodeAdpcmTo8k(bleEncoded).size)
        assertEquals(800, AudioVoiceCodec.decodeAdpcmTo8k(wifiEncoded).size)
    }

    @Test
    fun imageCompressionConfig_respectsBleFragmentCeiling() {
        val eco = ImageCompressionConfig.fromPreset(ImagePreset.ECO, useColor = false)
        val maxColor = ImageCompressionConfig.fromPreset(ImagePreset.MAX, useColor = true)
        val overLimit = ImageCompressionConfig(useColor = true, maxBytes = 20_000)

        assertFalse(eco.useColor)
        assertTrue(maxColor.useColor)
        assertEquals(MediaCompressor.MAX_SAFE_MESH_IMAGE_BYTES, overLimit.safeMaxBytes)
        assertTrue(overLimit.estimatedFragments() <= FragmentationManager.MAX_TOTAL_FRAGMENTS)
        assertTrue(eco.estimatedFragments() < maxColor.estimatedFragments())
    }

    @Test
    fun gcmAad_rejectsTamperedHeaderAndSurvivesRelayHops() {
        val crypto = AetherCrypto("Vault-Key-999")
        val key = AetherCrypto.deriveChannelKey("Ops-Alpha")
        val original = AetherPacket(
            type = PacketType.DATA,
            ttl = 7,
            channelHash = 0x1234,
            msgId = 42,
            srcId = 1001,
            dstId = 2002,
            nextHopId = 3003,
            payload = ByteArray(0)
        )
        val plain = "Mensaje autenticado".toByteArray(Charsets.UTF_8)
        val enc = crypto.encryptWithKey(plain, key, original.immutableAad())

        // Relay modifies mutable routing fields (ttl, hopCount, nextHopId) -> AAD stays valid
        val relayed = original.copyForRelay(newNextHopId = 4004)
        assertArrayEquals(plain, crypto.decryptWithKey(enc, key, relayed.immutableAad()))

        // Attacker spoofs srcId -> GCM AAD must reject decryption
        val spoofedSrc = relayed.copy(srcId = 9999)
        assertNull(crypto.decryptWithKey(enc, key, spoofedSrc.immutableAad()))

        // Attacker spoofs channelHash -> GCM AAD must reject decryption
        val spoofedCh = relayed.copy(channelHash = 0x5678)
        assertNull(crypto.decryptWithKey(enc, key, spoofedCh.immutableAad()))
    }

    @Test
    fun radioBitrateModes_fitStrictlyInsideBleSelectiveAckWindow() {
        val maxEncryptedPayload = FragmentationManager.MAX_TOTAL_FRAGMENTS * FragmentationManager.MAX_FRAGMENT_PAYLOAD_BYTES
        val full45sPcm = ShortArray((AudioVoiceCodec.CAPTURE_SAMPLE_RATE * 4.5).toInt()) { i ->
            ((Math.sin(i * 0.12) * 14000).toInt()).toShort()
        }

        // S8 (800 B/s) & S2 (1,000 B/s) & 1M (1,000 B/s) must never exceed 4,800 B with 8B envelope + 28B GCM
        listOf(RadioBitrateMode.BLE_S8_LR, RadioBitrateMode.BLE_S2_BALANCED, RadioBitrateMode.BLE_1M).forEach { mode ->
            val encodedVoice = AudioVoiceCodec.encodeAdpcm(full45sPcm, mode.voiceDecimate)
            val totalVoiceOnWire = encodedVoice.size + 8 + 28
            assertTrue("${mode.name} voice $totalVoiceOnWire > $maxEncryptedPayload", totalVoiceOnWire <= maxEncryptedPayload)
            assertEquals(full45sPcm.size, AudioVoiceCodec.decodeAdpcmTo8k(encodedVoice).size)

            val cappedImg = mode.effectiveImageConfig(ImageCompressionConfig.fromPreset(ImagePreset.MAX, useColor = true))
            assertTrue(cappedImg.safeMaxBytes + 28 <= maxEncryptedPayload)
            assertTrue(cappedImg.estimatedFragments() <= FragmentationManager.MAX_TOTAL_FRAGMENTS)
        }

        // Verify tier resolution logic
        assertEquals(RadioBitrateMode.BLE_S8_LR, RadioBitrateMode.resolve(BlePhyMode.CODED_S8_LR, peerRssi = -92, wifiDirectConnected = false))
        assertEquals(RadioBitrateMode.BLE_S2_BALANCED, RadioBitrateMode.resolve(BlePhyMode.CODED_S8_LR, peerRssi = -72, wifiDirectConnected = false))
        assertEquals(RadioBitrateMode.BLE_1M, RadioBitrateMode.resolve(BlePhyMode.LEGACY_1M, peerRssi = -70, wifiDirectConnected = false))
        assertEquals(RadioBitrateMode.WIFI_FAST, RadioBitrateMode.resolve(BlePhyMode.CODED_S8_LR, peerRssi = -60, wifiDirectConnected = true))
    }
}
