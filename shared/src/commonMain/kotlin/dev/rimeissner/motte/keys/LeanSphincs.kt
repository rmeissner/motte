package dev.rimeissner.motte.keys

import dev.rimeissner.motte.keys.leansphincs.LeanSphincsScheme
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

/** A leanSPHINCS signature of [LeanSphincsScheme.SIG] (5,646) bytes. */
class LeanSphincsSignature(
    val bytes: ByteArray,
) : Signature {
    override fun toByteArray(): ByteArray = bytes.copyOf()
}

/**
 * Signs and verifies with leanSPHINCS (ethereum/lean-sphincs, STANDARD profile). The private key of a [KeyPair] is the 32 byte seed.
 *
 * Messages are exactly 36 bytes; their layout is up to the caller. A key can sign at most 340,000 messages.
 * Signing is stateless but expensive (about 0.5 s on the JVM): every call regenerates the kept top-tree levels from the seed.
 * This is an unaudited research prototype.
 */
class LeanSphincsKeyEngine : KeyEngine<LeanSphincsSignature> {
    /** @param messageHash exactly 36 bytes */
    override fun sign(
        keyPair: KeyPair,
        messageHash: ByteArray,
    ): LeanSphincsSignature {
        require(messageHash.size == LeanSphincsScheme.MSG_LEN) { "messageHash is not ${LeanSphincsScheme.MSG_LEN} bytes" }
        val seed = keyPair.privateKey ?: throw IllegalStateException("No private key available")
        return LeanSphincsSignature(LeanSphincsScheme.sign(seed, messageHash))
    }

    /** Returns `false` for invalid signatures and for keys, messages or signatures of the wrong length. */
    fun verify(
        publicKey: ByteArray,
        messageHash: ByteArray,
        signature: LeanSphincsSignature,
    ): Boolean = LeanSphincsScheme.verify(publicKey, messageHash, signature.bytes)
}

class LeanSphincsKeyPairFactory : KeyPairFactory {
    /** @param privateKey the 32 byte seed; the public key has 36 bytes */
    override fun fromPrivateKey(privateKey: ByteArray): KeyPair = KeyPair(LeanSphincsScheme.keygen(privateKey), privateKey)
}

/**
 * Derives a seed as `HMAC-SHA512("motte-leansphincs-v2", seed || path)[0, 32)`.
 */
class LeanSphincsKeyDerivation(
    private val keyPairFactory: KeyPairFactory = LeanSphincsKeyPairFactory(),
) : KeyDerivation {
    override fun derive(
        seed: ByteArray,
        path: String,
    ): KeyPair {
        val mac = (seed + path.encodeUtf8().toByteArray()).toByteString().hmacSha512(DOMAIN.encodeUtf8())
        return keyPairFactory.fromPrivateKey(mac.substring(0, 32).toByteArray())
    }

    private companion object {
        const val DOMAIN = "motte-leansphincs-v2"
    }
}
