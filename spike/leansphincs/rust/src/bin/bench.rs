//! Times key generation, signing and verification, single-threaded, and prints a Markdown table.
//! `cargo run --release --bin bench [-- --automated]`; `--automated` also times the AUTOMATED profile key generation.

use std::time::Instant;

fn time<R>(runs: u32, mut f: impl FnMut() -> R) -> (f64, R) {
    let mut result = f(); // warm-up
    let start = Instant::now();
    for _ in 0..runs {
        result = f();
    }
    (start.elapsed().as_secs_f64() * 1000.0 / runs as f64, result)
}

fn main() {
    use leansphincs_spike as lean;
    let automated = std::env::args().any(|a| a == "--automated");
    let seed = [7u8; 32];
    let msg = [9u8; lean::MSG_LEN];
    println!("| Rust | Operation | ms |\n|---|---|---|");

    let (keygen_ms, (pk, sk)) = time(3, || lean::keygen(&seed, lean::STANDARD));
    let (sign_ms, sig) = time(5, || lean::sign(&sk, &msg));
    let (verify_ms, ok) = time(50, || lean::verify(&pk, &msg, &sig));
    assert!(ok);
    println!("| leanSPHINCS (`sha3` crate) | keygen STANDARD (b=10) | {keygen_ms:.1} |");
    println!("| leanSPHINCS (`sha3` crate) | sign | {sign_ms:.1} |");
    println!("| leanSPHINCS (`sha3` crate) | verify | {verify_ms:.2} |");
    if automated {
        let start = Instant::now();
        let _ = lean::keygen(&seed, lean::AUTOMATED);
        let ms = start.elapsed().as_secs_f64() * 1000.0;
        println!("| leanSPHINCS (`sha3` crate) | keygen AUTOMATED (b=18), 1 run | {ms:.0} |");
    }

    // Today's integration (a different scheme): stateless signing regenerates the key tree, so sign includes keygen.
    use leansphincs_keccak as current;
    let message = [9u8; 32];
    for (tier, b, runs) in [("Light (b=13)", 13, 3), ("Standard (b=20)", 20, 1)] {
        let (sign_ms, (pk, sig)) = time(runs, || {
            let (sk, pk) = current::key_gen(&seed, b);
            (pk, current::sign(&sk, &message))
        });
        let (verify_ms, ok) = time(50, || current::verify(&pk, &message, &sig).is_ok());
        assert!(ok);
        println!("| SPHINCs- `leansphincs-keccak` (today) | keygen + sign {tier} | {sign_ms:.1} |");
        println!("| SPHINCs- `leansphincs-keccak` (today) | verify {tier} | {verify_ms:.2} |");
    }
}
