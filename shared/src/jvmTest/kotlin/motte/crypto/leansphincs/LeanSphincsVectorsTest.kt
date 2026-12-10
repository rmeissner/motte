package motte.crypto.leansphincs

import org.junit.Assert.assertEquals
import org.junit.Test

class LeanSphincsVectorsTest {
    private fun loadVectors(): List<Map<String, String>> {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("leansphincs/vectors.txt")) { "vectors.txt not found" }
        val text = stream.use { it.readBytes().decodeToString() }
        return text
            .split("\n\n")
            .map { block -> block.lines().filter { it.isNotBlank() && !it.startsWith("#") } }
            .filter { it.isNotEmpty() }
            .map { lines -> lines.associate { it.substringBefore("=") to it.substringAfter("=") } }
    }

    @Test
    fun vectorsAreWellFormed() {
        val vectors = loadVectors()
        assertEquals(2, vectors.size)
        vectors.forEach { vector ->
            assertEquals("10", vector["profile"])
            // Hex strings: two characters per byte
            assertEquals(32 * 2, vector["seed"]?.length)
            assertEquals(36 * 2, vector["message"]?.length)
            assertEquals(36 * 2, vector["publicKey"]?.length)
            assertEquals(5646 * 2, vector["signature"]?.length)
        }
    }
}
