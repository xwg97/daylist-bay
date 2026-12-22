"""Pluggable 3-mode Local-First E2EE sync engine for DayList Bay v2:
1. offline - pure local SQLite, zero network traffic
2. relay   - DayList Go E2EE sync-server (REST incremental + WebSocket sub-second push + QR pairing)
3. webdav  - Jianguoyun / Nextcloud / Generic WebDAV with per-device AES-256-GCM encrypted snapshots
"""
from __future__ import annotations

import asyncio
import json
import os
import threading
import time
import urllib.parse
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from typing import Callable

import requests
import websockets

from crypto_e2ee import (
    b64u_decode,
    b64u_encode,
    decrypt_json,
    decrypt_pair_bundle,
    decrypt_task,
    derive_keys,
    encrypt_json,
    encrypt_pair_bundle,
    encrypt_task,
    generate_key,
    generate_salt,
)
from local_db import LocalDB, TaskRecord, now_ms


@dataclass
class SyncConfig:
    mode: str = "offline"  # "offline" | "relay" | "webdav"
    # Relay fields
    server_url: str = ""
    username: str = ""
    access_token: str = ""
    kdf_salt_b64: str = ""
    data_key_b64: str = ""
    # WebDAV fields
    webdav_url: str = ""
    webdav_user: str = ""
    webdav_pass: str = ""

    def to_dict(self) -> dict:
        return self.__dict__.copy()

    @classmethod
    def from_dict(cls, d: dict) -> "SyncConfig":
        valid = {k: d[k] for k in cls.__dataclass_fields__ if k in d}
        return cls(**valid)

    @property
    def is_relay_ready(self) -> bool:
        return self.mode == "relay" and bool(self.server_url and self.access_token and self.data_key_b64)

    @property
    def is_webdav_ready(self) -> bool:
        return self.mode == "webdav" and bool(self.webdav_url and self.webdav_user and self.webdav_pass and self.data_key_b64)


class SyncError(Exception):
    pass


