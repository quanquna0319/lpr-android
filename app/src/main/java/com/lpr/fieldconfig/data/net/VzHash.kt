package com.lpr.fieldconfig.data.net

import java.util.Base64

/** The two 20-byte wire digests produced by the VzLPRSDK HMAC-like wrapper. */
data class Hmac20Result(val outer: ByteArray, val inner: ByteArray)

/**
 * VzLPRSDK custom 20-byte hash and LoginAuth wrapper.
 *
 * This mirrors the verified Python implementation: five-word compression, MD5-style
 * padding with a big-endian 64-bit bit length, and big-endian digest words on the wire.
 */
object VzHash {
    private val IV = intArrayOf(
        0x67452301,
        0xEFCDAB89.toInt(),
        0x98BADCFE.toInt(),
        0x10325476,
        0xC3D2E1F0.toInt(),
    )

    fun hash20(data: ByteArray): ByteArray {
        val bitLength = data.size.toLong() * 8L
        val remainder = (data.size + 1) % 64
        val zeroBytes = if (remainder <= 56) 56 - remainder else 120 - remainder
        val padded = ByteArray(data.size + 1 + zeroBytes + 8)
        data.copyInto(padded)
        padded[data.size] = 0x80.toByte()
        for (index in 0 until 8) {
            padded[padded.size - 8 + index] = (bitLength ushr ((7 - index) * 8)).toByte()
        }

        var state = IV.copyOf()
        for (offset in padded.indices step 64) {
            state = compress(state, padded.copyOfRange(offset, offset + 64))
        }

        val digest = ByteArray(20)
        for (index in state.indices) {
            val word = state[index]
            val offset = index * 4
            digest[offset] = (word ushr 24).toByte()
            digest[offset + 1] = (word ushr 16).toByte()
            digest[offset + 2] = (word ushr 8).toByte()
            digest[offset + 3] = word.toByte()
        }
        return digest
    }

    fun hmac20(key: ByteArray, message: ByteArray): Hmac20Result {
        val normalizedKey = if (key.size > 64) hash20(key) else key
        val keyBlock = ByteArray(64)
        normalizedKey.copyInto(keyBlock)
        val innerPad = ByteArray(64) { index -> (keyBlock[index].toInt() xor 0x36).toByte() }
        val outerPad = ByteArray(64) { index -> (keyBlock[index].toInt() xor 0x5C).toByte() }

        val inner = hash20(innerPad + message)
        val outer = hash20(outerPad + inner)
        return Hmac20Result(outer = outer, inner = inner)
    }

    fun loginAuth(username: String, signature: String): String =
        Base64.getEncoder().encodeToString(
            hmac20(username.toByteArray(Charsets.UTF_8), signature.toByteArray(Charsets.UTF_8)).outer,
        )

    internal fun compress(state: IntArray, block: ByteArray): IntArray {
        require(state.size == 5) { "state must contain five u32 words" }
        require(block.size == 64) { "compression block must be exactly 64 bytes" }

        val h = state.copyOf()
        val words = IntArray(80)
        for (index in 0 until 16) {
            words[index] = readBigEndianWord(block, index * 4)
        }
        for (index in 16 until 80) {
            words[index] = rol(
                words[index - 3] xor words[index - 8] xor words[index - 14] xor words[index - 16],
                1,
            )
        }

        val rounds = IntArray(80)
        fun r(index: Int): Int = if (index >= 0) rounds[index] else h[-index - 1]

        rounds[0] = h[4] + f(h[1], h[2], h[3]) + rol(h[0], 5) + words[0] + 0x5A827999.toInt()
        rounds[1] = h[3] + f(h[0], ror(h[1], 2), h[2]) + rol(rounds[0], 5) + words[1] + 0x5A827999.toInt()
        rounds[2] = h[2] + f(rounds[0], ror(h[0], 2), ror(h[1], 2)) + rol(rounds[1], 5) + words[2] + 0x5A827999.toInt()
        for (index in 3 until 80) {
            rounds[index] = (
                ror(r(index - 5), 2) +
                    roundFunction(index, r(index - 2), ror(r(index - 3), 2), ror(r(index - 4), 2)) +
                    rol(r(index - 1), 5) +
                    words[index] +
                    roundConstant(index)
                )
        }

        return intArrayOf(
            h[0] + rounds[79],
            h[1] + rounds[78],
            h[2] + ror(rounds[77], 2),
            h[3] + ror(rounds[76], 2),
            h[4] + ror(rounds[75], 2),
        )
    }

    private fun roundFunction(round: Int, x: Int, y: Int, z: Int): Int = when (round) {
        in 0 until 20 -> f(x, y, z)
        in 20 until 40 -> x xor y xor z
        in 40 until 60 -> g(x, y, z)
        else -> x xor y xor z
    }

    private fun roundConstant(round: Int): Int = when (round) {
        in 0 until 20 -> 0x5A827999.toInt()
        in 20 until 40 -> 0x6ED9EBA1.toInt()
        in 40 until 60 -> 0x8F1BBCDC.toInt()
        else -> 0xCA62C1D6.toInt()
    }

    private fun f(x: Int, y: Int, z: Int): Int = z xor (x and (y xor z))

    private fun g(x: Int, y: Int, z: Int): Int = (x and y) or (z and (x or y))

    private fun rol(value: Int, count: Int): Int {
        val shift = count and 31
        return if (shift == 0) value else (value shl shift) or (value ushr (32 - shift))
    }

    private fun ror(value: Int, count: Int): Int {
        val shift = count and 31
        return if (shift == 0) value else (value ushr shift) or (value shl (32 - shift))
    }

    private fun readBigEndianWord(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}
