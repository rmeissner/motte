//! leanSPHINCS, a 1:1 port of the Python reference signer `evm/sphincs.py` of ethereum/lean-sphincs (the normative
//! specification is `formal/Scheme/Spec.lean`). Hashes from the `sha3` crate. Spike code: not reviewed for production.

use sha3::digest::{ExtendableOutput, Update, XofReader};
use sha3::{Digest, Keccak256, Shake256};

pub const N: usize = 18; // bytes of a hash value
pub const LAYERS: [usize; 3] = [5, 5, 18]; // tree heights, bottom layer first: 28 in all
pub const K: usize = 16; // FORS: K trees of height A
pub const A: usize = 10;
pub const V: usize = 36; // WOTS+C: V chains of W positions, digits of sum T
pub const W: u32 = 16;
pub const T: u32 = 340;
pub const MSG_LEN: usize = 36;
pub const STANDARD: usize = 10; // the signer keeps the first 2^10 leaves of the top tree
pub const AUTOMATED: usize = 18; // ... or all 2^18
pub const SIG: usize =
    N + K * (A + 1) * N + (4 + V * N + 5 * N) + (4 + V * N + 5 * N) + (4 + V * N + 18 * N);
const TAG: &[u8] = b"leanSPHINCS";
const CONTEXT: &[u8; 40] = b"leanSPHINCS:n18:h5.5.18:k16a10w16v36T340";

// Address types. 0 to 6 are FIPS 205's.
const CHAIN: u8 = 0;
const WOTS_PK: u8 = 1;
const TREE: u8 = 2;
const FORS_TREE: u8 = 3;
const FORS_ROOTS: u8 = 4;
const WOTS_PRF: u8 = 5;
const FORS_PRF: u8 = 6;
const ENCODING: u8 = 7;
const SURROGATE: u8 = 8;
const KEYS: u8 = 9;

type Hash = [u8; N];

fn keccak256(parts: &[&[u8]]) -> [u8; 32] {
    let mut h = Keccak256::new();
    for p in parts {
        Digest::update(&mut h, p);
    }
    h.finalize().into()
}

fn shake256(parts: &[&[u8]], length: usize) -> Vec<u8> {
    let mut h = Shake256::default();
    for p in parts {
        Update::update(&mut h, p);
    }
    let mut out = vec![0u8; length];
    h.finalize_xof().read(&mut out);
    out
}

/// FIPS 205's 22-byte compressed address: layer (1), tree (8), type (1), key pair and two words (4 each).
fn adrs(layer: usize, tree: u64, typ: u8, keypair: u32, word2: u32, word3: u32) -> [u8; 22] {
    let mut out = [0u8; 22];
    out[0] = layer as u8;
    out[1..9].copy_from_slice(&tree.to_be_bytes());
    out[9] = typ;
    out[10..14].copy_from_slice(&keypair.to_be_bytes());
    out[14..18].copy_from_slice(&word2.to_be_bytes());
    out[18..22].copy_from_slice(&word3.to_be_bytes());
    out
}

fn th(p: &Hash, address: &[u8; 22], x: &[u8]) -> Hash {
    keccak256(&[p, address, x])[..N].try_into().unwrap()
}

/// `count` secrets from one SHAKE256 call, N bytes each, in order.
fn secrets(p: &Hash, s: &[u8; 32], count: usize, address: &[u8; 22]) -> Vec<Hash> {
    shake256(&[p, address, s], count * N)
        .chunks(N)
        .map(|c| c.try_into().unwrap())
        .collect()
}

/// The levels of a tree, leaves first; `node(z, i, x)` hashes the two children x of node i at height z.
fn merkle(leaves: Vec<Hash>, node: &dyn Fn(u32, u32, &[u8]) -> Hash) -> Vec<Vec<Hash>> {
    let mut levels = vec![leaves];
    while levels.last().unwrap().len() > 1 {
        let low = levels.last().unwrap();
        let z = levels.len() as u32;
        let next = (0..low.len() / 2)
            .map(|i| node(z, i as u32, &[low[2 * i], low[2 * i + 1]].concat()))
            .collect();
        levels.push(next);
    }
    levels
}

