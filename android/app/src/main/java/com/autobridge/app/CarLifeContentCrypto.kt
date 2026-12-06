package com.autobridge.app

import java.security.KeyFactory
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Optional legacy CarLife content encryption. Protocol reference: docs/carlife-protocol.md §8.
 * Interoperability reference: FT (https://github.com/OneAboveAll1964/ft-app),
 * CarLifeCrypto.kt (Apache-2.0), and DroidCar (GPL-3.0). Independently implemented here.
 * This is not modern authenticated encryption; use only when the HU explicitly requests it.
 * No phone identity/private key is imported or changed by this component.
 */
internal class CarLifeContentCrypto {
    enum class State { CLEAR, WAIT_RSA, WAIT_ACK, ACTIVE, CLOSED }

    @Volatile var state = State.CLEAR
        private set
    private var key: ByteArray? = null
    val pending: Boolean get() = state == State.WAIT_RSA || state == State.WAIT_ACK
    val active: Boolean get() = state == State.ACTIVE

    @Synchronized fun begin(): Boolean {
        if (state != State.CLEAR) return false
        state = State.WAIT_RSA
        return true
    }

    @Synchronized fun prepareKey(publicKey: String): String {
        check(state == State.WAIT_RSA)
        require(publicKey.length in 1..8192)
        val der = Base64.getDecoder().decode(publicKey.filterNot { it.isWhitespace() })
        val rsa = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der)) as RSAPublicKey
        require(rsa.modulus.bitLength() in 2048..4096)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val random = SecureRandom()
        val fresh = ByteArray(16) { alphabet[random.nextInt(alphabet.length)].code.toByte() }
        try {
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, rsa)
            val wrapped = Base64.getEncoder().encodeToString(cipher.doFinal(fresh))
            key = fresh.copyOf()
            state = State.WAIT_ACK
            return wrapped
        } finally {
            fresh.fill(0)
        }
    }

    @Synchronized fun acknowledge(): Boolean {
        if (state != State.WAIT_ACK || key == null) return false
        state = State.ACTIVE
        return true
    }

    @Synchronized fun close() {
        key?.fill(0)
        key = null
        state = State.CLOSED
    }

    private fun cipher(mode: Int): Cipher {
        val material = checkNotNull(key)
        return Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
            init(mode, SecretKeySpec(material, "AES"))
        }
    }

    /** Preserve clear headers and empty bodies, but encode the ciphertext length. */
    @Synchronized fun protect(channel: Int, inner: ByteArray): ByteArray {
        check(state != State.CLOSED)
        if (!active) return inner
        val command = Ch.isCmdStyle(channel)
        val header = if (command) 8 else 12
        require(inner.size >= header)
        val length = if (command) Wire.u16(inner, 0) else Wire.u32(inner, 0)
        require(length == inner.size - header)
        if (length == 0) return inner
        val body = cipher(Cipher.ENCRYPT_MODE).doFinal(inner, header, length)
        require(!command || body.size <= 0xffff)
        return ByteArray(header + body.size).also { out ->
            inner.copyInto(out, 0, 0, header)
            body.copyInto(out, header)
            if (command) Wire.putU16(out, 0, body.size) else Wire.putU32(out, 0, body.size)
        }
    }

    /** HU enables its cipher before acknowledging. No plaintext fallback after key submission. */
    @Synchronized fun unprotect(body: ByteArray): ByteArray {
        check(state != State.CLOSED)
        if (body.isEmpty() || (state != State.WAIT_ACK && !active)) return body
        return cipher(Cipher.DECRYPT_MODE).doFinal(body)
    }
}
