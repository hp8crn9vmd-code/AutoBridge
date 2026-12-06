package com.autobridge.app

import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class CarLifeContentCryptoTest {
    @Test fun clearModePreservesWireAndRejectsUnsolicitedAck() {
        val crypto = CarLifeContentCrypto()
        val packet = Wire.cmdInner(Msg.MD_FEATURE_CONFIG_REQUEST, byteArrayOf(1, 2))
        assertSame(packet, crypto.protect(Ch.CMD, packet))
        assertFalse(crypto.acknowledge())
        assertEquals(CarLifeContentCrypto.State.CLEAR, crypto.state)
    }

    @Test fun exchangeAndAllChannelBodies() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val crypto = CarLifeContentCrypto()
        assertTrue(crypto.begin())
        assertFalse(crypto.begin())
        assertFalse(crypto.acknowledge())
        val wrapped = crypto.prepareKey(Base64.getEncoder().encodeToString(pair.public.encoded))
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.DECRYPT_MODE, pair.private)
        }
        val key = rsa.doFinal(Base64.getDecoder().decode(wrapped))
        assertEquals(16, key.size)
        assertTrue(crypto.acknowledge())
        assertFalse(crypto.acknowledge())
        val body = ByteArray(33) { it.toByte() }
        for (channel in 1..6) {
            val cmd = Ch.isCmdStyle(channel)
            val header = if (cmd) 8 else 12
            val packet = if (cmd) Wire.cmdInner(123, body) else Wire.dataInner(123, 456, body)
            val encrypted = crypto.protect(channel, packet)
            val length = if (cmd) Wire.u16(encrypted, 0) else Wire.u32(encrypted, 0)
            assertEquals(48, length)
            assertEquals(123, Wire.u32(encrypted, header - 4))
            if (!cmd) assertEquals(456, Wire.u32(encrypted, 4))
            val decrypt = Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
            }
            val ciphertext = encrypted.copyOfRange(header, encrypted.size)
            assertArrayEquals(body, decrypt.doFinal(ciphertext))
            assertArrayEquals(body, crypto.unprotect(ciphertext))
        }
        val empty = Wire.cmdInner(Msg.MD_ENCRYPT_READY, null)
        assertSame(empty, crypto.protect(Ch.CMD, empty))
        crypto.close()
        assertEquals(CarLifeContentCrypto.State.CLOSED, crypto.state)
        key.fill(0)
    }

    @Test fun malformedPublicKeyAndCiphertextDoNotFallback() {
        val crypto = CarLifeContentCrypto()
        crypto.begin()
        assertThrows(Exception::class.java) { crypto.prepareKey("not-a-key") }
        assertFalse(crypto.active)
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        crypto.prepareKey(Base64.getEncoder().encodeToString(pair.public.encoded))
        assertTrue(crypto.acknowledge())
        assertThrows(Exception::class.java) { crypto.unprotect(byteArrayOf(1, 2, 3)) }
        crypto.close()
        assertThrows(IllegalStateException::class.java) { crypto.protect(Ch.CMD, Wire.cmdInner(1, null)) }
    }
}
