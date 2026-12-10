package dev.rimeissner.motte.keys.leansphincs

import dev.rimeissner.motte.encoding.Keccak

internal actual fun leanKeccak256(data: ByteArray): ByteArray = Keccak.keccak256(data)

internal actual fun leanShake256(
    data: ByteArray,
    length: Int,
): ByteArray = Keccak.shake256(data, length)