/// The root from a leaf and its siblings.
fn climb(mut value: Hash, index: u32, path: &[u8], node: &dyn Fn(u32, u32, &[u8]) -> Hash) -> Hash {
    for (at, sibling) in path.chunks(N).enumerate() {
        let z = at as u32 + 1;
        let x = if (index >> (z - 1)) & 1 == 0 {
            [&value[..], sibling].concat()
        } else {
            [sibling, &value[..]].concat()
        };
        value = node(z, index >> z, &x);
    }
    value
}

// WOTS+C: a one-time key of V chains, at (layer, tree, leaf)

#[allow(clippy::too_many_arguments)]
fn chain(p: &Hash, layer: usize, tree: u64, leaf: u32, i: u32, mut value: Hash, from: u32, to: u32) -> Hash {
    for j in from..to {
        value = th(p, &adrs(layer, tree, CHAIN, leaf, i, j), &value);
    }
    value
}

/// The V digits of what a one-time key signs, 4 bits each, most significant first.
fn digits(p: &Hash, layer: usize, tree: u64, leaf: u32, m: &Hash, counter: &[u8; 4]) -> [u32; V] {
    let h = keccak256(&[p, &adrs(layer, tree, ENCODING, leaf, 0, 0), m, counter]);
    std::array::from_fn(|i| ((h[i / 2] >> if i % 2 == 0 { 4 } else { 0 }) & 15) as u32)
}

fn wots_secrets(p: &Hash, s: &[u8; 32], layer: usize, tree: u64, leaf: u32) -> Vec<Hash> {
    secrets(p, s, V, &adrs(layer, tree, WOTS_PRF, leaf, 0, 0))
}

fn wots_pk(p: &Hash, s: &[u8; 32], layer: usize, tree: u64, leaf: u32) -> Hash {
    let ends: Vec<u8> = wots_secrets(p, s, layer, tree, leaf)
        .into_iter()
        .enumerate()
        .flat_map(|(i, x)| chain(p, layer, tree, leaf, i as u32, x, 0, W - 1))
        .collect();
    th(p, &adrs(layer, tree, WOTS_PK, leaf, 0, 0), &ends)
}

fn wots_sign(p: &Hash, s: &[u8; 32], layer: usize, tree: u64, leaf: u32, m: &Hash) -> Vec<u8> {
    let mut c: u32 = 0;
    let x = loop {
        let x = digits(p, layer, tree, leaf, m, &c.to_be_bytes());
        if x.iter().sum::<u32>() == T {
            break x; // the least counter whose digits sum to T
        }
        c += 1;
    };
    let starts = wots_secrets(p, s, layer, tree, leaf);
    let mut out = c.to_be_bytes().to_vec();
    for i in 0..V {
        out.extend(chain(p, layer, tree, leaf, i as u32, starts[i], 0, x[i]));
    }
    out
}

fn wots_pk_from_sig(p: &Hash, layer: usize, tree: u64, leaf: u32, m: &Hash, sig: &[u8]) -> Option<Hash> {
    let x = digits(p, layer, tree, leaf, m, sig[..4].try_into().unwrap());
    if x.iter().sum::<u32>() != T {
        return None;
    }
    let ends: Vec<u8> = sig[4..]
        .chunks(N)
        .enumerate()
        .flat_map(|(i, v)| chain(p, layer, tree, leaf, i as u32, v.try_into().unwrap(), x[i], W - 1))
        .collect();
    Some(th(p, &adrs(layer, tree, WOTS_PK, leaf, 0, 0), &ends))
}

fn tree_node(p: &Hash, layer: usize, tree: u64) -> impl Fn(u32, u32, &[u8]) -> Hash + '_ {
    move |z, i, x| th(p, &adrs(layer, tree, TREE, 0, z, i), x)
}

// FORS: K trees of 2^A secrets under the leaf (tree, leaf) of the bottom layer; tree c opens its secret indices[c]

