"""Writes leanSPHINCS test vectors with the Python reference signer of ethereum/lean-sphincs (evm/sphincs.py).

Reference keygen/sign/verify (pinned commit):
https://github.com/ethereum/lean-sphincs/blob/1758c48e152ca22317b8e680242301505db44a19/evm/sphincs.py#L204-L260

Usage: python3 -I gen_vectors.py <path to evm/sphincs.py> <lean-sphincs commit> <output file>
Each vector is a block of `key=value` lines (hex values), blocks separated by an empty line.
"""
import importlib.util
import sys
import time

spec = importlib.util.spec_from_file_location("sphincs", sys.argv[1])
s = importlib.util.module_from_spec(spec)
spec.loader.exec_module(s)

CASES = [(bytes(32), bytes(range(36))), (bytes(range(1, 33)), bytes([0xAB]) * 36)]

blocks = [f"# leanSPHINCS vectors from ethereum/lean-sphincs@{sys.argv[2]} evm/sphincs.py, profile STANDARD"]
for seed, msg in CASES:
    start = time.time()
    pk, sk = s.keygen(seed, s.STANDARD)
    keygen = time.time()
    sig = s.sign(sk, msg)
    signed = time.time()
    assert s.verify(pk, msg, sig)
    verified = time.time()
    print(f"python: keygen {keygen - start:.1f} s, sign {signed - keygen:.1f} s, verify {verified - signed:.2f} s", flush=True)
    blocks.append(
        "\n".join(
            [
                f"seed={seed.hex()}",
                f"profile={s.STANDARD}",
                f"message={msg.hex()}",
                f"publicKey={pk.hex()}",
                f"signature={sig.hex()}",
            ]
        )
    )
with open(sys.argv[3], "w") as out:
    out.write("\n\n".join(blocks) + "\n")
