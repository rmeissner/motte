package motte.crypto.keys

import dev.rimeissner.motte.leansphincs.ffi.LeanSphincsTier
import dev.rimeissner.motte.leansphincs.ffi.LeanSphincsVariant
import dev.rimeissner.motte.leansphincs.ffi.publicKey
import dev.rimeissner.motte.leansphincs.ffi.sign
import dev.rimeissner.motte.leansphincs.ffi.signatureSize
import dev.rimeissner.motte.leansphincs.ffi.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Smoke test that the generated UniFFI bindings load the native library and work. */
class LeanSphincsBindingsTest {
    private val masterSecret = ByteArray(32) { it.toByte() }
    private val message = ByteArray(32) { (it * 3).toByte() }

    @Test
    fun signatureSize_perVariant() {
        assertEquals(5684u, signatureSize(LeanSphincsVariant.LEAN_SPHINCS))
        assertEquals(4164u, signatureSize(LeanSphincsVariant.LEAN_SPHINCS_S))
        assertEquals(4660u, signatureSize(LeanSphincsVariant.LEAN_SPHINCS_F))
    }

    @Test
    fun signAndVerify_lightTier() {
        val variant = LeanSphincsVariant.LEAN_SPHINCS_S
        val publicKey = publicKey(variant, LeanSphincsTier.LIGHT, masterSecret)
        assertEquals(32, publicKey.size)

        val signature = sign(variant, LeanSphincsTier.LIGHT, masterSecret, message)
        assertEquals(signatureSize(variant).toInt(), signature.size)
        assertTrue(verify(variant, publicKey, message, signature))
        assertFalse(verify(variant, publicKey, ByteArray(32), signature))
    }
}
