package dev.rimeissner.motte.keys

class KeyPair(
    val publicKey: ByteArray,
    val privateKey: ByteArray? = null,
)

/**
 * A signature created by a [KeyEngine]. The encoding is specific to the signature scheme.
 */
interface Signature {
    fun toByteArray(): ByteArray
}

/**
 * An ECDSA signature. `r` and `s` are big-endian integers (they may carry a sign byte or be shorter than 32 bytes).
 */
class EcdsaSignature(
    val r: ByteArray,
    val s: ByteArray,
    val v: Int,
) : Signature {
    /** Encodes the signature as `r (32 bytes) || s (32 bytes) || v (1 byte)`. */
    override fun toByteArray(): ByteArray = fixedLength(r) + fixedLength(s) + byteArrayOf(v.toByte())

    private fun fixedLength(value: ByteArray): ByteArray {
        val stripped = value.dropWhile { it == 0.toByte() }.toByteArray()
        require(stripped.size <= COMPONENT_SIZE) { "Value does not fit into $COMPONENT_SIZE bytes" }
        return ByteArray(COMPONENT_SIZE - stripped.size) + stripped
    }

    private companion object {
        const val COMPONENT_SIZE = 32
    }
}

class HDNode(
    val keyPair: KeyPair,
    val chainCode: ByteArray,
    val depth: Int,
    val index: Long,
    val parentFingerprint: ByteArray,
)

interface KeyEngine<out S : Signature> {
    fun sign(
        keyPair: KeyPair,
        messageHash: ByteArray,
    ): S
}

/**
 * Derives a key pair from a seed and a derivation path.
 */
interface KeyDerivation {
    fun derive(
        seed: ByteArray,
        path: String,
    ): KeyPair
}

interface KeyPairFactory {
    fun fromPrivateKey(privateKey: ByteArray): KeyPair
}

interface HDNodeFactory {
    fun masterNode(seed: ByteArray): HDNode

    fun derive(
        node: HDNode,
        path: String,
    ): HDNode
}

const val BIP44_PATH_ETHEREUM = "m/44'/60'/0'/0"

const val MASTER_SECRET = "Bitcoin seed"