class RelaySyncClient:
    def __init__(self, server_url: str, access_token: str = ""):
        self.base_url = server_url.strip().rstrip("/")
        if not (self.base_url.startswith("https://") or self.base_url.startswith("http://127.0.0.1") or self.base_url.startswith("http://localhost")):
            raise SyncError("同步服务地址必须使用 HTTPS")
        self.token = access_token
        self.session = requests.Session()

    def _headers(self) -> dict[str, str]:
        h = {"Content-Type": "application/json"}
        if self.token:
            h["Authorization"] = f"Bearer {self.token}"
        return h

    def _request(self, method: str, path: str, body: dict | None = None) -> dict:
        url = self.base_url + path
        r = self.session.request(method, url, json=body, headers=self._headers(), timeout=(6, 15))
        try:
            data = r.json()
        except Exception:
            data = {"error": r.text[:160]}
        if r.status_code >= 400:
            raise SyncError(data.get("error") or f"HTTP {r.status_code}")
        return data

    def register(self, username: str, passphrase: str, device_name: str = "Windows 日笺") -> SyncConfig:
        salt = generate_salt(16)
        keys = derive_keys(passphrase, salt)
        res = self._request(
            "POST",
            "/v1/auth/register",
            {
                "username": username.strip(),
                "kdf_salt": keys.kdf_salt_b64,
                "auth_proof": keys.auth_proof_b64,
                "device_name": device_name,
            },
        )
        return SyncConfig(
            mode="relay",
            server_url=self.base_url,
            username=res["username"],
            access_token=res["access_token"],
            kdf_salt_b64=res["kdf_salt"],
            data_key_b64=b64u_encode(keys.data_key),
        )

    def login(self, username: str, passphrase: str, device_name: str = "Windows 日笺") -> SyncConfig:
        ch = self._request("POST", "/v1/auth/challenge", {"username": username.strip()})
        salt = ch["kdf_salt"]
        keys = derive_keys(passphrase, salt)
        res = self._request(
            "POST",
            "/v1/auth/login",
            {
                "username": username.strip(),
                "auth_proof": keys.auth_proof_b64,
                "device_name": device_name,
            },
        )
        return SyncConfig(
            mode="relay",
            server_url=self.base_url,
            username=res["username"],
            access_token=res["access_token"],
            kdf_salt_b64=res["kdf_salt"],
            data_key_b64=b64u_encode(keys.data_key),
        )

    def create_pairing_qr(self, cfg: SyncConfig) -> tuple[str, int]:
        pair_key = generate_key()
        bundle = {
            "username": cfg.username,
            "kdf_salt_b64": cfg.kdf_salt_b64,
            "data_key_b64": cfg.data_key_b64,
        }
        enc = encrypt_pair_bundle(pair_key, bundle)
        res = self._request("POST", "/v1/pair/create", {"encrypted_bundle": enc})
        qr_payload = json.dumps(
            {
                "v": 2,
                "mode": "relay",
                "server": cfg.server_url,
                "pair_id": res["pair_id"],
                "pair_key": b64u_encode(pair_key),
            },
            separators=(",", ":"),
        )
        return qr_payload, int(res.get("expires_in", 120))

    def claim_pairing_qr(self, qr_json: str, device_name: str = "DayList Device") -> SyncConfig:
        obj = json.loads(qr_json)
        if obj.get("mode") != "relay":
            raise SyncError("不是日笺实时同步配对码")
        pair_key = b64u_decode(obj["pair_key"])
        res = self._request(
            "POST",
            "/v1/pair/claim",
            {"pair_id": obj["pair_id"], "device_name": device_name},
        )
        bundle = decrypt_pair_bundle(pair_key, res["encrypted_bundle"])
        return SyncConfig(
            mode="relay",
            server_url=obj["server"].rstrip("/"),
            username=res["username"],
            access_token=res["access_token"],
            kdf_salt_b64=bundle["kdf_salt_b64"],
            data_key_b64=bundle["data_key_b64"],
        )

    def pull(self, since: int) -> dict:
        return self._request("GET", f"/v1/sync/pull?since={since}&limit=500")

    def push(self, changes: list[dict]) -> dict:
        return self._request("POST", "/v1/sync/push", {"changes": changes})

    def list_devices(self) -> tuple[str, list[dict]]:
        res = self._request("GET", "/v1/devices")
        return str(res.get("current_device_id") or ""), list(res.get("devices") or [])

    def delete_device(self, device_id: str) -> bool:
        safe_id = urllib.parse.quote(device_id, safe="")
        res = self._request("DELETE", f"/v1/devices/{safe_id}")
        return bool(res.get("deleted", True))


