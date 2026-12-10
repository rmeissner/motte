package dev.rimeissner.motte.keys.leansphincs

/**
 * leanSPHINCS, a 1:1 port of the Python reference signer
 * [`evm/sphincs.py`](https://github.com/ethereum/lean-sphincs/blob/1758c48e152ca22317b8e680242301505db44a19/evm/sphincs.py)
 * of ethereum/lean-sphincs at commit `1758c48e152ca22317b8e680242301505db44a19`. Function and constant names follow the
 * Python file so that both can be read side by side; the normative specification is `formal/Scheme/Spec.lean`.
 *
 * Only the STANDARD profile is supported (`b = 10`: the signer keeps the first 2^10 leaves of the top tree, 340,000
 * signatures per key). AUTOMATED (`b = 18`) is left out.
 *
 * Signing is stateless: the secret key is the 32-byte seed only, which is all the reference needs to rebuild the key.
 * [sign] re-derives the kept top-tree levels (the cost of a key generation, about 0.5 s on the JVM) instead of storing
 * them next to the key. The seed fully determines the public key `P || root` (36 bytes), and signing is deterministic.
 *
 * Plain Kotlin apart from the hashes (`leanKeccak256`, `leanShake256`). Not audited.
 */
internal object LeanSphincsScheme {
    const val N = 18 // bytes of a hash value
    val LAYERS = intArrayOf(5, 5, 18) // tree heights, bottom layer first: 28 in all
    const val K = 16 // FORS: K trees of height A
    const val A = 10
    const val V = 36 // WOTS+C: V chains of W positions, digits of sum T
    const val W = 16
    const val T = 340
    const val MSG_LEN = 36
    const val SEED_LEN = 32
    const val PUBLIC_KEY_LEN = 2 * N
    const val B = 10 // STANDARD: the signer keeps the first 2^B leaves of the top tree
    val SIG = N + K * (A + 1) * N + LAYERS.sumOf { 4 + V * N + it * N }

    private val TAG = "leanSPHINCS".encodeToByteArray()
    private val CONTEXT = "leanSPHINCS:n18:h5.5.18:k16a10w16v36T340".encodeToByteArray() // 40 bytes: the parameter set
    private val FRAME = byteArrayOf(0x00, 0x28) + CONTEXT // FIPS 205's framing of a message under a context

    // Address types. 0 to 6 are FIPS 205's.
    private const val CHAIN = 0
    private const val WOTS_PK = 1
    private const val TREE = 2
    private const val FORS_TREE = 3
    private const val FORS_ROOTS = 4
    private const val WOTS_PRF = 5
    private const val FORS_PRF = 6
    private const val ENCODING = 7
    private const val SURROGATE = 8
    private const val KEYS = 9

    private fun interface Node {
        fun hash(
            z: Int,
            i: Int,
            x: ByteArray,
        ): ByteArray
    }

    /** What keygen derives from the seed: public parameter P, PRF key, top-tree root, kept levels and surrogates. */
    private class Key(
        val p: ByteArray,
        val prf: ByteArray,
        val root: ByteArray,
        val kept: List<List<ByteArray>>,
        val surrogates: List<ByteArray>,
    )

    // Helpers

    private fun be32(x: Int) = byteArrayOf((x ushr 24).toByte(), (x ushr 16).toByte(), (x ushr 8).toByte(), x.toByte())

    private fun chunks(
        x: ByteArray,
        size: Int,
    ) = List(x.size / size) { i -> x.copyOfRange(i * size, (i + 1) * size) }

