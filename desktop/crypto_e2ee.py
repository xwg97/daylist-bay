"""Zero-knowledge client-side E2EE primitives shared across Windows & Android v2.

Specification (daylist-v2-e2ee):
- MasterKey = PBKDF2-HMAC-SHA256(passphrase_utf8, kdf_salt_bytes, 600_000, 32)
- AuthKey   = HKDF-SHA256(ikm=MasterKey, salt=kdf_salt_bytes, info=b"daylist-v2-auth-key", len=32)
- DataKey   = HKDF-SHA256(ikm=MasterKey, salt=kdf_salt_bytes, info=b"daylist-v2-data-key", len=32)
- Item blob = "v1:" + base64url_nopad(nonce_12 + AES_256_GCM(DataKey, nonce_12, json_utf8, aad=f"{item_id}:{version}"))
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
from dataclasses import dataclass
from typing import Any

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

KDF_ITERATIONS = 600_000
INFO_AUTH = b"daylist-v2-auth-key"
INFO_DATA = b"daylist-v2-data-key"
ENVELOPE_PREFIX = "v1:"


def b64u_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64u_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode(text + pad)


def generate_salt(length: int = 16) -> str:
    return b64u_encode(os.urandom(length))


def generate_key() -> bytes:
    return os.urandom(32)


@dataclass(frozen=True)
class DerivedKeys:
    kdf_salt_b64: str
    auth_proof_b64: str
    data_key: bytes


def derive_keys(passphrase: str, kdf_salt_b64: str, iterations: int = KDF_ITERATIONS) -> DerivedKeys:
    salt = b64u_decode(kdf_salt_b64)
    master = hashlib.pbkdf2_hmac("sha256", passphrase.encode("utf-8"), salt, iterations, dklen=32)
    auth_key = HKDF(
        algorithm=hashes.SHA256(),
        length=32,
        salt=salt,
        info=INFO_AUTH,
    ).derive(master)
    data_key = HKDF(
        algorithm=hashes.SHA256(),
        length=32,
        salt=salt,
        info=INFO_DATA,
    ).derive(master)
    return DerivedKeys(
        kdf_salt_b64=kdf_salt_b64,
        auth_proof_b64=b64u_encode(auth_key),
        data_key=data_key,
    )


def encrypt_json(key: bytes, aad: str, payload: dict[str, Any]) -> str:
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    nonce = os.urandom(12)
    ct = AESGCM(key).encrypt(nonce, raw, aad.encode("utf-8"))
    return ENVELOPE_PREFIX + b64u_encode(nonce + ct)


def decrypt_json(key: bytes, aad: str, blob: str) -> dict[str, Any]:
    if not blob.startswith(ENVELOPE_PREFIX):
        raise ValueError("Unsupported encryption envelope version")
    packed = b64u_decode(blob[len(ENVELOPE_PREFIX):])
    if len(packed) < 12 + 16:
        raise ValueError("Truncated ciphertext")
    nonce, ct = packed[:12], packed[12:]
    raw = AESGCM(key).decrypt(nonce, ct, aad.encode("utf-8"))
    return json.loads(raw.decode("utf-8"))


def encrypt_task(data_key: bytes, item_id: str, version: int, payload: dict[str, Any]) -> str:
    return encrypt_json(data_key, f"{item_id}:{version}", payload)


def decrypt_task(data_key: bytes, item_id: str, version: int, blob: str) -> dict[str, Any]:
    return decrypt_json(data_key, f"{item_id}:{version}", blob)


def encrypt_pair_bundle(pair_key: bytes, bundle: dict[str, Any]) -> str:
    return encrypt_json(pair_key, "daylist-v2-pair", bundle)


def decrypt_pair_bundle(pair_key: bytes, blob: str) -> dict[str, Any]:
    return decrypt_json(pair_key, "daylist-v2-pair", blob)