class WebDavE2EEClient:
    """Lock-free per-device encrypted snapshot sync for Jianguoyun / Nextcloud / WebDAV."""

    def __init__(self, base_url: str, username: str, password: str, data_key: bytes):
        self.base_url = base_url.strip().rstrip("/") + "/"
        if not (self.base_url.startswith("https://") or self.base_url.startswith("http://127.0.0.1")):
            raise SyncError("WebDAV 地址必须使用 HTTPS")
        self.auth = (username, password)
        self.data_key = data_key
        self.session = requests.Session()

    def _ensure_dirs(self) -> None:
        for url in (self.base_url, self.base_url + "devices/"):
            r = self.session.request("MKCOL", url, auth=self.auth, timeout=(6, 12))
            if r.status_code not in (200, 201, 204, 301, 405, 409):
                raise SyncError(f"无法创建 WebDAV 目录（HTTP {r.status_code}）")

    def test_connection(self) -> None:
        self._ensure_dirs()

    def sync(self, db: LocalDB) -> bool:
        self._ensure_dirs()
        devices_url = self.base_url + "devices/"
        prop_body = b'<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>'
        r = self.session.request(
            "PROPFIND",
            devices_url,
            headers={"Depth": "1", "Content-Type": "application/xml"},
            data=prop_body,
            auth=self.auth,
            timeout=(6, 15),
        )
        if r.status_code not in (200, 207):
            raise SyncError(f"读取 WebDAV 目录失败（HTTP {r.status_code}）")

        known_etags: dict[str, str] = json.loads(db.get_meta("webdav_etags", "{}") or "{}")
        changed = False
        my_file = f"{db.device_id}.json.enc"

        root = ET.fromstring(r.content)
        for resp in root.findall("{DAV:}response"):
            href = resp.findtext("{DAV:}href") or ""
            etag = (resp.findtext(".//{DAV:}getetag") or "").strip()
            if not href.endswith(".json.enc") or href.endswith("/" + my_file) or href == my_file:
                continue
            if etag and known_etags.get(href) == etag:
                continue
            file_url = urllib.parse.urljoin(devices_url, href)
            dl = self.session.get(file_url, auth=self.auth, timeout=(6, 20))
            if dl.status_code != 200:
                continue
            payload = decrypt_json(self.data_key, "daylist-v2-webdav-snapshot", dl.text.strip())
            for item in payload.get("items", []):
                rec = TaskRecord.from_payload(
                    item,
                    version=int(item.get("version", 1)),
                    base_version=int(item.get("version", 1)),
                    dirty=False,
                )
                if db.merge_webdav_record(rec):
                    changed = True
            if etag:
                known_etags[href] = etag

        db.set_meta("webdav_etags", json.dumps(known_etags))

        # Upload our device's encrypted snapshot whenever local dirty or first time
        dirty_items = db.get_dirty()
        if dirty_items or not db.get_meta("webdav_pushed_once"):
            all_tasks = db.list_all_including_deleted()
            snap = {
                "device_id": db.device_id,
                "exported_millis": now_ms(),
                "items": [{**t.to_payload(), "version": t.version} for t in all_tasks],
            }
            blob = encrypt_json(self.data_key, "daylist-v2-webdav-snapshot", snap)
            up = self.session.put(
                devices_url + my_file,
                data=blob.encode("utf-8"),
                headers={"Content-Type": "text/plain; charset=utf-8"},
                auth=self.auth,
                timeout=(6, 20),
            )
            if up.status_code not in (200, 201, 204):
                raise SyncError(f"上传 WebDAV 密文失败（HTTP {up.status_code}）")
            for t in dirty_items:
                db.mark_synced(t.id, t.version)
            db.set_meta("webdav_pushed_once", "1")

        return changed


