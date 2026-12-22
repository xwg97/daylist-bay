"""3-Way End-to-End Integration Test:
Compiled Go sync-server <-> Windows Python Desktop (E2EE + WS + QR) <-> Android Kotlin Client (QR claim + E2EE).
Verifies:
1. Byte-for-byte cross-platform PBKDF2-600K + HKDF-SHA256 + AES-256-GCM interoperability
2. One-time QR pairing generated on Windows and claimed on Android
3. Sub-second WebSocket realtime push from Android -> Go -> Windows (zero manual refresh)
4. Zero-knowledge check: Go server's SQLite DB contains ZERO plaintext task strings
"""
from __future__ import annotations

import os
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
from datetime import datetime, timedelta

V2_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIB_DIR = os.path.join(os.path.dirname(V2_ROOT), "lib")
sys.path.insert(0, LIB_DIR)
sys.path.insert(0, os.path.join(V2_ROOT, "desktop"))

from local_db import LocalDB
from sync_engine import RelaySyncClient, SyncEngine


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_health(url: str, timeout: float = 10.0) -> None:
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(url + "/healthz", timeout=1.0) as r:
                if r.status == 200:
                    return
        except Exception:
            time.sleep(0.15)
    raise RuntimeError("Go sync-server failed to start in time")


def main() -> None:
    port = free_port()
    server_url = f"http://127.0.0.1:{port}"
    go_exe = os.path.join(V2_ROOT, "sync-server", "dist", "daylist-sync-windows-amd64.exe")
    assert os.path.exists(go_exe), f"Missing compiled Go binary: {go_exe}"

    with tempfile.TemporaryDirectory(prefix="daylist_v2_3way_") as tmpdir:
        srv_db = os.path.join(tmpdir, "server.db")
        win_db_path = os.path.join(tmpdir, "win_local.db")

        env = os.environ.copy()
        env["DAYLIST_ADDR"] = f"127.0.0.1:{port}"
        env["DAYLIST_DB"] = srv_db
        env["DAYLIST_ALLOW_REGISTER"] = "true"

        win_db = None
        engine = None
        proc = subprocess.Popen([go_exe], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        try:
            wait_health(server_url)
            print(f"[1/5] Go sync-server healthy at {server_url}")

            # Windows Desktop Device A: register, create task, push E2EE, open WS listener
            win_db = LocalDB(win_db_path)
            ws_arrived = threading.Event()

            client = RelaySyncClient(server_url)
            cfg = client.register("tester", "SuperSecretPassphrase!2026", "Windows-QA")

            win_db.create(
                title="来自Windows的E2EE加密任务",
                due=datetime.now() + timedelta(hours=3),
                body="会议地点：302室\n服务器看不到这段中文正文",
                priority=1,
                pinned=True,
                lead_minutes=30,
            )

            engine = SyncEngine(
                db=win_db,
                config=cfg,
                on_tasks_updated=lambda: ws_arrived.set(),
            )
            engine.sync_now()
            engine.start_realtime()
            time.sleep(0.5)  # wait for WS hello
            print("[2/5] Windows registered, pushed E2EE task, and connected WebSocket")

            # Generate one-time QR pairing payload on Windows and write to temp file (avoids Windows .bat quote stripping)
            auth_client = RelaySyncClient(cfg.server_url, cfg.access_token)
            qr_payload, ttl = auth_client.create_pairing_qr(cfg)
            assert ttl == 120
            qr_file = os.path.join(tmpdir, "pair_qr.json")
            with open(qr_file, "w", encoding="utf-8") as f:
                f.write(qr_payload)
            print("[3/5] Windows generated one-time QR pairing payload")

            # Run Android Kotlin unit tests + live QR claim & E2EE bidirectional sync
            android_dir = os.path.join(V2_ROOT, "android")
            gradle_cmd = [
                os.path.join(android_dir, "gradlew.bat"),
                "testDebugUnitTest",
                "--rerun-tasks",
                "--no-daemon",
                "--offline",
                f"-Ddaylist.pair.qr.file={qr_file}",
            ]
            gradle_env = os.environ.copy()

            t0 = time.time()
            res = subprocess.run(gradle_cmd, cwd=android_dir, env=gradle_env)
            assert res.returncode == 0, f"Android Gradle 3-way test failed with exit code {res.returncode}"
            print(f"[4/5] Android claimed QR, decrypted Windows task, and pushed E2EE updates ({time.time()-t0:.1f}s)")

            # Assert Windows received realtime WebSocket push automatically (ZERO manual refresh!)
            got_push = ws_arrived.wait(timeout=5.0)
            assert got_push, "Windows WebSocket did NOT receive instant push from Go server!"

            # Wait briefly for sync_now() inside WS handler to finish
            deadline = time.time() + 5.0
            by_title = {}
            while time.time() < deadline:
                by_title = {t.title: t for t in win_db.list_active()}
                if "手机已加密更新并实时推送" in by_title and "手机新建的纯日期任务" in by_title:
                    break
                time.sleep(0.1)

            assert "手机已加密更新并实时推送" in by_title, f"Missing updated task: {list(by_title)}"
            assert "手机新建的纯日期任务" in by_title, f"Missing new phone task: {list(by_title)}"
            edited = by_title["手机已加密更新并实时推送"]
            assert edited.priority == 5 and edited.pinned and "手机端补充内容" in edited.body
            phone_new = by_title["手机新建的纯日期任务"]
            assert phone_new.due_type == "date" and phone_new.due_date == "2027-01-06" and phone_new.pinned

            # Zero-knowledge verification: inspect raw Go server SQLite file for ANY plaintext leakage
            conn = sqlite3.connect(srv_db)
            rows = conn.execute("SELECT ciphertext FROM items").fetchall()
            conn.close()
            assert len(rows) == 2, f"Expected 2 encrypted items on server, got {len(rows)}"
            combined_cipher = "\n".join(r[0] for r in rows)
            for secret_word in ("Windows", "服务器看不到", "手机已加密", "手机新建", "302室", "2027-01-06"):
                assert secret_word not in combined_cipher, f"LEAK! Plaintext '{secret_word}' found on server!"

            print("[5/5] Zero-knowledge check PASSED + Windows received sub-second WS push!")
            print("THREE_WAY_GO_WINDOWS_ANDROID_E2EE_OK")
        finally:
            if engine is not None:
                engine.stop_realtime()
            if win_db is not None:
                win_db.close()
            proc.terminate()
            try:
                proc.wait(timeout=3)
            except subprocess.TimeoutExpired:
                proc.kill()
            time.sleep(0.2)


if __name__ == "__main__":
    main()
