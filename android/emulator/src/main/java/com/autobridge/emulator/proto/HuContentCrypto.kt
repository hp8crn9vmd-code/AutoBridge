package com.autobridge.emulator.proto

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Independent lab receiver implementation of docs/carlife-protocol.md §8. No production credentials. */
internal class HuContentCrypto {
    private var rsa: KeyPair? = null
    private var key: ByteArray? = null
    val hasKey: Boolean get() = key != null

    fun publicKey(): String {
        check(!hasKey)
        val pair = rsa ?: KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().also { rsa = it }
        return Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    fun accept(wrapped: String) {
        check(!hasKey)
        require(wrapped.length in 1..1024)
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.DECRYPT_MODE, checkNotNull(rsa).private)
        val clear = c.doFinal(Base64.getDecoder().decode(wrapped))
        try {
            require(clear.size == 16 && clear.all { it.toInt() in 48..57 || it.toInt() in 65..90 || it.toInt() in 97..122 })
            key = clear.copyOf()
            rsa = null
        } finally { clear.fill(0) }
    }

    fun encrypt(body: ByteArray): ByteArray = transform(Cipher.ENCRYPT_MODE, body)
    fun decrypt(body: ByteArray): ByteArray = transform(Cipher.DECRYPT_MODE, body)

    private fun transform(mode: Int, body: ByteArray): ByteArray {
        if (body.isEmpty()) return body
        val c = Cipher.getInstance("AES/ECB/PKCS5Padding")
        c.init(mode, SecretKeySpec(checkNotNull(key), "AES"))
        return c.doFinal(body)
    }

    fun close() {
        key?.fill(0)
        key = null
        rsa = null
    }
}
