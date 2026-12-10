package motte.crypto.spike

import dev.rimeissner.motte.keys.LeanSphincsKeyDerivation
import dev.rimeissner.motte.keys.LeanSphincsKeyEngine
import dev.rimeissner.motte.keys.LeanSphincsTier
import dev.rimeissner.motte.keys.LeanSphincsVariant
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Times key generation, signing and verification on the JVM, single-threaded, and writes a Markdown table to
 * `shared/build/spike/kotlin-benchmark.md`. Runs only with `LEANSPHINCS_SPIKE_BENCH=1`;
 * `LEANSPHINCS_SPIKE_AUTOMATED=1` also times the AUTOMATED profile key generation (BouncyCastle, one run).
 */
class LeanSphincsSpikeBenchmark {
    @Test
    fun benchmark() {
        assumeTrue(System.getenv("LEANSPHINCS_SPIKE_BENCH") == "1")
        val rows = mutableListOf("| Kotlin (JVM) | Operation | ms |", "|---|---|---|")
        val seed = ByteArray(32) { 7 }
        val message = ByteArray(LeanSphincsSpike.MSG_LEN) { 9 }
        for (hashes in listOf(BouncyHashes, KotlinKeccak)) {
            val scheme = LeanSphincsSpike(hashes)
            val label = "leanSPHINCS (${hashes.name})"
            val (keygenMs, keyPair) = time(3) { scheme.keygen(seed, LeanSphincsSpike.STANDARD) }
            val (signMs, signature) = time(5) { scheme.sign(keyPair.secretKey, message) }
            val (verifyMs, valid) = time(50) { scheme.verify(keyPair.publicKey, message, signature) }
            check(valid)
            rows += "| $label | keygen STANDARD (b=10) | ${"%.1f".format(keygenMs)} |"
            rows += "| $label | sign | ${"%.1f".format(signMs)} |"
            rows += "| $label | verify | ${"%.2f".format(verifyMs)} |"
        }
        if (System.getenv("LEANSPHINCS_SPIKE_AUTOMATED") == "1") {
            val start = System.nanoTime()
            LeanSphincsSpike(BouncyHashes).keygen(seed, LeanSphincsSpike.AUTOMATED)
            rows += "| leanSPHINCS (BouncyCastle) | keygen AUTOMATED (b=18), 1 run | ${"%.0f".format((System.nanoTime() - start) / 1e6)} |"
        }

        // Today's integration (a different scheme) through UniFFI/JNA: stateless signing regenerates the key tree.
        val variant = LeanSphincsVariant.LEAN_SPHINCS
        val keyPair = LeanSphincsKeyDerivation(variant, LeanSphincsTier.LIGHT).derive(ByteArray(64) { 7 }, "m/0")
        val engine = LeanSphincsKeyEngine(variant, LeanSphincsTier.LIGHT)
        val msg32 = ByteArray(32) { 9 }
        val (signMs, signature) = time(3) { engine.sign(keyPair, msg32) }
        val (verifyMs, valid) = time(50) { engine.verify(keyPair.publicKey, msg32, signature) }
        check(valid)
        rows += "| SPHINCs- engine via UniFFI (today) | keygen + sign Light (b=13) | ${"%.1f".format(signMs)} |"
        rows += "| SPHINCs- engine via UniFFI (today) | verify Light (b=13) | ${"%.2f".format(verifyMs)} |"

        val table = rows.joinToString("\n")
        println(table)
        File("build/spike").mkdirs()
        File("build/spike/kotlin-benchmark.md").writeText(table + "\n")
    }

    /** Average milliseconds of `runs` runs after one warm-up run, and the last result. */
    private fun <R> time(
        runs: Int,
        block: () -> R,
    ): Pair<Double, R> {
        var result = block()
        val start = System.nanoTime()
        repeat(runs) { result = block() }
        return (System.nanoTime() - start) / 1e6 / runs to result
    }
}
