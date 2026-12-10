package dev.rimeissner.motte.keys

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test on a real device or emulator: derives a key, signs and verifies with leanSPHINCS and logs the signing time.
 */
@RunWith(AndroidJUnit4::class)
class LeanSphincsAndroidTest {
    private val seed = ByteArray(64) { it.toByte() }
    private val message = ByteArray(36) { (it * 3).toByte() }

    @Test
    fun deriveSignAndVerify() {
        val keyPair = LeanSphincsKeyDerivation().derive(seed, "m/0")
        assertEquals(36, keyPair.publicKey.size)

        val engine = LeanSphincsKeyEngine()
        val start = System.nanoTime()
        val signature = engine.sign(keyPair, message)
        Log.i("LeanSphincsAndroidTest", "leanSPHINCS sign took ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(5646, signature.toByteArray().size)
        assertTrue(engine.verify(keyPair.publicKey, message, signature))
        assertFalse(engine.verify(keyPair.publicKey, ByteArray(36), signature))
    }
}
