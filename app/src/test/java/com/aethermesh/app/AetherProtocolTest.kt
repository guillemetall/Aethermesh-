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

    @Test
    fun voiceCodec_conditionsSpeechSizesAmrIf1AndFitsBleWindow() {
        // AMR-NB IF1 frame byte sizes by 4-bit FT (0=4.75k -> 13B, 3=6.7k -> 18B, 7=12.2k -> 32B, 8=SID -> 6B)
        assertEquals(13, AudioVoiceCodec.amrIf1FrameSize((0 shl 3).toByte()))
        assertEquals(18, AudioVoiceCodec.amrIf1FrameSize((3 shl 3).toByte()))
        assertEquals(32, AudioVoiceCodec.amrIf1FrameSize((7 shl 3).toByte()))
        assertEquals(6, AudioVoiceCodec.amrIf1FrameSize((8 shl 3).toByte()))

        // Quiet speech + low-frequency DC offset gets stripped and normalized safely
        val quietDcPcm = ShortArray(1600) { i ->
            (1800 + (Math.sin(i * 0.25) * 1800.0)).toInt().toShort()
        }
        val conditioned = AudioVoiceCodec.conditionSpeechPcm(quietDcPcm)
        assertEquals(quietDcPcm.size, conditioned.size)
        assertTrue(conditioned.maxOf { kotlin.math.abs(it.toInt()) } > 8_000)

        val maxEncryptedPayload = FragmentationManager.MAX_TOTAL_FRAGMENTS * FragmentationManager.MAX_FRAGMENT_PAYLOAD_BYTES
        val full45sPcm = ShortArray((AudioVoiceCodec.CAPTURE_SAMPLE_RATE * 4.5).toInt()) { i ->
            ((Math.sin(i * 0.12) * 10_000).toInt()).toShort()
        }
        listOf(RadioBitrateMode.BLE_S8_LR, RadioBitrateMode.BLE_S2_BALANCED, RadioBitrateMode.BLE_1M).forEach { mode ->
            val encoded = AudioVoiceCodec.encodeVoice(full45sPcm, mode)
            assertTrue(encoded.isNotEmpty())
            assertTrue("${mode.name} encoded ${encoded.size} + 36 > $maxEncryptedPayload", encoded.size + 36 <= maxEncryptedPayload)
            val decoded = AudioVoiceCodec.decodeVoiceTo8k(encoded)
            assertEquals(full45sPcm.size, decoded.size)
        }
    }

    @Test
    fun bleChunkAssembler_reassemblesOutOfOrderLegacyChunksWithoutMacDependence() {
        val assemblerTx = com.aethermesh.app.radio.BleChunkAssembler()
        val assemblerRx = com.aethermesh.app.radio.BleChunkAssembler()
        val original = ByteArray(176) { idx -> ((idx * 17) and 0xFF).toByte() }

        val chunks = assemblerTx.fragmentPacket(original, maxChunkPayload = 20)
        assertEquals(9, chunks.size)

        // Feed chunks in reversed/shuffled order (simulating BLE RPA MAC rotation where address changes)
        var assembled: ByteArray? = null
        chunks.reversed().forEachIndexed { idx, chunk ->
            val res = assemblerRx.onChunkReceived(chunk, nowMs = 1_000L + idx * 50L)
            if (idx < chunks.lastIndex) {
                assertNull(res)
            } else {
                assembled = res
            }
        }
        assertNotNull(assembled)
        assertArrayEquals(original, assembled)
    }

    @Test
    fun router_suppressesNonDesignatedUnicastAndPreventsMultiHopNeighborPollution() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val router = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)
            val myId = router.crypto.ephemeralNodeId
            val senderId = 0x11112222
            val dstId = 0x33334444
            val designatedRelayId = 0x55556666

            // Unicast packet relayed at hopCount=1 addressed to another nextHopId -> must suppress & NOT pollute neighborsMap
            val foreignUnicast = AetherPacket(
                type = PacketType.DATA,
                ttl = 6,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                msgId = 777,
                srcId = senderId,
                dstId = dstId,
                nextHopId = designatedRelayId,
                hopCount = 1,
                payload = "enc".toByteArray()
            )
            router.onPacketReceived(foreignUnicast, rssi = -65, transport = com.aethermesh.app.model.TransportType.BLE_S8_LR)

            assertEquals(1, router.telemetry.value.suppressedRelays)
            assertTrue("Multi-hop packet must not add distant srcId to 1-hop neighbors", router.neighbors.value.none { it.nodeId == senderId })
            assertNotEquals(myId, senderId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun router_discoversMultiHopRouteViaRreqAndRrep() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val routerA = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)
            val routerB = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)
            val routerC = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)

            val idA = routerA.crypto.ephemeralNodeId
            val idB = routerB.crypto.ephemeralNodeId
            val idC = routerC.crypto.ephemeralNodeId

            // Register 1-hop adjacency A <-> B <-> C via direct hopCount=0 packets (no Android JSONObject stub)
            fun directLinkPacket(fromId: Int, toId: Int, msgId: Int) = AetherPacket(
                type = PacketType.ACK_SELECTIVE,
                ttl = 1,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                msgId = msgId,
                srcId = fromId,
                dstId = toId,
                nextHopId = toId,
                hopCount = 0
            )
            routerB.onPacketReceived(directLinkPacket(idA, idB, 101), -68, com.aethermesh.app.model.TransportType.BLE_S8_LR)
            routerB.onPacketReceived(directLinkPacket(idC, idB, 102), -70, com.aethermesh.app.model.TransportType.BLE_S8_LR)
            routerA.onPacketReceived(directLinkPacket(idB, idA, 103), -68, com.aethermesh.app.model.TransportType.BLE_S8_LR)
            routerC.onPacketReceived(directLinkPacket(idB, idC, 104), -70, com.aethermesh.app.model.TransportType.BLE_S8_LR)

            // C receives an RREP originated by A and forwarded by B (hopCount=1, payload=idB)
            val rrepFromA = AetherPacket(
                type = PacketType.RREP,
                ttl = 6,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                msgId = 9991,
                srcId = idA,
                dstId = idC,
                nextHopId = idC,
                hopCount = 1,
                payload = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(idB).array()
            )
            routerC.onPacketReceived(rrepFromA, rssi = -70, transport = com.aethermesh.app.model.TransportType.BLE_S8_LR)

            // Both 1-hop B (from direct link) and 2-hop A (via B from RREP) are cached
            assertEquals(2, routerC.telemetry.value.cachedRoutesCount)

            routerC.sendVoiceClip(byteArrayOf(0xAE.toByte(), 1, 2, 3), 1_000L, listOf(0.5f), destinationId = idA)
            val queued = routerC.tokenBucket.pollNextIfTokenAvailable<AetherMeshRouter.OutgoingFrame>()
            assertTrue("Expected directed Unicast frame via discovered nextHop", queued is AetherMeshRouter.OutgoingFrame.Unicast)
            val unicast = queued as AetherMeshRouter.OutgoingFrame.Unicast
            assertEquals(idB, unicast.nextHopId)
            assertEquals(idB, unicast.packet.nextHopId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun bleChunkAssembler_enforcesMaxChunksAndBoundedReassemblyMap() {
        val assembler = com.aethermesh.app.radio.BleChunkAssembler()
        // Reject forged chunk claiming > MAX_CHUNKS (65 > 64)
        val oversizedHeader = byteArrayOf(
            com.aethermesh.app.radio.BleChunkAssembler.FRAG_MAGIC,
            0x00, 0x01,
            0x00, 65.toByte(),
            0x41, 0x42
        )
        assertNull(assembler.onChunkReceived(oversizedHeader, nowMs = 1_000L))

        // Flood > 64 distinct incomplete tags -> oldest evicts, latest tag still reassembles
        for (tag in 1..80) {
            val pkt = byteArrayOf(
                com.aethermesh.app.radio.BleChunkAssembler.FRAG_MAGIC,
                (tag shr 8).toByte(),
                (tag and 0xFF).toByte(),
                0x00,
                0x02,
                0x11, 0x22
            )
            assertNull(assembler.onChunkReceived(pkt, nowMs = 2_000L + tag))
        }
        val completeSecondPart = byteArrayOf(
            com.aethermesh.app.radio.BleChunkAssembler.FRAG_MAGIC,
            0x00, 80.toByte(),
            0x01,
            0x02,
            0x33, 0x44
        )
        val assembled = assembler.onChunkReceived(completeSecondPart, nowMs = 2_100L)
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33, 0x44), assembled)
    }

    @Test
    fun localWebPortal_enforcesSessionTokenAuthAndRotation() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val router = AetherMeshRouter(crypto = AetherCrypto(), scope = scope)
            val portal = com.aethermesh.app.portal.LocalWebPortal(router)
            val initial = portal.sessionToken
            assertEquals(8, initial.length)
            assertTrue(portal.isAuthorizedToken(initial))
            assertTrue(portal.isAuthorizedToken(" ${initial.lowercase()} "))
            assertFalse(portal.isAuthorizedToken(null))
            assertFalse(portal.isAuthorizedToken(""))
            assertFalse(portal.isAuthorizedToken("WRONGPIN"))

            val rotated = portal.rotateSessionToken()
            assertEquals(8, rotated.length)
            assertTrue(portal.isAuthorizedToken(rotated))
            if (rotated != initial) {
                assertFalse(portal.isAuthorizedToken(initial))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun router_sanitizesRemoteAliasesAgainstControlCharsAndLength() {
        val clean = AetherMeshRouter.sanitizeRemoteAlias("  Norte\n\r\tAlpha_VeryLongSuffixBeyond24  ", 0x1234ABCD)
        assertFalse(clean.contains("\n"))
        assertFalse(clean.contains("\r"))
        assertFalse(clean.contains("\t"))
        assertEquals(24, clean.length)
        assertTrue(clean.startsWith("Norte Alpha_"))

        val fallback = AetherMeshRouter.sanitizeRemoteAlias("\n\t  \r", 0x1234ABCD)
        assertEquals("Peer-1234", fallback)
    }

    @Test
    fun errorLogStore_redactsSecretsAndStripsControlCharacters() {
        val raw = "Failed auth\npassphrase=SuperSecret123 token:ABCD9876 key=HexKey\tbearer=tok1"
        val sanitized = com.aethermesh.app.util.ErrorLogStore.sanitize(raw, 260)
        assertFalse(sanitized.contains("SuperSecret123"))
        assertFalse(sanitized.contains("ABCD9876"))
        assertFalse(sanitized.contains("HexKey"))
        assertFalse(sanitized.contains("tok1"))
        assertFalse(sanitized.contains("\n"))
        assertFalse(sanitized.contains("\t"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Test
    fun powerAndRomHelper_validatesStrictHttpsExternalLinks() {
        assertTrue(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("https://ko-fi.com/aethermesh"))
        assertTrue(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("https://github.com/org/AetherMesh/releases/latest"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("http://ko-fi.com/aethermesh"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("javascript:alert(1)"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("intent://scan/#Intent;end"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl("https://localhost"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isValidHttpsUrl(""))
    }

    @Test
    fun powerAndRomHelper_resolvesGitHubReleasesApiAndComparesVersions() {
        assertEquals(
            "https://api.github.com/repos/guillemetall/Aethermesh-/releases/latest",
            com.aethermesh.app.util.PowerAndRomHelper.githubLatestReleaseApiUrl("https://github.com/guillemetall/Aethermesh-/releases")
        )
        assertEquals(
            "https://api.github.com/repos/guillemetall/Aethermesh-/releases/latest",
            com.aethermesh.app.util.PowerAndRomHelper.githubLatestReleaseApiUrl("https://github.com/guillemetall/Aethermesh-")
        )
        assertNull(
            com.aethermesh.app.util.PowerAndRomHelper.githubLatestReleaseApiUrl("https://example.com/guillemetall/Aethermesh-")
        )

        assertTrue(com.aethermesh.app.util.PowerAndRomHelper.isRemoteVersionNewer("v1.1.0", "1.0"))
        assertTrue(com.aethermesh.app.util.PowerAndRomHelper.isRemoteVersionNewer("1.0.1", "1.0"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isRemoteVersionNewer("v1.0", "1.0"))
        assertFalse(com.aethermesh.app.util.PowerAndRomHelper.isRemoteVersionNewer("v0.9.5", "1.0"))
    }

    @Test
    fun crypto_signsVerifiesAndRotatesPairwiseBeaconTags() {
        val alice = AetherCrypto()
        val bob = AetherCrypto()

        // QR contact URI round-trip & fingerprint consistency
        val qrPayload = alice.toContactQrPayload("Alice")
        assertTrue(qrPayload.startsWith("aether://contact?"))
        val parsed = AetherCrypto.parseContactQrPayload(qrPayload)
        assertNotNull(parsed)
        assertEquals("Alice", parsed!!.alias)
        assertEquals(alice.identityPublicKeyB64(), parsed.publicKeyB64)
        assertEquals(alice.identityFingerprint(), parsed.fingerprint)

        // Export & restore preserves persistent ECDSA identity across restarts
        val exported = alice.exportIdentityKeyPairEncoded()
        val aliceRestored = AetherCrypto(persistedIdentityEncoded = exported)
        assertEquals(alice.identityPublicKeyB64(), aliceRestored.identityPublicKeyB64())
        assertEquals(alice.identityFingerprint(), aliceRestored.identityFingerprint())

        // ECDSA signature verification & tamper rejection
        val authBytes = AetherCrypto.buildCanonicalAuthBytes(
            PacketType.DATA.code,
            AetherCrypto.PUBLIC_CHANNEL_HASH,
            1001,
            alice.ephemeralNodeId,
            bob.ephemeralNodeId,
            "Punto de encuentro Norte"
        )
        val sig = alice.signIdentityPayload(authBytes)
        assertTrue(AetherCrypto.verifyIdentitySignature(alice.identityPublicKeyB64(), authBytes, sig))

        val tamperedAuthBytes = AetherCrypto.buildCanonicalAuthBytes(
            PacketType.DATA.code,
            AetherCrypto.PUBLIC_CHANNEL_HASH,
            1001,
            alice.ephemeralNodeId,
            bob.ephemeralNodeId,
            "Punto de encuentro Sur"
        )
        assertFalse(AetherCrypto.verifyIdentitySignature(alice.identityPublicKeyB64(), tamperedAuthBytes, sig))
        assertFalse(AetherCrypto.verifyIdentitySignature(bob.identityPublicKeyB64(), authBytes, sig))

        // Pairwise rotating beacon HMAC tag must verify before and after ephemeral ID rotation
        val pairAlice = alice.computePairwiseBeaconKey(bob.identityPublicKeyB64())!!
        val pairBob = bob.computePairwiseBeaconKey(alice.identityPublicKeyB64())!!
        assertArrayEquals(pairAlice, pairBob)

        val tagBefore = alice.computeRotatingBeaconTag(pairAlice, alice.ephemeralNodeId, alice.getPublicKeyEncoded())
        assertTrue(bob.verifyRotatingBeaconTag(pairBob, alice.ephemeralNodeId, alice.getPublicKeyEncoded(), tagBefore))

        val oldId = alice.ephemeralNodeId
        val oldEcdh = alice.getPublicKeyEncoded()
        alice.rotateIdentity()
        val tagAfter = alice.computeRotatingBeaconTag(pairAlice, alice.ephemeralNodeId, alice.getPublicKeyEncoded())
        assertNotEquals(tagBefore, tagAfter)
        assertTrue(bob.verifyRotatingBeaconTag(pairBob, alice.ephemeralNodeId, alice.getPublicKeyEncoded(), tagAfter))
        assertFalse(bob.verifyRotatingBeaconTag(pairBob, alice.ephemeralNodeId, alice.getPublicKeyEncoded(), tagBefore))
        assertFalse(bob.verifyRotatingBeaconTag(pairBob, oldId, oldEcdh, tagAfter))
    }
}

