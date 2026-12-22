#!/usr/bin/env bash
# Safe, non-destructive parallel installer for DayList Bay v2 Go sync-server (Ubuntu / Debian systemd).
# Guarantees:
# - Checks target port availability first; aborts immediately if another service uses it.
# - NEVER modifies existing daylist.service, daylist-web.service, nginx, docker, firewall, or cert timers.
set -euo pipefail

BIN_SRC="${1:-./daylist-sync-linux-amd64}"
PORT="${DAYLIST_SYNC_PORT:-8444}"
TLS_CERT_SRC="${DAYLIST_TLS_CERT_SRC:-}"
TLS_KEY_SRC="${DAYLIST_TLS_KEY_SRC:-}"

if [[ ! -f "$BIN_SRC" ]]; then
  echo "ERROR: Binary not found at $BIN_SRC" >&2
  exit 1
fi

echo "==> [1/7] Checking port $PORT is free (protecting all running services)"
if ss -tlnH 2>/dev/null | awk '{print $4}' | grep -qE "(^|:|\.)(${PORT})$"; then
  if systemctl is-active --quiet daylist-sync.service 2>/dev/null; then
    echo "    Port $PORT is currently held by existing daylist-sync.service (in-place upgrade)."
  else
    echo "ERROR: Port $PORT is already in use by another process! Aborting without making changes." >&2
    ss -tlnp 2>/dev/null | grep -E "[:.]${PORT}\b" || true
    exit 2
  fi
fi

echo "==> [2/7] Creating isolated daylist-sync system user and directories"
id -u daylist-sync >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin daylist-sync
install -d -m 0755 /opt/daylist-sync
install -d -m 0750 -o daylist-sync -g daylist-sync /var/lib/daylist-sync
install -d -m 0750 -o root -g daylist-sync /etc/daylist-sync
install -d -m 0700 /var/backups/daylist-sync

echo "==> [3/7] Detecting existing HTTPS certificate (strictly read-only)"
try_cert_pair() {
  local c="$1" k="$2"
  if [[ -n "$c" && -n "$k" && -f "$c" && -f "$k" ]]; then
    if command -v openssl >/dev/null 2>&1; then
      if openssl x509 -in "$c" -noout >/dev/null 2>&1 && openssl pkey -in "$k" -noout >/dev/null 2>&1; then
        TLS_CERT_SRC="$c"
        TLS_KEY_SRC="$k"
        return 0
      fi
    else
      TLS_CERT_SRC="$c"
      TLS_KEY_SRC="$k"
      return 0
    fi
  fi
  return 1
}

if [[ -z "$TLS_CERT_SRC" || -z "$TLS_KEY_SRC" ]]; then
  # 1. Check /etc/daylist standard filenames
  try_cert_pair /etc/daylist/fullchain.pem /etc/daylist/privkey.pem || \
  try_cert_pair /etc/daylist/cert.pem /etc/daylist/key.pem || \
  try_cert_pair /etc/daylist/tls.crt /etc/daylist/tls.key || true

  # 2. Inspect daylist-web.service and /etc/daylist configs (read-only) for cert/key paths
  if [[ -z "$TLS_CERT_SRC" || -z "$TLS_KEY_SRC" ]]; then
    SCAN_TEXT=""
    if systemctl cat daylist-web.service >/dev/null 2>&1; then
      SCAN_TEXT+=$'\n'$(systemctl cat daylist-web.service 2>/dev/null || true)
    fi
    if [[ -d /etc/daylist ]]; then
      SCAN_TEXT+=$'\n'$(grep -rhoE '/[^"'\'' ;]+\.(pem|crt|cer|key)' /etc/daylist /opt/daylist 2>/dev/null | head -n 40 || true)
    fi
    PATHS=$(echo "$SCAN_TEXT" | grep -oE '/[^"'\'' ;]+\.(pem|crt|cer|key)' | sort -u || true)
    CAND_C=""
    CAND_K=""
    for p in $PATHS; do
      [[ -f "$p" ]] || continue
      if [[ -z "$CAND_K" ]] && openssl pkey -in "$p" -noout >/dev/null 2>&1 && ! openssl x509 -in "$p" -noout >/dev/null 2>&1; then
        CAND_K="$p"
      elif [[ -z "$CAND_C" ]] && openssl x509 -in "$p" -noout >/dev/null 2>&1; then
        CAND_C="$p"
      fi
    done
    try_cert_pair "$CAND_C" "$CAND_K" || true
  fi
fi

echo "==> [4/7] Installing Go binary to /opt/daylist-sync/daylist-sync"
if systemctl is-active --quiet daylist-sync.service 2>/dev/null; then
  systemctl stop daylist-sync.service
fi
install -m 0755 "$BIN_SRC" /opt/daylist-sync/daylist-sync

ENV_TLS_LINES=""
if [[ -n "$TLS_CERT_SRC" && -n "$TLS_KEY_SRC" ]]; then
  echo "    Reusing existing verified TLS cert pair (read-only copy):"
  echo "      CERT: $TLS_CERT_SRC"
  echo "      KEY : $TLS_KEY_SRC"
  install -m 0640 -o root -g daylist-sync "$TLS_CERT_SRC" /etc/daylist-sync/cert.pem
  install -m 0640 -o root -g daylist-sync "$TLS_KEY_SRC" /etc/daylist-sync/key.pem
  ENV_TLS_LINES=$'DAYLIST_TLS_CERT=/etc/daylist-sync/cert.pem\nDAYLIST_TLS_KEY=/etc/daylist-sync/key.pem'

  cat >/opt/daylist-sync/sync-cert.sh <<EOF
