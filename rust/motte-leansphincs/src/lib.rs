//! UniFFI wrapper around the leanSphincs signers (leanSphincs, -s and -f, keccak).
//!
//! Signing is stateless: every call regenerates the kept subtree from the master secret.

uniffi::setup_scaffolding!();

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LeanSphincsVariant {
    LeanSphincs,
    LeanSphincsS,
    LeanSphincsF,
}

/// Height `b` of the kept subtree: Light is 13, Standard is 20.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LeanSphincsTier {
    Light,
    Standard,
}

impl LeanSphincsTier {
    fn height(self) -> usize {
        match self {
            Self::Light => 13,
            Self::Standard => 20,
        }
    }
}

#[derive(Debug, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum LeanSphincsError {
    #[error("master secret must be 32 bytes")]
    InvalidMasterSecret,
    #[error("message must be 32 bytes")]
    InvalidMessage,
    #[error("public key must be 32 bytes")]
    InvalidPublicKey,
    #[error("signature has an invalid length")]
    InvalidSignature,
}

fn to_array(bytes: &[u8], err: LeanSphincsError) -> Result<[u8; 32], LeanSphincsError> {
    bytes.try_into().map_err(|_| err)
}

/// Implements the operations of one variant on top of its upstream crate.
macro_rules! variant_impl {
    ($module:ident, $krate:ident) => {
        mod $module {
            use super::LeanSphincsError;
            use $krate as c;

            pub const SIG_SIZE: usize = c::SIG_SIZE;

            pub fn public_key(secret: &[u8; 32], b: usize) -> Vec<u8> {
                c::key_gen(secret, b).1.to_bytes().to_vec()
            }

            pub fn sign(secret: &[u8; 32], b: usize, message: &[u8; 32]) -> Vec<u8> {
                let (sk, _) = c::key_gen(secret, b);
                c::sign(&sk, message).to_bytes().to_vec()
            }

            pub fn verify(
                public_key: &[u8; 32],
                message: &[u8; 32],
                signature: &[u8],
            ) -> Result<bool, LeanSphincsError> {
                let signature = c::Signature::from_bytes(signature)
                    .ok_or(LeanSphincsError::InvalidSignature)?;
                let mut root = [0u8; c::N];
                let mut public_param = [0u8; c::PUBLIC_PARAM_LEN];
                root.copy_from_slice(&public_key[..c::N]);
                public_param.copy_from_slice(&public_key[c::N..]);
                let public_key = c::PublicKey { root, public_param };
                Ok(c::verify(&public_key, message, &signature).is_ok())
            }
        }
    };
}

variant_impl!(plain, leansphincs_keccak);
variant_impl!(small, leansphincs_s_keccak);
variant_impl!(fast, leansphincs_f_keccak);

/// The 32-byte public key (`root || public_param`) for a master secret.
#[uniffi::export]
fn public_key(
    variant: LeanSphincsVariant,
    tier: LeanSphincsTier,
    master_secret: Vec<u8>,
) -> Result<Vec<u8>, LeanSphincsError> {
    let secret = to_array(&master_secret, LeanSphincsError::InvalidMasterSecret)?;
    let b = tier.height();
    Ok(match variant {
        LeanSphincsVariant::LeanSphincs => plain::public_key(&secret, b),
        LeanSphincsVariant::LeanSphincsS => small::public_key(&secret, b),
        LeanSphincsVariant::LeanSphincsF => fast::public_key(&secret, b),
    })
}

/// Signs a 32-byte message with the key derived from the master secret.
#[uniffi::export]
fn sign(
    variant: LeanSphincsVariant,
    tier: LeanSphincsTier,
    master_secret: Vec<u8>,
    message: Vec<u8>,
) -> Result<Vec<u8>, LeanSphincsError> {
    let secret = to_array(&master_secret, LeanSphincsError::InvalidMasterSecret)?;
    let message = to_array(&message, LeanSphincsError::InvalidMessage)?;
    let b = tier.height();
    Ok(match variant {
        LeanSphincsVariant::LeanSphincs => plain::sign(&secret, b, &message),
        LeanSphincsVariant::LeanSphincsS => small::sign(&secret, b, &message),
        LeanSphincsVariant::LeanSphincsF => fast::sign(&secret, b, &message),
    })
}