class SyncEngine:
    """Coordinates LocalDB with Relay (REST + WebSocket realtime) or WebDAV E2EE."""

    def __init__(
        self,
        db: LocalDB,
        config: SyncConfig,
        on_tasks_updated: Callable[[], None] | None = None,
        on_status: Callable[[str, bool, bool], None] | None = None,
    ):
        self.db = db
        self.config = config
        self.on_tasks_updated = on_tasks_updated
        self.on_status = on_status  # (message, is_error, ws_connected)
        self._sync_lock = threading.Lock()
        self._stop_ws = threading.Event()
        self._ws_thread: threading.Thread | None = None
        self._ws_connected = False

    def _emit_status(self, msg: str, is_error: bool = False) -> None:
        if self.on_status:
            self.on_status(msg, is_error, self._ws_connected)

    def update_config(self, config: SyncConfig) -> None:
        self.stop_realtime()
        self.config = config
        if config.is_relay_ready:
            self.start_realtime()
            self.sync_async()
        elif config.is_webdav_ready:
            self.sync_async()
        else:
            self._emit_status("本机离线", False)

    def start_realtime(self) -> None:
        if not self.config.is_relay_ready:
            return
        self.stop_realtime()
        self._stop_ws.clear()
        self._ws_thread = threading.Thread(target=self._ws_runner, daemon=True)
        self._ws_thread.start()

    def stop_realtime(self) -> None:
        self._stop_ws.set()
        self._ws_connected = False

    def sync_async(self) -> None:
        threading.Thread(target=self.sync_now, daemon=True).start()

    def sync_now(self) -> bool:
        if self.config.mode == "offline":
            self._emit_status("本机离线", False)
            return False

        with self._sync_lock:
            try:
                if self.config.is_relay_ready:
                    changed = self._sync_relay()
                    self._emit_status("实时已连接" if self._ws_connected else "已同步", False)
                elif self.config.is_webdav_ready:
                    data_key = b64u_decode(self.config.data_key_b64)
                    client = WebDavE2EEClient(
                        self.config.webdav_url,
                        self.config.webdav_user,
                        self.config.webdav_pass,
                        data_key,
                    )
                    changed = client.sync(self.db)
                    self._emit_status("网盘已同步", False)
                else:
                    return False

                if changed and self.on_tasks_updated:
                    self.on_tasks_updated()
                return changed
            except Exception as ex:
                self._emit_status(str(ex)[:64] or "同步异常", True)
                return False

    def _sync_relay(self, _depth: int = 0) -> bool:
        client = RelaySyncClient(self.config.server_url, self.config.access_token)
        data_key = b64u_decode(self.config.data_key_b64)
        changed = False

        # 1. Pull incremental changes since last cursor
        while True:
            cursor = self.db.sync_cursor
            res = client.pull(cursor)
            items = res.get("items") or []
            for it in items:
                dec = decrypt_task(data_key, it["item_id"], int(it["version"]), it["ciphertext"])
                rec = TaskRecord.from_payload(
                    dec,
                    version=int(it["version"]),
                    base_version=int(it["version"]),
                    dirty=False,
                )
                if it.get("deleted") and rec.deleted_millis is None:
                    rec.deleted_millis = int(it.get("updated_at") or now_ms())
                if self.db.apply_remote(rec):
                    changed = True
            self.db.sync_cursor = int(res.get("cursor", cursor))
            if not res.get("has_more"):
                break

        # 2. Push dirty local changes
        dirty = self.db.get_dirty()
        if dirty:
            had_conflicts = False
            made_progress = False
            for offset in range(0, len(dirty), 200):
                batch = []
                for t in dirty[offset:offset + 200]:
                    ct = encrypt_task(data_key, t.id, t.version, t.to_payload())
                    batch.append(
                        {
                            "item_id": t.id,
                            "base_version": t.base_version,
                            "version": t.version,
                            "deleted": t.is_deleted,
                            "ciphertext": ct,
                        }
                    )
                push_res = client.push(batch)
                accepted = push_res.get("accepted") or []
                for acc in accepted:
                    self.db.mark_synced(acc["item_id"], int(acc["version"]))
                conflicts = push_res.get("conflicts") or []
                had_conflicts |= bool(conflicts)
                made_progress |= bool(accepted) or bool(conflicts)
                for conf in conflicts:
                    if conf.get("ciphertext"):
                        dec = decrypt_task(
                            data_key,
                            conf["item_id"],
                            int(conf["server_version"]),
                            conf["ciphertext"],
                        )
                        rec = TaskRecord.from_payload(
                            dec,
                            version=int(conf["server_version"]),
                            base_version=int(conf["server_version"]),
                            dirty=False,
                        )
                        if self.db.apply_remote(rec):
                            changed = True
            # If conflicts spawned copies or follow-up local edits raced during push, sync again
            if (had_conflicts or (made_progress and self.db.get_dirty())) and _depth < 3:
                changed = self._sync_relay(_depth + 1) or changed
        return changed

    def _ws_runner(self) -> None:
        asyncio.run(self._ws_loop())

    async def _ws_loop(self) -> None:
        backoff = 1.0
        while not self._stop_ws.is_set() and self.config.is_relay_ready:
            ws_base = self.config.server_url.replace("https://", "wss://").replace("http://", "ws://")
            ws_url = f"{ws_base}/v1/ws?token={urllib.parse.quote(self.config.access_token)}"
            try:
                async with websockets.connect(ws_url, ping_interval=25, ping_timeout=15) as ws:
                    self._ws_connected = True
                    backoff = 1.0
                    self._emit_status("实时已连接", False)
                    while not self._stop_ws.is_set():
                        try:
                            raw = await asyncio.wait_for(ws.recv(), timeout=5.0)
                        except asyncio.TimeoutError:
                            continue
                        evt = json.loads(raw)
                        etype = evt.get("type")
                        seq = int(evt.get("seq") or 0)
                        if etype in ("hello", "changed") and seq > self.db.sync_cursor:
                            self.sync_async()
            except Exception:
                self._ws_connected = False
                if not self._stop_ws.is_set():
                    self._emit_status("重连中…", False)
                    for _ in range(int(backoff * 5)):
                        if self._stop_ws.is_set():
                            break
                        await asyncio.sleep(0.2)
                    backoff = min(30.0, backoff * 2)
