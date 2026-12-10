# leanSPHINCS reference vectors

`gen_vectors.py` runs the Python reference signer of [ethereum/lean-sphincs](https://github.com/ethereum/lean-sphincs)
([`evm/sphincs.py`](https://github.com/ethereum/lean-sphincs/blob/1758c48e152ca22317b8e680242301505db44a19/evm/sphincs.py#L204-L260)) and writes test vectors for the Kotlin port. The script has no dependencies besides Python 3.

The vectors are in `shared/src/jvmTest/resources/leansphincs/vectors.txt`: 2 vectors with the STANDARD profile
(`profile=10`), one block of `key=value` hex lines each (`seed`, `profile`, `message`, `publicKey`, `signature`):

| Vector | Seed                          | Message (36 bytes)          |
|--------|-------------------------------|-----------------------------|
| 1      | 32 zero bytes                 | bytes `0x00` to `0x23`      |
| 2      | bytes `0x01` to `0x20`        | `0xab` repeated 36 times    |

Pinned commit: `1758c48e152ca22317b8e680242301505db44a19` (named in the header of `vectors.txt`). The reference may
change for security reasons; an upstream change needs new vectors and an update of the Kotlin port.

## Regenerate

```sh
git clone https://github.com/ethereum/lean-sphincs && git -C lean-sphincs checkout 1758c48e152ca22317b8e680242301505db44a19
python3 -I scripts/leansphincs/gen_vectors.py lean-sphincs/evm/sphincs.py 1758c48e152ca22317b8e680242301505db44a19 vectors.txt
diff vectors.txt shared/src/jvmTest/resources/leansphincs/vectors.txt
```

The reference is pure Python: about 2 minutes per vector. The output must be byte-identical to the checked-in file.

The Kotlin tests read `shared/src/jvmTest/resources/leansphincs/vectors.txt` through the class loader.
