"""OS-protected credential storage for Windows (DPAPI) with cross-platform fallback."""
from __future__ import annotations

import ctypes
import json
import os
import pathlib
import sys


def _dpapi_protect(data: bytes) -> bytes:
    class Blob(ctypes.Structure):
        _fields_ = [("size", ctypes.c_uint32), ("data", ctypes.c_void_p)]

    buf = ctypes.create_string_buffer(data)
    inp = Blob(len(data), ctypes.addressof(buf))
    out = Blob()
    if not ctypes.windll.crypt32.CryptProtectData(
        ctypes.byref(inp), "DayListBayV2", None, None, None, 1, ctypes.byref(out)
    ):
        raise OSError("Windows DPAPI CryptProtectData failed")
    try:
        return ctypes.string_at(out.data, out.size)
    finally:
        ctypes.windll.kernel32.LocalFree(ctypes.c_void_p(out.data))


def _dpapi_unprotect(data: bytes) -> bytes:
    class Blob(ctypes.Structure):
        _fields_ = [("size", ctypes.c_uint32), ("data", ctypes.c_void_p)]

    buf = ctypes.create_string_buffer(data)
    inp = Blob(len(data), ctypes.addressof(buf))
    out = Blob()
    if not ctypes.windll.crypt32.CryptUnprotectData(
        ctypes.byref(inp), None, None, None, None, 1, ctypes.byref(out)
    ):
        raise OSError("Windows DPAPI CryptUnprotectData failed")
    try:
        return ctypes.string_at(out.data, out.size)
    finally:
        ctypes.windll.kernel32.LocalFree(ctypes.c_void_p(out.data))


def save_secret_json(path: pathlib.Path, obj: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
    blob = _dpapi_protect(raw) if sys.platform == "win32" else raw
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_bytes(blob)
    os.replace(tmp, path)


def load_secret_json(path: pathlib.Path) -> dict:
    if not path.exists():
        return {}
    try:
        blob = path.read_bytes()
        raw = _dpapi_unprotect(blob) if sys.platform == "win32" else blob
        obj = json.loads(raw.decode("utf-8"))
        return obj if isinstance(obj, dict) else {}
    except Exception:
        return {}