    private fun concat(parts: List<ByteArray>): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (part in parts) {
            part.copyInto(out, at)
            at += part.size
        }
        return out
    }

    /** `length` bits of `data` from bit `start`, most significant bit first. */
    private fun bits(
        data: ByteArray,
        start: Int,
        length: Int,
    ): Int {
        var value = 0
        for (b in start until start + length) value = (value shl 1) or ((data[b / 8].toInt() shr (7 - b % 8)) and 1)
        return value
    }

    /** Adds 1 to a big-endian number, modulo 2^(8 size). */
    private fun increment(x: ByteArray) {
        for (i in x.indices.reversed()) {
            x[i] = (x[i] + 1).toByte()
            if (x[i].toInt() != 0) return
        }
    }

    // Hashes

    private fun adrs(
        layer: Int,
        tree: Long,
        typ: Int,
        keypair: Int = 0,
        word2: Int = 0,
        word3: Int = 0,
    ): ByteArray {
        // FIPS 205's 22-byte compressed address: layer (1), tree (8), type (1), key pair and two words (4 each)
        val out = ByteArray(22)
        out[0] = layer.toByte()
        for (b in 0 until 8) out[1 + b] = (tree ushr (8 * (7 - b))).toByte()
        out[9] = typ.toByte()
        be32(keypair).copyInto(out, 10)
        be32(word2).copyInto(out, 14)
        be32(word3).copyInto(out, 18)
        return out
    }

    private fun th(
        p: ByteArray,
        address: ByteArray,
        x: ByteArray,
    ) = leanKeccak256(p + address + x).copyOf(N)

    /** `count` secrets from one SHAKE256 call, N bytes each, in order. */
    private fun secrets(
        p: ByteArray,
        s: ByteArray,
        count: Int,
        address: ByteArray,
    ) = chunks(leanShake256(p + address + s, count * N), N)

    /** The levels of a tree, leaves first. */
    private fun merkle(
        leaves: List<ByteArray>,
        node: Node,
    ): List<List<ByteArray>> {
        val levels = mutableListOf(leaves)
        while (levels.last().size > 1) {
            val low = levels.last()
            val z = levels.size
            levels.add(List(low.size / 2) { i -> node.hash(z, i, low[2 * i] + low[2 * i + 1]) })
        }
        return levels
    }

    /** The root from a leaf and its siblings. */
    private fun climb(
        leafValue: ByteArray,
        index: Int,
        path: List<ByteArray>,
        node: Node,
    ): ByteArray {
        var value = leafValue
        path.forEachIndexed { at, sibling ->
            val z = at + 1
            value = node.hash(z, index shr z, if ((index shr (z - 1)) and 1 == 0) value + sibling else sibling + value)
        }
        return value
    }

    // WOTS+C: a one-time key of V chains, at (layer, tree, leaf)

    private fun chain(
        p: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
        i: Int,
        start: ByteArray,
        from: Int,
        to: Int,
    ): ByteArray {
        var value = start
        for (j in from until to) value = th(p, adrs(layer, tree, CHAIN, leaf, i, j), value)
        return value
    }

    /** The V digits of what a one-time key signs, 4 bits each, most significant first. */
    private fun digits(
        p: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
        m: ByteArray,
        counter: ByteArray,
    ): IntArray {
        val h = leanKeccak256(p + adrs(layer, tree, ENCODING, leaf) + m + counter)
        return IntArray(V) { i -> (h[i / 2].toInt() shr (if (i % 2 == 0) 4 else 0)) and 15 }
    }

    private fun wotsSecrets(
        p: ByteArray,
        s: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
    ) = secrets(p, s, V, adrs(layer, tree, WOTS_PRF, leaf))

    private fun wotsPk(
        p: ByteArray,
        s: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
    ): ByteArray {
        val ends = wotsSecrets(p, s, layer, tree, leaf).mapIndexed { i, x -> chain(p, layer, tree, leaf, i, x, 0, W - 1) }
        return th(p, adrs(layer, tree, WOTS_PK, leaf), concat(ends))
    }

    private fun wotsSign(
        p: ByteArray,
        s: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
        m: ByteArray,
    ): ByteArray {
        var c = 0
        var x = digits(p, layer, tree, leaf, m, be32(c))
        while (x.sum() != T) { // the least counter whose digits sum to T
            c++
            x = digits(p, layer, tree, leaf, m, be32(c))
        }
        val starts = wotsSecrets(p, s, layer, tree, leaf)
        return be32(c) + concat(List(V) { i -> chain(p, layer, tree, leaf, i, starts[i], 0, x[i]) })
    }

    private fun wotsPkFromSig(
        p: ByteArray,
        layer: Int,
        tree: Long,
        leaf: Int,
        m: ByteArray,
        sig: ByteArray,
    ): ByteArray? {
        val x = digits(p, layer, tree, leaf, m, sig.copyOf(4))
        if (x.sum() != T) return null
        val ends =
            chunks(sig.copyOfRange(4, sig.size), N).mapIndexed { i, value -> chain(p, layer, tree, leaf, i, value, x[i], W - 1) }
        return th(p, adrs(layer, tree, WOTS_PK, leaf), concat(ends))
    }

    private fun treeNode(
        p: ByteArray,
        layer: Int,
        tree: Long,
    ) = Node { z, i, x -> th(p, adrs(layer, tree, TREE, 0, z, i), x) }

    // FORS: K trees of 2^A secrets under the leaf (tree, leaf) of the bottom layer; tree c opens its secret indices[c]

    private fun forsNode(
        p: ByteArray,
        tree: Long,
        leaf: Int,
        c: Int,
    ) = Node { z, i, x -> th(p, adrs(0, tree, FORS_TREE, leaf, z, (c shl (A - z)) + i), x) }

    private fun forsSign(
        p: ByteArray,
        s: ByteArray,
        tree: Long,
        leaf: Int,
        indices: IntArray,
    ): Pair<ByteArray, ByteArray> {
        val roots = mutableListOf<ByteArray>()
        val sig = mutableListOf<ByteArray>()
        indices.forEachIndexed { c, index ->
            val node = forsNode(p, tree, leaf, c)
            val sk = secrets(p, s, 1 shl A, adrs(0, tree, FORS_PRF, leaf, 0, c shl A)) // the address of the first leaf
            val levels = merkle(sk.mapIndexed { j, x -> node.hash(0, j, x) }, node)
            roots += levels[A][0]
            sig += sk[index]
            for (z in 0 until A) sig += levels[z][(index shr z) xor 1]
        }
        return th(p, adrs(0, tree, FORS_ROOTS, leaf), concat(roots)) to concat(sig)
    }

    private fun forsPkFromSig(
        p: ByteArray,
        tree: Long,
        leaf: Int,
        indices: IntArray,
        sig: ByteArray,
    ): ByteArray {
        val openings = chunks(sig, (A + 1) * N)
        val roots =
            indices.mapIndexed { c, index ->
                val node = forsNode(p, tree, leaf, c)
                val opening = openings[c]
                climb(node.hash(0, index, opening.copyOf(N)), index, chunks(opening.copyOfRange(N, opening.size), N), node)
            }
        return th(p, adrs(0, tree, FORS_ROOTS, leaf), concat(roots))
    }

    /** FIPS 205's H_msg: the leaf of the hypertree (28 bits, bottom layer lowest) and the K FORS indices. */
    private fun digest(
        r: ByteArray,
        p: ByteArray,
        root: ByteArray,
        m: ByteArray,
    ): Pair<Int, IntArray> {
        val d = leanKeccak256(r + p + root + FRAME + m)
        val indices = IntArray(K) { c -> bits(d, A * c, A) } // the K FORS indices, A bits each, from the first 160 bits
        val index = ((bits(d, 160, 24) % (1 shl 23)) shl 5) or ((d[23].toInt() and 0xff) % (1 shl 5))
        return index to indices
    }

    /** (tree, leaf) of the index at a layer. */
    private fun position(
        index: Int,
        layer: Int,
    ): Pair<Long, Int> {
        val e = index shr LAYERS.take(layer).sum()
        return (e shr LAYERS[layer]).toLong() to (e and ((1 shl LAYERS[layer]) - 1))
    }

    // Key generation, signing, verification

    /**
     * Derives P, the PRF key and the top tree of the seed. The nodes of the top tree above the kept 2^B leaves are
     * replaced by surrogates, so the profile changes the public key.
     */
    private fun derive(seed: ByteArray): Key {
        val o = leanShake256(TAG + ByteArray(6) + byteArrayOf(B.toByte()) + adrs(0, 0, KEYS) + seed, N + 32)
        val p = o.copyOf(N)
        val prf = o.copyOfRange(N, N + 32)
        val node = treeNode(p, 2, 0)
        val kept = merkle(List(1 shl B) { j -> wotsPk(p, seed, 2, 0, j) }, node)
        val surrogates = secrets(p, seed, LAYERS[2] - B, adrs(2, 0, SURROGATE))
        var root = kept[B][0]
        surrogates.forEachIndexed { at, surrogate -> root = node.hash(B + 1 + at, 0, root + surrogate) }
        return Key(p, prf, root, kept, surrogates)
    }

    /** The 36 byte public key (`P || root`) of a 32 byte seed. */
    fun keygen(seed: ByteArray): ByteArray {
        require(seed.size == SEED_LEN) { "The seed must be $SEED_LEN bytes" }
        val key = derive(seed)
        return key.p + key.root
    }

    /** The [SIG] byte signature of a [MSG_LEN] byte message under the key of the seed. Deterministic. */
    fun sign(
        seed: ByteArray,
        m: ByteArray,
    ): ByteArray {
        require(seed.size == SEED_LEN) { "The seed must be $SEED_LEN bytes" }
        require(m.size == MSG_LEN) { "The message must be $MSG_LEN bytes" }
        val key = derive(seed)
        val p = key.p
        // the randomizer: the first of R0, R0 + 1, R0 + 2, ... (mod 2^(8N)) whose index lands in the kept leaves
        val r = leanKeccak256(key.prf + p + FRAME + m).copyOf(N)
        var digested = digest(r, p, key.root, m)
        while (position(digested.first, 2).second >= (1 shl B)) {
            increment(r)
            digested = digest(r, p, key.root, m)
        }
        val (index, indices) = digested
        val (tree0, leaf0) = position(index, 0)
        var (msg, fors) = forsSign(p, seed, tree0, leaf0, indices)
        val sig = mutableListOf(r, fors)
        for (layer in 0 until 3) {
            val (tree, leaf) = position(index, layer)
            sig += wotsSign(p, seed, layer, tree, leaf, msg)
            val path: List<ByteArray>
            if (layer < 2) { // a lower tree is rebuilt
                val levels = merkle(List(1 shl LAYERS[layer]) { j -> wotsPk(p, seed, layer, tree, j) }, treeNode(p, layer, tree))
                path = List(LAYERS[layer]) { z -> levels[z][(leaf shr z) xor 1] }
                msg = levels.last()[0]
            } else {
                path = List(B) { z -> key.kept[z][(leaf shr z) xor 1] } + key.surrogates
            }
            sig += path
        }
        return concat(sig)
    }

    /** Whether [sig] is a valid signature of [m] under [pk]; false (never an exception) for any malformed input. */
    fun verify(
        pk: ByteArray,
        m: ByteArray,
        sig: ByteArray,
    ): Boolean {
        if (pk.size != PUBLIC_KEY_LEN || m.size != MSG_LEN || sig.size != SIG) return false
        val p = pk.copyOf(N)
        val root = pk.copyOfRange(N, 2 * N)
        var at = N + K * (A + 1) * N
        val (index, indices) = digest(sig.copyOf(N), p, root, m)
        val (tree0, leaf0) = position(index, 0)
        var msg = forsPkFromSig(p, tree0, leaf0, indices, sig.copyOfRange(N, at))
        for (layer in 0 until 3) {
            val (tree, leaf) = position(index, layer)
            msg = wotsPkFromSig(p, layer, tree, leaf, msg, sig.copyOfRange(at, at + 4 + V * N)) ?: return false
            at += 4 + V * N
            val height = LAYERS[layer]
            msg = climb(msg, leaf, chunks(sig.copyOfRange(at, at + height * N), N), treeNode(p, layer, tree))
            at += height * N
        }
        return msg.contentEquals(root)
    }
}