/// Verifies a signature. `false` for a well-formed but invalid signature.
#[uniffi::export]
fn verify(
    variant: LeanSphincsVariant,
    public_key: Vec<u8>,
    message: Vec<u8>,
    signature: Vec<u8>,
) -> Result<bool, LeanSphincsError> {
    let public_key = to_array(&public_key, LeanSphincsError::InvalidPublicKey)?;
    let message = to_array(&message, LeanSphincsError::InvalidMessage)?;
    match variant {
        LeanSphincsVariant::LeanSphincs => plain::verify(&public_key, &message, &signature),
        LeanSphincsVariant::LeanSphincsS => small::verify(&public_key, &message, &signature),
        LeanSphincsVariant::LeanSphincsF => fast::verify(&public_key, &message, &signature),
    }
}

#[uniffi::export]
fn signature_size(variant: LeanSphincsVariant) -> u32 {
    (match variant {
        LeanSphincsVariant::LeanSphincs => plain::SIG_SIZE,
        LeanSphincsVariant::LeanSphincsS => small::SIG_SIZE,
        LeanSphincsVariant::LeanSphincsF => fast::SIG_SIZE,
    }) as u32
}

#[cfg(test)]
mod tests {
    use super::LeanSphincsTier::{Light, Standard};
    use super::LeanSphincsVariant::{self, LeanSphincs, LeanSphincsF, LeanSphincsS};
    use super::*;
    use sha2::{Digest, Sha256};

    const VARIANTS: [LeanSphincsVariant; 3] = [LeanSphincs, LeanSphincsS, LeanSphincsF];
    const SECRET: [u8; 32] = [7; 32];
    const MESSAGE: [u8; 32] = [9; 32];

    fn sign_light(v: LeanSphincsVariant) -> Vec<u8> {
        sign(v, Light, SECRET.to_vec(), MESSAGE.to_vec()).unwrap()
    }

    fn pk_light(v: LeanSphincsVariant) -> Vec<u8> {
        public_key(v, Light, SECRET.to_vec()).unwrap()
    }

