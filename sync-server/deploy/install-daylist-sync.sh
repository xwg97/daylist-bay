#!/usr/bin/env bash
# Safe, non-destructive parallel installer for DayList Bay v2 Go sync-server (Ubuntu / Debian systemd).
# Does NOT modify existing CalDAV (daylist.service / daylist-web.service), nginx, docker, or cert timers.
set -euo pipefail

BIN_SRC="${1:-./daylist-sync-linux-amd64}"
PORT="${DAYLIST_SYNC_PORT:-8444}"
TLS_CERT_SRC="${DAYLIST_TLS_CERT_SRC:-}"
TLS_KEY_SRC="${DAYLIST_TLS_KEY_SRC:-}"

if [[ ! -f "$BIN_SRC" ]]; then
  echo "ERROR: Binary not found at $BIN_SRC" >&2
  exit 1
fi

echo "==> [1/6] Creating isolated daylist-sync system user and directories"
id -u daylist-sync >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin daylist-sync
install -d -m 0755 /opt/daylist-sync
install -d -m 0750 -o daylist-sync -g daylist-sync /var/lib/daylist-sync /etc/daylist-sync /var/backups/daylist-sync

echo "==> [2/6] Installing Go binary to /opt/daylist-sync/daylist-sync"
install -m 0755 "$BIN_SRC" /opt/daylist-sync/daylist-sync

echo "==> [3/6] Detecting existing HTTPS certificate (read-only)"
if [[ -z "$TLS_CERT_SRC" || -z "$TLS_KEY_SRC" ]]; then
  # Inspect existing daylist-web.service or /etc/daylist without touching them
  if systemctl cat daylist-web.service >/dev/null 2>&1; then
    WEB_CFG=$(systemctl cat daylist-web.service 2>/dev/null || true)
    CAND_CERT=$(echo "$WEB_CFG" | grep -oE '/[^"'\'' ]+\.(pem|crt)' | head -n1 || true)
    CAND_KEY=$(echo "$WEB_CFG" | grep -oE '/[^"'\'' ]+\.key' | head -n1 || true)
    [[ -n "$CAND_CERT" && -f "$CAND_CERT" ]] && TLS_CERT_SRC="$CAND_CERT"
    [[ -n "$CAND_KEY" && -f "$CAND_KEY" ]] && TLS_KEY_SRC="$CAND_KEY"
  fi
  if [[ -z "$TLS_CERT_SRC" && -f /etc/daylist/cert.pem && -f /etc/daylist/key.pem ]]; then
    TLS_CERT_SRC="/etc/daylist/cert.pem"
    TLS_KEY_SRC="/etc/daylist/key.pem"
  fi
fi

ENV_TLS_LINES=""
if [[ -n "$TLS_CERT_SRC" && -n "$TLS_KEY_SRC" && -f "$TLS_CERT_SRC" && -f "$TLS_KEY_SRC" ]]; then
  echo "    Found existing TLS cert: $TLS_CERT_SRC"
  install -m 0640 -o root -g daylist-sync "$TLS_CERT_SRC" /etc/daylist-sync/cert.pem
  install -m 0640 -o root -g daylist-sync "$TLS_KEY_SRC" /etc/daylist-sync/key.pem
  ENV_TLS_LINES=$'DAYLIST_TLS_CERT=/etc/daylist-sync/cert.pem\nDAYLIST_TLS_KEY=/etc/daylist-sync/key.pem'

  # Hourly sync helper copies renewed cert if mtime changed (Go server hot-reloads with zero downtime)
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
  echo "    No TLS cert auto-detected; binding loopback 127.0.0.1:$PORT (put behind your HTTPS reverse proxy)."
fi

echo "==> [4/6] Writing /etc/daylist-sync/env and systemd unit"
LISTEN_ADDR=$([[ -n "$ENV_TLS_LINES" ]] && echo ":$PORT" || echo "127.0.0.1:$PORT")
cat >/etc/daylist-sync/env <<EOF
DAYLIST_ADDR=$LISTEN_ADDR
DAYLIST_DB=/var/lib/daylist-sync/daylist-sync.db
DAYLIST_ALLOW_REGISTER=true
$ENV_TLS_LINES
EOF
chmod 0640 /etc/daylist-sync/env
chown root:daylist-sync /etc/daylist-sync/env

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
RestartSec=3
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/var/lib/daylist-sync
ReadOnlyPaths=/etc/daylist-sync

[Install]
WantedBy=multi-user.target
EOF

# Daily SQLite backup + hourly cert sync timer
cat >/opt/daylist-sync/backup.sh <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [[ -f /var/lib/daylist-sync/daylist-sync.db ]]; then
  cp -f /var/lib/daylist-sync/daylist-sync.db "/var/backups/daylist-sync/daylist-sync-$(date +%F).db"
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

echo "==> [5/6] Starting daylist-sync.service and maintenance timer"
systemctl daemon-reload
systemctl enable --now daylist-sync.service daylist-sync-maint.timer
sleep 1

echo "==> [6/6] Verifying health and confirming existing services untouched"
systemctl is-active daylist-sync.service
if [[ -n "$ENV_TLS_LINES" ]]; then
  curl -fsSk "https://127.0.0.1:$PORT/healthz" && echo ""
else
  curl -fsS "http://127.0.0.1:$PORT/healthz" && echo ""
fi
for svc in daylist.service daylist-web.service; do
  if systemctl list-unit-files "$svc" >/dev/null 2>&1; then
    echo "    Existing $svc status: $(systemctl is-active "$svc" || true)"
  fi
done
echo "DONE! Next: open TCP $PORT in your cloud security group (if using direct TLS), register your account in DayListBayV2, then set DAYLIST_ALLOW_REGISTER=false in /etc/daylist-sync/env and restart daylist-sync.service."
