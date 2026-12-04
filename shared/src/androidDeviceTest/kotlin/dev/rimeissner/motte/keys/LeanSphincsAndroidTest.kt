package dev.rimeissner.motte.keys

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test on a real device or emulator: loads the native library through JNA, derives a key, signs and verifies.
 */
@RunWith(AndroidJUnit4::class)
class LeanSphincsAndroidTest {
    private val seed = ByteArray(64) { it.toByte() }
    private val message = ByteArray(32) { (it * 3).toByte() }

    @Test
    fun deriveSignAndVerify_allVariants() {
        LeanSphincsVariant.entries.forEach { variant ->
            val keyPair = LeanSphincsKeyDerivation(variant, LeanSphincsTier.LIGHT).derive(seed, "m/0")
            assertEquals(32, keyPair.publicKey.size)

            val engine = LeanSphincsKeyEngine(variant, LeanSphincsTier.LIGHT)
            val signature = engine.sign(keyPair, message)
            assertEquals(variant.signatureSize, signature.toByteArray().size)
            assertTrue(engine.verify(keyPair.publicKey, message, signature))
            assertFalse(engine.verify(keyPair.publicKey, ByteArray(32), signature))
        }
    }
}
