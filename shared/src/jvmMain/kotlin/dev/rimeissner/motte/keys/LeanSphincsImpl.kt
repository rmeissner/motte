package dev.rimeissner.motte.keys

import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import dev.rimeissner.motte.leansphincs.ffi.LeanSphincsException as FfiException
import dev.rimeissner.motte.leansphincs.ffi.LeanSphincsTier as FfiTier
import dev.rimeissner.motte.leansphincs.ffi.LeanSphincsVariant as FfiVariant
import dev.rimeissner.motte.leansphincs.ffi.publicKey as ffiPublicKey
import dev.rimeissner.motte.leansphincs.ffi.sign as ffiSign
import dev.rimeissner.motte.leansphincs.ffi.verify as ffiVerify

private fun LeanSphincsVariant.toFfi() =
    when (this) {
        LeanSphincsVariant.LEAN_SPHINCS -> FfiVariant.LEAN_SPHINCS
        LeanSphincsVariant.LEAN_SPHINCS_S -> FfiVariant.LEAN_SPHINCS_S
        LeanSphincsVariant.LEAN_SPHINCS_F -> FfiVariant.LEAN_SPHINCS_F
    }

private fun LeanSphincsTier.toFfi() =
    when (this) {
        LeanSphincsTier.LIGHT -> FfiTier.LIGHT
        LeanSphincsTier.STANDARD -> FfiTier.STANDARD
    }

private inline fun <T> ffiCall(block: () -> T): T =
    try {
        block()
    } catch (e: FfiException) {
        throw IllegalArgumentException(e.message ?: "leanSphincs error", e)
    }

/**
 * Signs and verifies with leanSphincs. The private key of a [KeyPair] is the 32 byte master secret.
 *
 * Signing is stateless but expensive: every call regenerates the kept subtree from the master secret.
 * A master secret must only be used with one variant and one tier.
 * This is an unaudited research prototype.
 */
class LeanSphincsKeyEngine(
    val variant: LeanSphincsVariant,
    val tier: LeanSphincsTier = LeanSphincsTier.LIGHT,
) : KeyEngine<LeanSphincsSignature> {
    override fun sign(
        keyPair: KeyPair,
        messageHash: ByteArray,
    ): LeanSphincsSignature {
        if (messageHash.size != 32) throw IllegalArgumentException("messageHash is not 32 bytes")
        val masterSecret = keyPair.privateKey ?: throw IllegalStateException("No private key available")
        val bytes = ffiCall { ffiSign(variant.toFfi(), tier.toFfi(), masterSecret, messageHash) }
        return LeanSphincsSignature(variant, bytes)
    }

    /** Returns `false` for invalid signatures, including signatures of another variant. */
    fun verify(
        publicKey: ByteArray,
        messageHash: ByteArray,
        signature: LeanSphincsSignature,
    ): Boolean {
        if (signature.variant != variant) return false
        if (signature.bytes.size != variant.signatureSize) return false
        return ffiCall { ffiVerify(variant.toFfi(), publicKey, messageHash, signature.bytes) }
    }
}

class LeanSphincsKeyPairFactory(
    private val variant: LeanSphincsVariant,
    private val tier: LeanSphincsTier = LeanSphincsTier.LIGHT,
) : KeyPairFactory {
    /** @param privateKey the 32 byte master secret */
    override fun fromPrivateKey(privateKey: ByteArray): KeyPair {
        val publicKey = ffiCall { ffiPublicKey(variant.toFfi(), tier.toFfi(), privateKey) }
        return KeyPair(publicKey, privateKey)
    }
}

/**
 * Derives a master secret as `HMAC-SHA512("motte-leansphincs-v1", seed || "<variant>/<tier>/<path>")[0, 32)`.
 * Variant, tier and path are bound into the secret, so one seed never yields the same master secret twice.
 */
class LeanSphincsKeyDerivation(
    private val variant: LeanSphincsVariant,
    private val tier: LeanSphincsTier = LeanSphincsTier.LIGHT,
    private val keyPairFactory: KeyPairFactory = LeanSphincsKeyPairFactory(variant, tier),
) : KeyDerivation {
    override fun derive(
        seed: ByteArray,
        path: String,
    ): KeyPair {
        val context = "${variant.id}/${tier.id}/$path".encodeUtf8()
        val mac = (seed.toByteString().toByteArray() + context.toByteArray()).toByteString().hmacSha512(DOMAIN.encodeUtf8())
        return keyPairFactory.fromPrivateKey(mac.substring(0, 32).toByteArray())
    }

    private companion object {
        const val DOMAIN = "motte-leansphincs-v1"
    }
}
