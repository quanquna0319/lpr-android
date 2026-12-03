package com.lpr.fieldconfig.data.net

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Verified VzLPRSDK /login.php credential encoder. */
object VzLoginEncoder {
    private val K0 = byteArrayOf(
        0xE5.toByte(), 0xA4.toByte(), 0xA9.toByte(), 0xE5.toByte(),
        0xA4.toByte(), 0xA9.toByte(), 0, 0,
        0, 0, 0, 0,
        0, 0, 0, 0,
    )
    private val LOGIN_KEY = deriveLoginKey()
    private val base64 = Base64.getEncoder()

    fun encode(username: String, password: String, second: Int, minute: Int): String {
        require(second in 0..59 && minute in 0..59) { "second/minute out of range" }
        val header = ByteBuffer.allocate(8)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(second)
            .putInt(minute)
            .array()
        val plaintext = "$username:$password".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(LOGIN_KEY, "AES"), IvParameterSpec(header + ByteArray(8)))
        val ciphertext = cipher.doFinal(plaintext)

        // java.util.Base64's basic encoder is the JVM equivalent of Base64.NO_WRAP.
        return base64.encodeToString(header + ciphertext)
    }

    fun encode(username: String, password: String): String {
        val now = Calendar.getInstance()
        return encode(username, password, now.get(Calendar.SECOND), now.get(Calendar.MINUTE))
    }

    private fun deriveLoginKey(): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(K0, "AES"))
        return cipher.doFinal(K0)
    }
}
