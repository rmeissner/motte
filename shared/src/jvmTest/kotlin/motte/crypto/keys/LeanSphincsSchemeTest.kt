package motte.crypto.keys

import dev.rimeissner.motte.encoding.Keccak
import dev.rimeissner.motte.keys.leansphincs.LeanSphincsScheme
import dev.rimeissner.motte.keys.leansphincs.leanKeccak256
import dev.rimeissner.motte.keys.leansphincs.leanShake256
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeanSphincsSchemeTest {
    private class Vector(
        val seed: ByteArray,
        val message: ByteArray,
        val publicKey: ByteArray,
        val signature: ByteArray,
    )

    private fun String.hex() = ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun loadVectors(): List<Vector> {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("leansphincs/vectors.txt")) { "vectors.txt not found" }
        val text = stream.use { it.readBytes().decodeToString() }
        return text
            .split("\n\n")
            .map { block -> block.lines().filter { it.isNotBlank() && !it.startsWith("#") } }
            .filter { it.isNotEmpty() }
            .map { lines -> lines.associate { it.substringBefore("=") to it.substringAfter("=") } }
            .map {
                Vector(
                    it.getValue("seed").hex(),
                    it.getValue("message").hex(),
                    it.getValue("publicKey").hex(),
                    it.getValue("signature").hex(),
                )
            }
    }

    private fun ByteArray.flip(at: Int) = copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }

    @Test
    fun keygenSignAndVerifyMatchTheReferenceVectors() {
        val vectors = loadVectors()
        assertEquals(2, vectors.size)
        vectors.forEach { v ->
            assertArrayEquals(v.publicKey, LeanSphincsScheme.keygen(v.seed))
            val signature = LeanSphincsScheme.sign(v.seed, v.message)
            assertEquals(LeanSphincsScheme.SIG, signature.size)
            assertArrayEquals(v.signature, signature)
            assertTrue(LeanSphincsScheme.verify(v.publicKey, v.message, v.signature))
        }
    }

    @Test
    fun verifyRejectsMalformedInput() {
        val v = loadVectors().first()
        val other = loadVectors().last().publicKey
        val verify = LeanSphincsScheme::verify
        assertTrue(verify(v.publicKey, v.message, v.signature))
        // changed message
        assertFalse(verify(v.publicKey, v.message.flip(0), v.signature))
        assertFalse(verify(v.publicKey, v.message.flip(v.message.size - 1), v.signature))
        // changed signature: randomizer, FORS part, a WOTS counter, the last authentication path node
        listOf(0, 1000, LeanSphincsScheme.N + 16 * 11 * LeanSphincsScheme.N, v.signature.size / 2, v.signature.size - 1).forEach {
            assertFalse("byte $it", verify(v.publicKey, v.message, v.signature.flip(it)))
        }
        // changed or other public key
        assertFalse(verify(v.publicKey.flip(0), v.message, v.signature))
        assertFalse(verify(v.publicKey.flip(35), v.message, v.signature))
        assertFalse(verify(other, v.message, v.signature))
        // wrong lengths
        assertFalse(verify(v.publicKey, v.message, v.signature.copyOf(v.signature.size - 1)))
        assertFalse(verify(v.publicKey, v.message, v.signature + 0))
        assertFalse(verify(v.publicKey, v.message, ByteArray(0)))
        assertFalse(verify(v.publicKey.copyOf(35), v.message, v.signature))
        assertFalse(verify(v.publicKey + 0, v.message, v.signature))
        assertFalse(verify(v.publicKey, v.message.copyOf(35), v.signature))
        assertFalse(verify(v.publicKey, v.message + 0, v.signature))
        // all zero signature
        assertFalse(verify(v.publicKey, v.message, ByteArray(LeanSphincsScheme.SIG)))
    }

    @Test
    fun keygenAndSignRejectWrongLengths() {
        val v = loadVectors().first()
        listOf(ByteArray(0), ByteArray(31), ByteArray(33)).forEach { seed ->
            assertThrowsIllegalArgument { LeanSphincsScheme.keygen(seed) }
            assertThrowsIllegalArgument { LeanSphincsScheme.sign(seed, v.message) }
        }
        listOf(ByteArray(0), ByteArray(35), ByteArray(37)).forEach { message ->
            assertThrowsIllegalArgument { LeanSphincsScheme.sign(v.seed, message) }
        }
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected IllegalArgumentException")
    }

    @Test
    fun hashActualsMatchPlainKotlinKeccak() {
        listOf(0, 1, 135, 136, 137, 300).forEach { size ->
            val data = ByteArray(size) { (it * 7 + 3).toByte() }
            assertArrayEquals(Keccak.keccak256(data), leanKeccak256(data))
            listOf(18, 50, 136, 400).forEach { length ->
                assertArrayEquals(Keccak.shake256(data, length), leanShake256(data, length))
            }
        }
    }
}
