package motte.crypto.keys

import dev.rimeissner.motte.keys.KeyPair
import dev.rimeissner.motte.keys.LeanSphincsKeyDerivation
import dev.rimeissner.motte.keys.LeanSphincsKeyEngine
import dev.rimeissner.motte.keys.LeanSphincsKeyPairFactory
import dev.rimeissner.motte.keys.LeanSphincsTier
import dev.rimeissner.motte.keys.LeanSphincsVariant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LeanSphincsKeyEngineTest {
    private val seed = ByteArray(64) { it.toByte() }
    private val message = ByteArray(32) { (it * 3).toByte() }

    private fun keyPair(variant: LeanSphincsVariant) = LeanSphincsKeyDerivation(variant, LeanSphincsTier.LIGHT).derive(seed, "m/0")

    @Test
    fun signAndVerify_perVariant() {
        LeanSphincsVariant.entries.forEach { variant ->
            val engine = LeanSphincsKeyEngine(variant)
            val keyPair = keyPair(variant)
            assertEquals(32, keyPair.publicKey.size)
            val signature = engine.sign(keyPair, message)
            assertEquals(variant, signature.variant)
            assertEquals(variant.signatureSize, signature.toByteArray().size)
            assertTrue(engine.verify(keyPair.publicKey, message, signature))
            assertFalse(engine.verify(keyPair.publicKey, ByteArray(32), signature))
        }
    }

    @Test
    fun signatures_notInterchangeableBetweenVariants() {
        val signed =
            LeanSphincsVariant.entries.associateWith {
                LeanSphincsKeyEngine(it).sign(keyPair(it), message)
            }
        LeanSphincsVariant.entries.forEach { verifier ->
            LeanSphincsVariant.entries.filter { it != verifier }.forEach { signer ->
                assertFalse(LeanSphincsKeyEngine(verifier).verify(keyPair(verifier).publicKey, message, signed.getValue(signer)))
            }
        }
    }

    @Test
    fun derivation_deterministicAndSeparated() {
        val derivation = LeanSphincsKeyDerivation(LeanSphincsVariant.LEAN_SPHINCS_S, LeanSphincsTier.LIGHT)
        val first = derivation.derive(seed, "m/0")
        assertArrayEquals(first.privateKey, derivation.derive(seed, "m/0").privateKey)
        assertArrayEquals(first.publicKey, derivation.derive(seed, "m/0").publicKey)
        assertNotEquals(first.privateKey!!.toList(), derivation.derive(seed, "m/1").privateKey!!.toList())
        assertNotEquals(first.privateKey!!.toList(), derivation.derive(ByteArray(64), "m/0").privateKey!!.toList())

        val secrets =
            LeanSphincsVariant.entries.flatMap { variant ->
                LeanSphincsTier.entries.map { tier ->
                    // Only the derivation is checked here, so no (slow) key generation for the Standard tier
                    LeanSphincsKeyDerivation(variant, tier, IdentityFactory).derive(seed, "m/0").privateKey!!.toList()
                }
            }
        assertEquals(secrets.size, secrets.toSet().size)
    }

    @Test
    fun keyPairFactory_matchesEngineKey() {
        val masterSecret = ByteArray(32) { 7 }
        val keyPair = LeanSphincsKeyPairFactory(LeanSphincsVariant.LEAN_SPHINCS_F).fromPrivateKey(masterSecret)
        assertArrayEquals(masterSecret, keyPair.privateKey)
        assertEquals(32, keyPair.publicKey.size)
        assertThrows(IllegalArgumentException::class.java) {
            LeanSphincsKeyPairFactory(LeanSphincsVariant.LEAN_SPHINCS_F).fromPrivateKey(ByteArray(31))
        }
    }

    @Test
    fun sign_validatesInput() {
        val engine = LeanSphincsKeyEngine(LeanSphincsVariant.LEAN_SPHINCS_S)
        val keyPair = keyPair(LeanSphincsVariant.LEAN_SPHINCS_S)
        assertThrows(IllegalArgumentException::class.java) { engine.sign(keyPair, ByteArray(31)) }
        assertThrows(IllegalStateException::class.java) { engine.sign(KeyPair(keyPair.publicKey), message) }
        assertThrows(IllegalArgumentException::class.java) { engine.sign(KeyPair(keyPair.publicKey, ByteArray(31)), message) }
    }

    @Test
    fun verify_validatesInput() {
        val engine = LeanSphincsKeyEngine(LeanSphincsVariant.LEAN_SPHINCS_S)
        val keyPair = keyPair(LeanSphincsVariant.LEAN_SPHINCS_S)
        val signature = engine.sign(keyPair, message)
        assertThrows(IllegalArgumentException::class.java) { engine.verify(ByteArray(31), message, signature) }
        assertThrows(IllegalArgumentException::class.java) { engine.verify(keyPair.publicKey, ByteArray(31), signature) }
    }

    private object IdentityFactory : dev.rimeissner.motte.keys.KeyPairFactory {
        override fun fromPrivateKey(privateKey: ByteArray) = KeyPair(ByteArray(0), privateKey)
    }
}
