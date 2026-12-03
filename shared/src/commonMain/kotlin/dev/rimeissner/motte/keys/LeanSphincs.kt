package dev.rimeissner.motte.keys

/**
 * The leanSphincs variants. They produce incompatible signatures: a signature only verifies for the variant it was created with.
 */
enum class LeanSphincsVariant(
    val id: String,
    val signatureSize: Int,
) {
    LEAN_SPHINCS("leanSphincs", 5684),
    LEAN_SPHINCS_S("leanSphincs-s", 4164),
    LEAN_SPHINCS_F("leanSphincs-f", 4660),
}

/**
 * The tier determines the height of the subtree that is kept for signing. It trades signing time for the number of signatures per key.
 */
enum class LeanSphincsTier(
    val id: String,
) {
    LIGHT("light"),
    STANDARD("standard"),
}

class LeanSphincsSignature(
    val variant: LeanSphincsVariant,
    val bytes: ByteArray,
) : Signature {
    override fun toByteArray(): ByteArray = bytes.copyOf()
}
