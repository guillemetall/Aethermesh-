package com.aethermesh.app

import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.IdentityTrustStatus
import com.aethermesh.app.model.PacketType
import com.aethermesh.app.model.TransportType
import com.aethermesh.app.routing.AetherMeshRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AetherIdentityVerificationTest {

    @Test
    fun router_verifiesTrustedContactAcrossRotationAndFlagsAliasSpoofer() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val alice = AetherMeshRouter(crypto = AetherCrypto(), scope = scope, initialAlias = "Alice")
            val bob = AetherMeshRouter(crypto = AetherCrypto(), scope = scope, initialAlias = "Bob")
            val charlie = AetherMeshRouter(crypto = AetherCrypto(), scope = scope, initialAlias = "Alice") // Spoofer claiming "Alice"

            // Exchange Contact QRs offline
            val aliceParsed = AetherCrypto.parseContactQrPayload(alice.crypto.toContactQrPayload("Alice"))!!
            val bobParsed = AetherCrypto.parseContactQrPayload(bob.crypto.toContactQrPayload("Bob"))!!
            assertNotNull(bob.verifyOrTrustContact(aliceParsed.alias, aliceParsed.publicKeyB64, isQrVerified = true))
            assertNotNull(alice.verifyOrTrustContact(bobParsed.alias, bobParsed.publicKeyB64, isQrVerified = true))

            // 1. Alice sends BEACON -> Bob must verify rotating HMAC ctag & mark Alice VERIFIED
            val aliceBeacon1 = alice.buildBeaconPacket()
            bob.onPacketReceived(aliceBeacon1, rssi = -62, transport = TransportType.BLE_S8_LR)
            val bobSeesAlice1 = bob.neighbors.value.firstOrNull { it.nodeId == alice.crypto.ephemeralNodeId }
            assertNotNull(bobSeesAlice1)
            assertEquals(IdentityTrustStatus.VERIFIED, bobSeesAlice1!!.trustStatus)
            assertEquals(alice.crypto.identityFingerprint(), bobSeesAlice1.identityFingerprint)

            // 2. Alice rotates ephemeral nodeId & ECDH key -> Bob STILL verifies new beacon as VERIFIED
            alice.rotateIdentityNow()
            val aliceBeacon2 = alice.buildBeaconPacket()
            bob.onPacketReceived(aliceBeacon2, rssi = -60, transport = TransportType.BLE_S8_LR)
            val bobSeesAlice2 = bob.neighbors.value.firstOrNull { it.nodeId == alice.crypto.ephemeralNodeId }
            assertNotNull(bobSeesAlice2)
            assertEquals(IdentityTrustStatus.VERIFIED, bobSeesAlice2!!.trustStatus)

            // Also send Bob's beacon to Alice so Alice has Bob's ECDH key
            alice.onPacketReceived(bob.buildBeaconPacket(), rssi = -60, transport = TransportType.BLE_S8_LR)

            // 3. Alice sends ECDH 1-to-1 DM to Bob -> Bob sees VERIFIED incoming message
            val outgoingPackets = mutableListOf<AetherPacket>()
            val collectorJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                alice.outgoingFrames.collect { frame ->
                    val pkt = when (frame) {
                        is AetherMeshRouter.OutgoingFrame.Broadcast -> frame.packet
                        is AetherMeshRouter.OutgoingFrame.Unicast -> frame.packet
                    }
                    outgoingPackets.add(pkt)
                }
            }
            assertTrue(alice.sendTextMessage("Hola Bob, sigo siendo Alice", destinationId = bob.crypto.ephemeralNodeId, channelHash = null))
            collectorJob.cancel()

            val dmPackets = outgoingPackets.filter { it.type == PacketType.DATA }
            assertTrue("Expected at least 1 DATA fragment for signed DM", dmPackets.isNotEmpty())
            dmPackets.forEach { pkt ->
                bob.onPacketReceived(pkt, rssi = -58, transport = TransportType.BLE_S8_LR)
            }

            val receivedDm = bob.messages.value.lastOrNull { !it.isOutgoing && it.senderId == alice.crypto.ephemeralNodeId }
            assertNotNull(receivedDm)
            assertEquals(IdentityTrustStatus.VERIFIED, receivedDm!!.trustStatus)
            assertEquals("Hola Bob, sigo siendo Alice", receivedDm.text)

            // 4. Spoofer Charlie broadcasts BEACON claiming alias="Alice" -> Bob must flag SPOOF_WARNING
            val charlieBeacon = charlie.buildBeaconPacket()
            bob.onPacketReceived(charlieBeacon, rssi = -70, transport = TransportType.BLE_S8_LR)
            val bobSeesCharlie = bob.neighbors.value.firstOrNull { it.nodeId == charlie.crypto.ephemeralNodeId }
            assertNotNull(bobSeesCharlie)
            assertEquals(IdentityTrustStatus.SPOOF_WARNING, bobSeesCharlie!!.trustStatus)

            // 5. Spoofer Charlie sends Public channel DATA claiming alias="Alice" -> Bob flags message SPOOF_WARNING
            val charlieOut = mutableListOf<AetherPacket>()
            val charlieJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                charlie.outgoingFrames.collect { frame ->
                    val pkt = when (frame) {
                        is AetherMeshRouter.OutgoingFrame.Broadcast -> frame.packet
                        is AetherMeshRouter.OutgoingFrame.Unicast -> frame.packet
                    }
                    charlieOut.add(pkt)
                }
            }
            assertTrue(charlie.sendTextMessage("Soy Alice falsa", destinationId = AetherPacket.BROADCAST_ID, channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH))
            charlieJob.cancel()

            val spoofPublicPkts = charlieOut.filter { it.type == PacketType.DATA }
            assertTrue(spoofPublicPkts.isNotEmpty())
            spoofPublicPkts.forEach { pkt ->
                bob.onPacketReceived(pkt, rssi = -70, transport = TransportType.BLE_S8_LR)
            }
            val spoofMsg = bob.messages.value.lastOrNull { !it.isOutgoing && it.senderId == charlie.crypto.ephemeralNodeId }
            assertNotNull(spoofMsg)
            assertEquals(IdentityTrustStatus.SPOOF_WARNING, spoofMsg!!.trustStatus)

            // 6. Forged DM with tampered "idsig" inside private payload must be dropped by Bob
            val forgedJson = JSONObject().apply {
                put("alias", "Alice")
                put("txt", "Mensaje falsificado")
                put("idpk", alice.crypto.identityPublicKeyB64())
                put("idsig", "AAAA_INVALID_SIGNATURE_BBBB")
            }.toString().toByteArray(Charsets.UTF_8)
            val forgedMsgId = 0x76543210
            val aad = AetherPacket.buildImmutableAad(
                PacketType.DATA,
                AetherCrypto.PUBLIC_CHANNEL_HASH,
                forgedMsgId,
                charlie.crypto.ephemeralNodeId,
                bob.crypto.ephemeralNodeId
            )
            val (encForged, _) = charlie.crypto.encryptPrivate(bob.crypto.ephemeralNodeId, forgedJson, aad)
            val forgedPacket = AetherPacket(
                type = PacketType.DATA,
                ttl = AetherPacket.DEFAULT_TTL,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                msgId = forgedMsgId,
                srcId = charlie.crypto.ephemeralNodeId,
                dstId = bob.crypto.ephemeralNodeId,
                nextHopId = bob.crypto.ephemeralNodeId,
                batteryPct = 90,
                hopCount = 0,
                flags = (AetherPacket.FLAG_ENCRYPTED or AetherPacket.FLAG_ECDH_PRIVATE).toByte(),
                payload = ByteBuffer.wrap(encForged).array()
            )
            val msgCountBefore = bob.messages.value.size
            bob.onPacketReceived(forgedPacket, rssi = -70, transport = TransportType.BLE_S8_LR)
            assertEquals("Forged ECDSA signature must be dropped", msgCountBefore, bob.messages.value.size)
        } finally {
            scope.cancel()
        }
    }
}
