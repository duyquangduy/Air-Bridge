package com.wifitransfer.app

import com.wifitransfer.app.core.protocol.ControlMessage
import com.wifitransfer.app.core.protocol.WftProtocolParser
import com.wifitransfer.app.data.storage.FileStorageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class WftProtocolTest {

    @Test
    fun parseHelloAndOfferControlMessages() {
        val helloRaw = """{"v":1,"type":"HELLO","deviceName":"Galaxy A57","maxChunk":16384,"maxFileBytes":10737418240,"storageMode":"stream"}"""
        val hello = WftProtocolParser.parseControlMessage(helloRaw).getOrThrow() as ControlMessage.Hello
        assertEquals("Galaxy A57", hello.deviceName)
        assertEquals(16384, hello.maxChunk)

        val offerRaw = """{"v":1,"type":"OFFER","id":"file-uuid-1","name":"clip.mp4","size":1048576,"mime":"video/mp4"}"""
        val offer = WftProtocolParser.parseControlMessage(offerRaw).getOrThrow() as ControlMessage.Offer
        assertEquals("clip.mp4", offer.name)
        assertEquals(1048576L, offer.size)
    }

    @Test
    fun rejectPathTraversalAndInvalidFileNames() {
        assertFalse(WftProtocolParser.isValidFileName("../secret.txt"))
        assertFalse(WftProtocolParser.isValidFileName("folder/file.zip"))
        assertFalse(WftProtocolParser.isValidFileName("folder\\file.zip"))
        assertFalse(WftProtocolParser.isValidFileName(".."))
        assertFalse(WftProtocolParser.isValidFileName(""))
        assertTrue(WftProtocolParser.isValidFileName("bao_cao_2026 (1).pdf"))
    }

    @Test
    fun verifyAckMonotonicityAndBounds() {
        assertTrue(WftProtocolParser.isAckMonotonic(0L, 524288L, 1048576L))
        assertFalse(WftProtocolParser.isAckMonotonic(524288L, 262144L, 1048576L))
        assertFalse(WftProtocolParser.isAckMonotonic(524288L, 2000000L, 1048576L))
    }

    @Test
    fun verifyQrPayloadValidationAllowsOnlyHttpsAppsScript() {
        val validQr = """{"v":1,"url":"https://script.google.com/macros/s/AKfycbx123/exec","roomId":"room1","joinSecret":"sec1"}"""
        val parsed = WftProtocolParser.parseQrPayload(validQr)
        assertTrue(parsed.isSuccess)

        val httpQr = """{"v":1,"url":"http://script.google.com/macros/s/AKfycbx123/exec","roomId":"room1","joinSecret":"sec1"}"""
        assertTrue(WftProtocolParser.parseQrPayload(httpQr).isFailure)

        val untrustedHostQr = """{"v":1,"url":"https://evil.example.com/exec","roomId":"room1","joinSecret":"sec1"}"""
        assertTrue(WftProtocolParser.parseQrPayload(untrustedHostQr).isFailure)
    }

    @Test
    fun verifyRollingSha256AndUniqueNameSuffix() {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("hello ".toByteArray())
        digest.update("wft1".toByteArray())
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        assertTrue(WftProtocolParser.isValidSha256Hex(hex))

        val existing = setOf("photo.jpg", "photo (1).jpg")
        val resolved = FileStorageRepository.resolveUniqueName("photo.jpg") { it in existing }
        assertEquals("photo (2).jpg", resolved)
    }
}
