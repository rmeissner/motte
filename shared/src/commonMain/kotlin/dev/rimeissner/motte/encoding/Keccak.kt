package dev.rimeissner.motte.encoding

/**
 * Keccak-f[1600] and its two sponges (rate 136 bytes) in plain Kotlin, using only the common standard library, so it
 * works on every target (iOS included). It is a port of `keccak_f` / `sponge` in the reference `evm/sphincs.py` of
 * ethereum/lean-sphincs: the round constants and the rho/pi cycle are generated the same way.
 *
 * Keccak-256 is the variant used by Ethereum (padding byte `0x01`, not the `0x06` of SHA3-256).
 */
object Keccak {
    private const val RATE = 136
    private const val RATE_LANES = RATE / 8
    private val rc = LongArray(24)

    /** Rho and pi together: lane i moves to `piTo[i]`, rotated left by `rot[i]`. */
    private val piTo = IntArray(25)
    private val rot = IntArray(25)

    init {
        // Generated as in sphincs.py `tables()`: the round constants and the rho/pi cycle starting at lane 1.
        var r = 1
        var x = 1
        var y = 0
        var from = 1
        for (t in 0 until 24) {
            var c = 0L
            for (j in 0 until 7) {
                r = ((r shl 1) xor ((r shr 7) * 0x71)) % 256
                if (r and 2 != 0) c = c xor (1L shl ((1 shl j) - 1))
            }
            rc[t] = c
            val nextY = (2 * x + 3 * y) % 5
            x = y
            y = nextY
            piTo[from] = x + 5 * y
            rot[from] = (t + 1) * (t + 2) / 2 % 64
            from = x + 5 * y
        }
    }

    /** The permutation, on 25 lanes: lane (x, y) is `s[x + 5 y]`; `b` is scratch space of 25 lanes. */
    private fun keccakF(
        s: LongArray,
        b: LongArray,
    ) {
        for (round in 0 until 24) {
            val c0 = s[0] xor s[5] xor s[10] xor s[15] xor s[20] // theta
            val c1 = s[1] xor s[6] xor s[11] xor s[16] xor s[21]
            val c2 = s[2] xor s[7] xor s[12] xor s[17] xor s[22]
            val c3 = s[3] xor s[8] xor s[13] xor s[18] xor s[23]
            val c4 = s[4] xor s[9] xor s[14] xor s[19] xor s[24]
            val d0 = c4 xor c1.rotateLeft(1)
            val d1 = c0 xor c2.rotateLeft(1)
            val d2 = c1 xor c3.rotateLeft(1)
            val d3 = c2 xor c4.rotateLeft(1)
            val d4 = c3 xor c0.rotateLeft(1)
            for (y in 0 until 25 step 5) {
                s[y] = s[y] xor d0
                s[y + 1] = s[y + 1] xor d1
                s[y + 2] = s[y + 2] xor d2
                s[y + 3] = s[y + 3] xor d3
                s[y + 4] = s[y + 4] xor d4
            }
            for (i in 0 until 25) b[piTo[i]] = s[i].rotateLeft(rot[i]) // rho and pi
            for (y in 0 until 25 step 5) { // chi
                val b0 = b[y]
                val b1 = b[y + 1]
                val b2 = b[y + 2]
                val b3 = b[y + 3]
                val b4 = b[y + 4]
                s[y] = b0 xor (b1.inv() and b2)
                s[y + 1] = b1 xor (b2.inv() and b3)
                s[y + 2] = b2 xor (b3.inv() and b4)
                s[y + 3] = b3 xor (b4.inv() and b0)
                s[y + 4] = b4 xor (b0.inv() and b1)
            }
            s[0] = s[0] xor rc[round] // iota
        }
    }

    /** Absorbs [data] with the domain separation byte [suffix], then squeezes [length] bytes. */
    private fun sponge(
        data: ByteArray,
        suffix: Int,
        length: Int,
    ): ByteArray {
        val padded = data.copyOf((data.size / RATE + 1) * RATE)
        padded[data.size] = suffix.toByte()
        padded[padded.size - 1] = (padded[padded.size - 1].toInt() or 0x80).toByte()
        val s = LongArray(25)
        val scratch = LongArray(25)
        for (at in padded.indices step RATE) {
            for (i in 0 until RATE_LANES) s[i] = s[i] xor readLongLe(padded, at + 8 * i)
            keccakF(s, scratch)
        }
        val out = ByteArray(length)
        var written = 0
        while (true) {
            for (i in 0 until RATE_LANES) {
                for (b in 0 until 8) {
                    if (written == length) return out
                    out[written++] = (s[i] ushr (8 * b)).toByte()
                }
            }
            keccakF(s, scratch) // an output longer than a block: one more permutation for each 136 bytes
        }
    }

    private fun readLongLe(
        data: ByteArray,
        at: Int,
    ): Long {
        var value = 0L
        for (b in 7 downTo 0) value = (value shl 8) or (data[at + b].toLong() and 0xff)
        return value
    }

    /** Keccak-256 as used by Ethereum (`0x01` padding). */
    fun keccak256(data: ByteArray): ByteArray = sponge(data, 0x01, 32)

    /** SHAKE256 (`0x1F` padding) with an output of [length] bytes. */
    fun shake256(
        data: ByteArray,
        length: Int,
    ): ByteArray {
        require(length >= 0) { "Length must not be negative" }
        return sponge(data, 0x1F, length)
    }
}
