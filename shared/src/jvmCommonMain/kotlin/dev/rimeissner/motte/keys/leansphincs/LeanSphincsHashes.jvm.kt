package dev.rimeissner.motte.keys.leansphincs

import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.SHAKEDigest

internal actual fun leanKeccak256(data: ByteArray): ByteArray {
    val digest = KeccakDigest(256)
    digest.update(data, 0, data.size)
    return ByteArray(32).also { digest.doFinal(it, 0) }
}

internal actual fun leanShake256(
    data: ByteArray,
    length: Int,
): ByteArray {
    val digest = SHAKEDigest(256)
    digest.update(data, 0, data.size)
    return ByteArray(length).also { digest.doFinal(it, 0, length) }
}