fn fors_node(p: &Hash, tree: u64, leaf: u32, c: u32) -> impl Fn(u32, u32, &[u8]) -> Hash + '_ {
    move |z, i, x| th(p, &adrs(0, tree, FORS_TREE, leaf, z, (c << (A as u32 - z)) + i), x)
}

fn fors_sign(p: &Hash, s: &[u8; 32], tree: u64, leaf: u32, indices: &[u32; K]) -> (Hash, Vec<u8>) {
    let mut roots = Vec::with_capacity(K * N);
    let mut sig = Vec::with_capacity(K * (A + 1) * N);
    for (c, &index) in indices.iter().enumerate() {
        let node = fors_node(p, tree, leaf, c as u32);
        let sk = secrets(p, s, 1 << A, &adrs(0, tree, FORS_PRF, leaf, 0, (c as u32) << A)); // the first leaf's address
        let leaves = sk.iter().enumerate().map(|(j, x)| node(0, j as u32, x)).collect();
        let levels = merkle(leaves, &node);
        roots.extend(levels[A][0]);
        sig.extend(sk[index as usize]);
        for (z, level) in levels.iter().enumerate().take(A) {
            sig.extend(level[((index >> z) ^ 1) as usize]);
        }
    }
    (th(p, &adrs(0, tree, FORS_ROOTS, leaf, 0, 0), &roots), sig)
}

fn fors_pk_from_sig(p: &Hash, tree: u64, leaf: u32, indices: &[u32; K], sig: &[u8]) -> Hash {
    let mut roots = Vec::with_capacity(K * N);
    for (c, (&index, opening)) in indices.iter().zip(sig.chunks((A + 1) * N)).enumerate() {
        let node = fors_node(p, tree, leaf, c as u32);
        let first = node(0, index, &opening[..N]);
        roots.extend(climb(first, index, &opening[N..], &node));
    }
    th(p, &adrs(0, tree, FORS_ROOTS, leaf, 0, 0), &roots)
}

fn frame() -> Vec<u8> {
    [&[0x00, 0x28], &CONTEXT[..]].concat() // FIPS 205's framing of a message under a context
}

/// `length` bits of `data` from bit `start`, most significant bit first.
fn bits(data: &[u8], start: usize, length: usize) -> u32 {
    (start..start + length).fold(0, |v, b| (v << 1) | ((data[b / 8] >> (7 - b % 8)) & 1) as u32)
}

/// FIPS 205's H_msg: the leaf of the hypertree (28 bits, bottom layer lowest) and the K FORS indices.
fn digest(r: &Hash, p: &Hash, root: &Hash, m: &[u8]) -> (u32, [u32; K]) {
    let d = keccak256(&[r, p, root, &frame(), m]);
    let indices = std::array::from_fn(|c| bits(&d, A * c, A));
    let index = ((bits(&d, 160, 24) % (1 << 23)) << 5) | (d[23] as u32 % (1 << 5));
    (index, indices)
}

/// (tree, leaf) of the index at a layer.
fn position(index: u32, layer: usize) -> (u64, u32) {
    let e = index >> LAYERS[..layer].iter().sum::<usize>();
    ((e >> LAYERS[layer]) as u64, e & ((1 << LAYERS[layer]) - 1))
}

pub struct SecretKey {
    seed: [u8; 32],
    p: Hash,
    prf: [u8; 32],
    root: Hash,
    profile: usize,
    kept: Vec<Vec<Hash>>,
    surrogates: Vec<Hash>,
}