    fn hex(bytes: &[u8]) -> String {
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    #[test]
    fn round_trip_and_sizes() {
        for v in VARIANTS {
            let sig = sign_light(v);
            assert_eq!(sig.len(), signature_size(v) as usize);
            assert!(verify(v, pk_light(v), MESSAGE.to_vec(), sig).unwrap());
        }
        assert_eq!(signature_size(LeanSphincs), 5684);
        assert_eq!(signature_size(LeanSphincsS), 4164);
        assert_eq!(signature_size(LeanSphincsF), 4660);
    }

    #[test]
    fn public_key_is_deterministic() {
        for v in VARIANTS {
            assert_eq!(pk_light(v).len(), 32);
            assert_eq!(pk_light(v), pk_light(v));
        }
        // The variants share key generation, so a master secret yields the same public key in all
        // of them; only signing and verification differ. Keep one secret per variant regardless.
        assert_eq!(pk_light(LeanSphincs), pk_light(LeanSphincsS));
        assert_eq!(pk_light(LeanSphincs), pk_light(LeanSphincsF));
        assert_ne!(
            pk_light(LeanSphincs),
            public_key(LeanSphincs, Light, vec![8; 32]).unwrap()
        );
    }

    #[test]
    #[ignore = "slow: Standard tier key generation takes seconds"]
    fn public_key_differs_across_tiers() {
        let standard = public_key(LeanSphincs, Standard, SECRET.to_vec()).unwrap();
        assert_ne!(standard, pk_light(LeanSphincs));
    }

    #[test]
    #[ignore = "slow: Standard tier signing takes seconds"]
    fn standard_round_trip() {
        for v in VARIANTS {
            let pk = public_key(v, Standard, SECRET.to_vec()).unwrap();
            let sig = sign(v, Standard, SECRET.to_vec(), MESSAGE.to_vec()).unwrap();
            assert!(verify(v, pk, MESSAGE.to_vec(), sig).unwrap());
        }
    }

    #[test]
    fn signature_of_other_variant_is_rejected() {
        for v in VARIANTS {
            for other in VARIANTS.into_iter().filter(|o| *o != v) {
                let sig = sign_light(other);
                // Same-length signatures are verified (and fail); different lengths are malformed.
                match verify(v, pk_light(v), MESSAGE.to_vec(), sig) {
                    Ok(valid) => assert!(!valid),
                    Err(e) => assert_eq!(e, LeanSphincsError::InvalidSignature),
                }
            }
        }
    }

    #[test]
    fn tampered_signature_and_wrong_message_are_rejected() {
        for v in VARIANTS {
            let pk = pk_light(v);
            let sig = sign_light(v);
            let mut tampered = sig.clone();
            tampered[20] ^= 1;
            assert!(!verify(v, pk.clone(), MESSAGE.to_vec(), tampered).unwrap());
            let mut other = MESSAGE;
            other[0] ^= 1;
            assert!(!verify(v, pk, other.to_vec(), sig).unwrap());
        }
    }

    #[test]
    fn length_errors() {
        let sig = sign_light(LeanSphincs);
        let pk = pk_light(LeanSphincs);
        assert_eq!(
            public_key(LeanSphincs, Light, vec![0; 31]),
            Err(LeanSphincsError::InvalidMasterSecret)
        );
        assert_eq!(
            sign(LeanSphincs, Light, vec![0; 33], MESSAGE.to_vec()),
            Err(LeanSphincsError::InvalidMasterSecret)
        );
        assert_eq!(
            sign(LeanSphincs, Light, SECRET.to_vec(), vec![0; 31]),
            Err(LeanSphincsError::InvalidMessage)
        );
        assert_eq!(
            verify(LeanSphincs, vec![0; 31], MESSAGE.to_vec(), sig.clone()),
            Err(LeanSphincsError::InvalidPublicKey)
        );
        assert_eq!(
            verify(LeanSphincs, pk.clone(), vec![0; 31], sig.clone()),
            Err(LeanSphincsError::InvalidMessage)
        );
        assert_eq!(
            verify(LeanSphincs, pk, MESSAGE.to_vec(), sig[1..].to_vec()),
            Err(LeanSphincsError::InvalidSignature)
        );
    }

    /// Pinned outputs: a change here means an upstream `rev` bump altered the scheme.
    #[test]
    fn regression_vectors() {
        for (v, expected_pk, expected_sig_hash) in VECTORS {
            assert_eq!(hex(&pk_light(v)), expected_pk, "{v:?} public key");
            assert_eq!(
                hex(&Sha256::digest(sign_light(v))),
                expected_sig_hash,
                "{v:?} signature"
            );
        }
    }

    const VECTORS: [(LeanSphincsVariant, &str, &str); 3] = [
        (
            LeanSphincs,
            "21adcaae8071c3bbc8a63aabb7f75c29f96ad04ea22aa3beea19b0b0e3b1817e",
            "e7e553f39ee8fd737350775d9531d1b94191fc78c6ce8ff28f70ee5a151b28bc",
        ),
        (
            LeanSphincsS,
            "21adcaae8071c3bbc8a63aabb7f75c29f96ad04ea22aa3beea19b0b0e3b1817e",
            "50dfbe07c2d3811cb6d31e6d1e1a9b1859c62b51ac5933ebc6710db233607b7e",
        ),
        (
            LeanSphincsF,
            "21adcaae8071c3bbc8a63aabb7f75c29f96ad04ea22aa3beea19b0b0e3b1817e",
            "5426763dc58aabe292d4e1d3934782e0bdd99cf87cfdc54d0a586f73bb44770e",
        ),
    ];
}
