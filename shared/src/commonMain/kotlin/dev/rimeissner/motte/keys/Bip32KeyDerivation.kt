package dev.rimeissner.motte.keys

/**
 * BIP-32 key derivation: the seed is turned into a master node from which the node at `path` is derived.
 */
class Bip32KeyDerivation(
    private val nodeFactory: HDNodeFactory,
) : KeyDerivation {
    override fun derive(
        seed: ByteArray,
        path: String,
    ): KeyPair = nodeFactory.derive(nodeFactory.masterNode(seed), path).keyPair
}