/// The key of the seed whose signer keeps the first 2^profile leaves of the top tree; the nodes of the rest of the
/// top tree are replaced by surrogates, so the profile changes the public key.
pub fn keygen(seed: &[u8; 32], profile: usize) -> ([u8; 2 * N], SecretKey) {
    assert!(profile == STANDARD || profile == AUTOMATED);
    let o = shake256(&[TAG, &[0u8; 6], &[profile as u8], &adrs(0, 0, KEYS, 0, 0, 0), seed], N + 32);
    let p: Hash = o[..N].try_into().unwrap();
    let prf: [u8; 32] = o[N..].try_into().unwrap();
    let node = tree_node(&p, 2, 0);
    let leaves = (0..1u32 << profile).map(|j| wots_pk(&p, seed, 2, 0, j)).collect();
    let kept = merkle(leaves, &node);
    let surrogates = if profile < LAYERS[2] {
        secrets(&p, seed, LAYERS[2] - profile, &adrs(2, 0, SURROGATE, 0, 0, 0))
    } else {
        vec![]
    };
    let mut root = kept[profile][0];
    for (at, surrogate) in surrogates.iter().enumerate() {
        root = node((profile + 1 + at) as u32, 0, &[&root[..], &surrogate[..]].concat());
    }
    let mut pk = [0u8; 2 * N];
    pk[..N].copy_from_slice(&p);
    pk[N..].copy_from_slice(&root);
    (pk, SecretKey { seed: *seed, p, prf, root, profile, kept, surrogates })
}

/// Adds 1 to a big-endian number, modulo 2^(8 N).
fn increment(x: &mut Hash) {
    for b in x.iter_mut().rev() {
        *b = b.wrapping_add(1);
        if *b != 0 {
            return;
        }
    }
}

pub fn sign(sk: &SecretKey, m: &[u8]) -> Vec<u8> {
    assert_eq!(m.len(), MSG_LEN);
    let p = &sk.p;
    // the randomizer: the first of R0, R0 + 1, R0 + 2, ... (mod 2^(8N)) whose index lands in the kept leaves
    let mut r: Hash = keccak256(&[&sk.prf, p, &frame(), m])[..N].try_into().unwrap();
    let (index, indices) = loop {
        let (index, indices) = digest(&r, p, &sk.root, m);
        if position(index, 2).1 < 1 << sk.profile {
            break (index, indices);
        }
        increment(&mut r);
    };
    let (tree0, leaf0) = position(index, 0);
    let (mut msg, fors) = fors_sign(p, &sk.seed, tree0, leaf0, &indices);
    let mut sig = [&r[..], &fors].concat();
    for (layer, &height) in LAYERS.iter().enumerate() {
        let (tree, leaf) = position(index, layer);
        sig.extend(wots_sign(p, &sk.seed, layer, tree, leaf, &msg));
        if layer < 2 {
            // a lower tree is rebuilt
            let leaves = (0..1u32 << height).map(|j| wots_pk(p, &sk.seed, layer, tree, j)).collect();
            let levels = merkle(leaves, &tree_node(p, layer, tree));
            for (z, level) in levels.iter().enumerate().take(height) {
                sig.extend(level[((leaf >> z) ^ 1) as usize]);
            }
            msg = levels.last().unwrap()[0];
        } else {
            for (z, level) in sk.kept.iter().enumerate().take(sk.profile) {
                sig.extend(level[((leaf >> z) ^ 1) as usize]);
            }
            for surrogate in &sk.surrogates {
                sig.extend(surrogate);
            }
        }
    }
    sig
}

pub fn verify(pk: &[u8], m: &[u8], sig: &[u8]) -> bool {
    if pk.len() != 2 * N || m.len() != MSG_LEN || sig.len() != SIG {
        return false;
    }
    let p: Hash = pk[..N].try_into().unwrap();
    let root: Hash = pk[N..].try_into().unwrap();
    let mut at = N + K * (A + 1) * N;
    let (index, indices) = digest(sig[..N].try_into().unwrap(), &p, &root, m);
    let (tree0, leaf0) = position(index, 0);
    let mut msg = fors_pk_from_sig(&p, tree0, leaf0, &indices, &sig[N..at]);
    for (layer, &height) in LAYERS.iter().enumerate() {
        let (tree, leaf) = position(index, layer);
        match wots_pk_from_sig(&p, layer, tree, leaf, &msg, &sig[at..at + 4 + V * N]) {
            Some(x) => msg = x,
            None => return false,
        }
        at += 4 + V * N;
        msg = climb(msg, leaf, &sig[at..at + height * N], &tree_node(&p, layer, tree));
        at += height * N;
    }
    msg == root
}
