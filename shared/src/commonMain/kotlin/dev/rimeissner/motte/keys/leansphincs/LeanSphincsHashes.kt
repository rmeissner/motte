package dev.rimeissner.motte.keys.leansphincs

/** Keccak-256 as used by Ethereum (`0x01` padding, not SHA3-256). */
internal expect fun leanKeccak256(data: ByteArray): ByteArray

/** SHAKE256 with an output of [length] bytes. */
internal expect fun leanShake256(
    data: ByteArray,
    length: Int,
): ByteArray
