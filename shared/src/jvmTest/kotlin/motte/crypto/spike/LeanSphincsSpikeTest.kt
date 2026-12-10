package motte.crypto.spike

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class LeanSphincsSpikeTest {
    @Test
    fun kotlinKeccak_knownAnswers() {
        assertEquals("c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470", KotlinKeccak.keccak256(ByteArray(0)).hex())
        assertEquals(
            "4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45",
            KotlinKeccak.keccak256("abc".encodeToByteArray()).hex(),
        )
        assertEquals("46b9dd2b", KotlinKeccak.shake256(ByteArray(0), 4).hex())
    }

    @Test
    fun kotlinKeccak_matchesBouncyCastle() {
        val random = Random(42)
        val lengths = (0..300).toList() + listOf(407, 408, 409, 543, 544, 545, 1000, 4096)
        for (length in lengths) {
            val data = random.nextBytes(length)
            assertArrayEquals("keccak256, $length bytes", BouncyHashes.keccak256(data), KotlinKeccak.keccak256(data))
            val outLength = random.nextInt(1, 700) // also squeezes several blocks
            assertArrayEquals("shake256, $length bytes", BouncyHashes.shake256(data, outLength), KotlinKeccak.shake256(data, outLength))
        }
    }

    @Test
    fun matchesPythonReferenceVectors_bouncyCastle() = checkVectors(BouncyHashes)

    @Test
    fun matchesPythonReferenceVectors_kotlinKeccak() = checkVectors(KotlinKeccak)

    private fun checkVectors(hashes: SpikeHashes) {
        val scheme = LeanSphincsSpike(hashes)
        val vectors = loadVectors()
        assertTrue(vectors.isNotEmpty())
        for (vector in vectors) {
            val keyPair = scheme.keygen(vector.seed, vector.profile)
            assertEquals("public key", vector.publicKey.hex(), keyPair.publicKey.hex())
            val signature = scheme.sign(keyPair.secretKey, vector.message)
            assertEquals(LeanSphincsSpike.SIG, signature.size)
            assertEquals("signature", vector.signature.hex(), signature.hex())
            assertTrue(scheme.verify(vector.publicKey, vector.message, vector.signature))
            val otherMessage = vector.message.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
            assertFalse(scheme.verify(vector.publicKey, otherMessage, vector.signature))
            val tampered = vector.signature.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            assertFalse(scheme.verify(vector.publicKey, vector.message, tampered))
            assertFalse(scheme.verify(vector.publicKey, vector.message, vector.signature.copyOf(vector.signature.size - 1)))
        }
    }

    class Vector(
        val seed: ByteArray,
        val profile: Int,
        val message: ByteArray,
        val publicKey: ByteArray,
        val signature: ByteArray,
    )

    companion object {
        /** Vectors written by `spike/leansphincs/gen_vectors.py` (tests run in the `shared` module directory). */
        fun loadVectors(): List<Vector> =
            File("../spike/leansphincs/vectors.txt")
                .readText()
                .split("\n\n")
                .map { block -> block.lines().filter { it.contains('=') && !it.startsWith("#") } }
                .filter { it.isNotEmpty() }
                .map { lines ->
                    val values = lines.associate { it.substringBefore('=') to it.substringAfter('=') }
                    Vector(
                        seed = values.getValue("seed").unhex(),
                        profile = values.getValue("profile").toInt(),
                        message = values.getValue("message").unhex(),
                        publicKey = values.getValue("publicKey").unhex(),
                        signature = values.getValue("signature").unhex(),
                    )
                }

        fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

        fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
