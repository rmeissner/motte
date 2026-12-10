//! Checks the port against the vectors of the Python reference signer (`spike/leansphincs/vectors.txt`).

use leansphincs_spike::{keygen, sign, verify, SIG};

struct Vector {
    seed: [u8; 32],
    profile: usize,
    message: Vec<u8>,
    public_key: Vec<u8>,
    signature: Vec<u8>,
}

fn unhex(s: &str) -> Vec<u8> {
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap()).collect()
}

fn vectors() -> Vec<Vector> {
    let text = std::fs::read_to_string(concat!(env!("CARGO_MANIFEST_DIR"), "/../vectors.txt")).unwrap();
    text.split("\n\n")
        .filter_map(|block| {
            let value = |key: &str| {
                block.lines().find_map(|l| l.strip_prefix(&format!("{key}="))).map(str::to_owned)
            };
            Some(Vector {
                seed: unhex(&value("seed")?).try_into().unwrap(),
                profile: value("profile")?.parse().unwrap(),
                message: unhex(&value("message")?),
                public_key: unhex(&value("publicKey")?),
                signature: unhex(&value("signature")?),
            })
        })
        .collect()
}

#[test]
fn matches_python_reference_vectors() {
    let vectors = vectors();
    assert!(!vectors.is_empty());
    for v in vectors {
        let (pk, sk) = keygen(&v.seed, v.profile);
        assert_eq!(pk.to_vec(), v.public_key, "public key");
        let sig = sign(&sk, &v.message);
        assert_eq!(sig.len(), SIG);
        assert_eq!(sig, v.signature, "signature");
        assert!(verify(&v.public_key, &v.message, &v.signature));
        let mut other = v.message.clone();
        other[0] ^= 1;
        assert!(!verify(&v.public_key, &other, &v.signature));
        let mut tampered = v.signature.clone();
        *tampered.last_mut().unwrap() ^= 1;
        assert!(!verify(&v.public_key, &v.message, &tampered));
        assert!(!verify(&v.public_key, &v.message, &v.signature[..SIG - 1]));
    }
}