#!/usr/bin/env bash
set -euo pipefail
if [[ "$TLS_CERT_SRC" -nt /etc/daylist-sync/cert.pem || "$TLS_KEY_SRC" -nt /etc/daylist-sync/key.pem ]]; then
  install -m 0640 -o root -g daylist-sync "$TLS_CERT_SRC" /etc/daylist-sync/cert.pem
  install -m 0640 -o root -g daylist-sync "$TLS_KEY_SRC" /etc/daylist-sync/key.pem
fi
EOF
  chmod 0750 /opt/daylist-sync/sync-cert.sh
else
  echo "    No TLS cert auto-detected; binding loopback 127.0.0.1:$PORT only."
  echo "    (You can re-run with DAYLIST_TLS_CERT_SRC=/path/cert DAYLIST_TLS_KEY_SRC=/path/key)"
fi

echo "==> [5/7] Writing /etc/daylist-sync/env and isolated systemd unit"
LISTEN_ADDR=$([[ -n "$ENV_TLS_LINES" ]] && echo ":$PORT" || echo "127.0.0.1:$PORT")
if [[ -f /etc/daylist-sync/env ]]; then
  echo "    Preserving existing /etc/daylist-sync/env"
else
  cat >/etc/daylist-sync/env <<EOF
DAYLIST_ADDR=$LISTEN_ADDR
DAYLIST_DB=/var/lib/daylist-sync/daylist-sync.db
DAYLIST_ALLOW_REGISTER=false
$ENV_TLS_LINES
EOF
  chmod 0640 /etc/daylist-sync/env
  chown root:daylist-sync /etc/daylist-sync/env
fi

cat >/etc/systemd/system/daylist-sync.service <<'EOF'
[Unit]
Description=DayList Bay v2 E2EE Realtime Sync Server (Go)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=daylist-sync
Group=daylist-sync
EnvironmentFile=/etc/daylist-sync/env
ExecStart=/opt/daylist-sync/daylist-sync
Restart=on-failure
RestartSec=5
CPUQuota=35%
MemoryMax=192M
TasksMax=64
UMask=0077
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/var/lib/daylist-sync
ReadOnlyPaths=/etc/daylist-sync

[Install]
WantedBy=multi-user.target
EOF

cat >/opt/daylist-sync/backup.sh <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [[ -f /var/lib/daylist-sync/daylist-sync.db ]]; then
  umask 077
  python3 - <<'PY'
import sqlite3, datetime, os
dest = '/var/backups/daylist-sync/daylist-sync-' + datetime.date.today().isoformat() + '.db'
tmp = dest + '.tmp'
for extra in (tmp, tmp + '-wal', tmp + '-shm'):
    if os.path.exists(extra):
        os.remove(extra)
src = sqlite3.connect('file:/var/lib/daylist-sync/daylist-sync.db?mode=ro', uri=True)
dst = sqlite3.connect(tmp)
src.backup(dst)
dst.execute('PRAGMA journal_mode=DELETE')
assert dst.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
dst.close()
src.close()
os.replace(tmp, dest)
for extra in (tmp + '-wal', tmp + '-shm', dest + '-wal', dest + '-shm'):
    if os.path.exists(extra):
        os.remove(extra)
PY
  find /var/backups/daylist-sync -name 'daylist-sync-*.db' -mtime +14 -delete
fi
if [[ -x /opt/daylist-sync/sync-cert.sh ]]; then
  /opt/daylist-sync/sync-cert.sh
fi
EOF
chmod 0750 /opt/daylist-sync/backup.sh

cat >/etc/systemd/system/daylist-sync-maint.service <<'EOF'
[Unit]
Description=DayList Bay v2 cert sync and daily DB backup
[Service]
Type=oneshot
ExecStart=/opt/daylist-sync/backup.sh
EOF

cat >/etc/systemd/system/daylist-sync-maint.timer <<'EOF'
[Unit]
Description=Hourly DayList Bay v2 maintenance timer
[Timer]
OnCalendar=hourly
Persistent=true
[Install]
WantedBy=timers.target
EOF

echo "==> [6/7] Starting daylist-sync.service and maintenance timer"
systemctl daemon-reload
systemctl enable --now daylist-sync.service daylist-sync-maint.timer
sleep 1

echo "==> [7/7] Verifying health and confirming all existing services are untouched"
systemctl is-active daylist-sync.service
if [[ -n "$ENV_TLS_LINES" ]]; then
  curl -fsSk "https://127.0.0.1:$PORT/healthz" && echo ""
else
  curl -fsS "http://127.0.0.1:$PORT/healthz" && echo ""
fi
for svc in daylist.service daylist-web.service nginx docker; do
  if systemctl list-unit-files "${svc}.service" >/dev/null 2>&1 || systemctl list-unit-files "$svc" >/dev/null 2>&1; then
    echo "    Existing $svc: $(systemctl is-active "$svc" 2>/dev/null || true)"
  fi
done
echo "ALL DONE! Memory used by daylist-sync:"
ps -o pid,rss,vsz,cmd -C daylist-sync 2>/dev/null || true
