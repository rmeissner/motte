package motte.crypto.encoding

import dev.rimeissner.motte.encoding.Keccak
import dev.rimeissner.motte.encoding.keccak
import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.SHAKEDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalStdlibApi::class)
class KeccakTest {
    private val random = Random(20261210)

    // Lengths around the 136 byte rate boundaries (136 * 3 = 408, 136 * 4 = 544) and some long inputs.
    private val lengths = (0..300) + listOf(407, 408, 409, 543, 544, 545, 1000, 4096)

    @Test
    fun keccak256_emptyInput_knownAnswer() {
        assertArrayEquals(
            "c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470".hexToByteArray(),
            Keccak.keccak256(ByteArray(0)),
        )
    }

    @Test
    fun keccak256_abc_knownAnswer() {
        assertArrayEquals(
            "4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45".hexToByteArray(),
            Keccak.keccak256("abc".encodeToByteArray()),
        )
    }

    @Test
    fun shake256_emptyInput_knownAnswer() {
        assertArrayEquals("46b9dd2b".hexToByteArray(), Keccak.shake256(ByteArray(0), 4))
        // Output of 64 bytes, from python3 hashlib.shake_256(b"").hexdigest(64)
        assertArrayEquals(
            (
                "46b9dd2b0ba88d13233b3feb743eeb243fcd52ea62b81b82b50c27646ed5762f" +
                    "d75dc4ddd8c0f200cb05019d67b592f6fc821c49479ab48640292eacb3b7c4be"
            ).hexToByteArray(),
            Keccak.shake256(ByteArray(0), 64),
        )
    }

    @Test
    fun shake256_longOutput_knownAnswer() {
        // 200 bytes squeeze over two blocks, from python3 hashlib.shake_256(b"abc").hexdigest(200)
        assertArrayEquals(
            (
                "483366601360a8771c6863080cc4114d8db44530f8f1e1ee4f94ea37e78b5739" +
                    "d5a15bef186a5386c75744c0527e1faa9f8726e462a12a4feb06bd8801e751e4" +
                    "1385141204f329979fd3047a13c5657724ada64d2470157b3cdc288620944d78" +
                    "dbcddbd912993f0913f164fb2ce95131a2d09a3e6d51cbfc622720d7a75c6334" +
                    "e8a2d7ec71a7cc29cf0ea610eeff1a588290a53000faa79932becec0bd3cd0b3" +
                    "3a7e5d397fed1ada9442b99903f4dcfd8559ed3950faf40fe6f3b5d710ed3b67" +
                    "7513771af6bfe119"
            ).hexToByteArray(),
            Keccak.shake256("abc".encodeToByteArray(), 200),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun shake256_negativeLength_throws() {
        Keccak.shake256(ByteArray(0), -1)
    }

    @Test
    fun keccak256_matchesBouncyCastle() {
        for (length in lengths) {
            val data = random.nextBytes(length)
            val digest = KeccakDigest(256)
            digest.update(data, 0, data.size)
            val expected = ByteArray(32).also { digest.doFinal(it, 0) }
            assertArrayEquals("Mismatch for input length $length", expected, Keccak.keccak256(data))
        }
    }

    @Test
    fun keccak256_matchesJvmKeccak() {
        for (length in lengths) {
            val data = random.nextBytes(length)
            assertArrayEquals("Mismatch for input length $length", data.keccak(), Keccak.keccak256(data))
        }
    }

    @Test
    fun shake256_matchesBouncyCastle() {
        for (length in lengths) {
            val data = random.nextBytes(length)
            val outputLength = random.nextInt(0, 701)
            val digest = SHAKEDigest(256)
            digest.update(data, 0, data.size)
            val expected = ByteArray(outputLength).also { digest.doFinal(it, 0, outputLength) }
            assertArrayEquals(
                "Mismatch for input length $length, output length $outputLength",
                expected,
                Keccak.shake256(data, outputLength),
            )
        }
    }
}
