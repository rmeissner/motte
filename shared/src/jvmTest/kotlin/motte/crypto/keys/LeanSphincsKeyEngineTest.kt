package motte.crypto.keys

import dev.rimeissner.motte.keys.KeyPair
import dev.rimeissner.motte.keys.KeyPairFactory
import dev.rimeissner.motte.keys.LeanSphincsKeyDerivation
import dev.rimeissner.motte.keys.LeanSphincsKeyEngine
import dev.rimeissner.motte.keys.LeanSphincsKeyPairFactory
import dev.rimeissner.motte.keys.LeanSphincsSignature
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LeanSphincsKeyEngineTest {
    private val seed = ByteArray(64) { it.toByte() }
    private val message = ByteArray(36) { (it * 3).toByte() }
    private val engine = LeanSphincsKeyEngine()

    // Each keygen and sign takes about 0.4 s, so the key pairs and the signature are created once
    private val keyPair by lazy { LeanSphincsKeyDerivation().derive(seed, "m/0") }
    private val otherKeyPair by lazy { LeanSphincsKeyDerivation().derive(seed, "m/1") }
    private val signature by lazy { engine.sign(keyPair, message) }

    private fun String.hex() = ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun signAndVerify_roundTrip() {
        assertEquals(36, keyPair.publicKey.size)
        assertEquals(5646, signature.toByteArray().size)
        assertTrue(engine.verify(keyPair.publicKey, message, signature))
    }

    @Test
    fun verify_rejectsWrongMessageKeyAndSignature() {
        assertFalse(engine.verify(keyPair.publicKey, message.copyOf().also { it[0] = (it[0] + 1).toByte() }, signature))
        assertFalse(engine.verify(otherKeyPair.publicKey, message, signature))
        val tampered = signature.toByteArray().also { it[100] = (it[100] + 1).toByte() }
        assertFalse(engine.verify(keyPair.publicKey, message, LeanSphincsSignature(tampered)))
        assertFalse(engine.verify(keyPair.publicKey, message, LeanSphincsSignature(signature.toByteArray().copyOf(5645))))
        assertFalse(engine.verify(keyPair.publicKey.copyOf(35), message, signature))
        assertFalse(engine.verify(keyPair.publicKey, ByteArray(32), signature))
    }

    @Test
    fun derivation_deterministicAndPathDependent() {
        val derivation = LeanSphincsKeyDerivation(IdentityFactory) // only the derivation is checked, no (slow) key generation
        val first = derivation.derive(seed, "m/0")
        assertEquals(32, first.privateKey!!.size)
        assertArrayEquals(first.privateKey, derivation.derive(seed, "m/0").privateKey)
        assertNotEquals(first.privateKey!!.toList(), derivation.derive(seed, "m/1").privateKey!!.toList())
        assertNotEquals(first.privateKey!!.toList(), derivation.derive(ByteArray(64), "m/0").privateKey!!.toList())
        assertArrayEquals(first.privateKey, keyPair.privateKey)
        assertNotEquals(keyPair.publicKey.toList(), otherKeyPair.publicKey.toList())
    }

    @Test
    fun keyPairFactory_matchesReferenceVector() {
        val vectorSeed = "0000000000000000000000000000000000000000000000000000000000000000".hex()
        val publicKey = "bfa620a555fbb192a36d609f2004d659b720b63e4d20df2634c6115701c4ffffa4897b29".hex()
        val pair = LeanSphincsKeyPairFactory().fromPrivateKey(vectorSeed)
        assertArrayEquals(vectorSeed, pair.privateKey)
        assertArrayEquals(publicKey, pair.publicKey)
        assertThrows(IllegalArgumentException::class.java) { LeanSphincsKeyPairFactory().fromPrivateKey(ByteArray(31)) }
    }

    @Test
    fun sign_validatesInput() {
        listOf(0, 32, 35, 37).forEach { size ->
            assertThrows(IllegalArgumentException::class.java) { engine.sign(keyPair, ByteArray(size)) }
        }
        assertThrows(IllegalStateException::class.java) { engine.sign(KeyPair(keyPair.publicKey), message) }
        assertThrows(IllegalArgumentException::class.java) { engine.sign(KeyPair(keyPair.publicKey, ByteArray(31)), message) }
    }

    private object IdentityFactory : KeyPairFactory {
        override fun fromPrivateKey(privateKey: ByteArray) = KeyPair(ByteArray(0), privateKey)
    }
}
