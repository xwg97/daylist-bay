"""Local-First SQLite task store for DayList Bay v2 (Windows Desktop)."""
from __future__ import annotations

import calendar
import json
import pathlib
import sqlite3
import threading
import uuid
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta, timezone
from typing import Any

UTC = timezone.utc


def now_ms() -> int:
    return int(datetime.now(UTC).timestamp() * 1000)


@dataclass
class TaskRecord:
    id: str
    title: str
    body: str = ""
    status: str = "todo"  # "todo" | "done"
    due_type: str = "none"  # "none" | "date" | "datetime"
    due_date: str | None = None  # YYYY-MM-DD when due_type == "date"
    due_millis: int | None = None  # UTC epoch ms when due_type == "datetime"
    completed_millis: int | None = None
    priority: int = 0  # 0, 1, 5, 9
    pinned: bool = False
    lead_minutes: int | None = None  # None=no alarm, -1=device default, >=0 explicit minutes
    rrule: str | None = None  # FREQ=DAILY|WEEKLY|MONTHLY|YEARLY[;INTERVAL=N]
    deleted_millis: int | None = None
    version: int = 1
    base_version: int = 0
    dirty: bool = True
    updated_millis: int = 0
    device_id: str = ""

    @property
    def is_done(self) -> bool:
        return self.status == "done"

    @property
    def is_deleted(self) -> bool:
        return self.deleted_millis is not None

    def due_local_datetime(self) -> datetime | None:
        if self.due_type == "date" and self.due_date:
            d = date.fromisoformat(self.due_date)
            return datetime.combine(d, time(23, 59))
        if self.due_type == "datetime" and self.due_millis is not None:
            return datetime.fromtimestamp(self.due_millis / 1000.0, tz=UTC).astimezone().replace(tzinfo=None)
        return None

    def due_value(self) -> date | datetime | None:
        if self.due_type == "date" and self.due_date:
            return date.fromisoformat(self.due_date)
        if self.due_type == "datetime" and self.due_millis is not None:
            return datetime.fromtimestamp(self.due_millis / 1000.0, tz=UTC).astimezone().replace(tzinfo=None)
        return None

    def effective_lead(self, default_lead: int) -> int | None:
        if self.due_type != "datetime" or self.due_millis is None:
            return None
        if self.lead_minutes is None:
            return None
        return default_lead if self.lead_minutes < 0 else self.lead_minutes

    def to_payload(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "title": self.title,
            "body": self.body,
            "status": self.status,
            "due_type": self.due_type,
            "due_date": self.due_date,
            "due_millis": self.due_millis,
            "completed_millis": self.completed_millis,
            "priority": self.priority,
            "pinned": self.pinned,
            "lead_minutes": self.lead_minutes,
            "rrule": self.rrule,
            "deleted_millis": self.deleted_millis,
            "updated_millis": self.updated_millis,
            "device_id": self.device_id,
        }

    @classmethod
    def from_payload(cls, data: dict[str, Any], version: int, base_version: int, dirty: bool) -> "TaskRecord":
        return cls(
            id=str(data["id"]),
            title=str(data.get("title") or "无标题"),
            body=str(data.get("body") or ""),
            status="done" if data.get("status") == "done" else "todo",
            due_type=str(data.get("due_type") or "none"),
            due_date=data.get("due_date"),
            due_millis=data.get("due_millis"),
            completed_millis=data.get("completed_millis"),
            priority=int(data.get("priority") or 0),
            pinned=bool(data.get("pinned")),
            lead_minutes=data.get("lead_minutes"),
            rrule=data.get("rrule") or None,
            deleted_millis=data.get("deleted_millis"),
            version=version,
            base_version=base_version,
            dirty=dirty,
            updated_millis=int(data.get("updated_millis") or now_ms()),
            device_id=str(data.get("device_id") or ""),
        )


def advance_rrule_millis(due_millis: int, rrule: str, ref_millis: int | None = None) -> int:
    parts = {}
    for seg in rrule.split(";"):
        if "=" in seg:
            k, v = seg.split("=", 1)
            parts[k.strip().upper()] = v.strip().upper()
    freq = parts.get("FREQ")
    if freq not in ("DAILY", "WEEKLY", "MONTHLY", "YEARLY"):
        raise ValueError("不支持的重复规则")
    interval = max(1, int(parts.get("INTERVAL", "1")))
    due_dt = datetime.fromtimestamp(due_millis / 1000.0, tz=UTC).astimezone()
    ref_dt = datetime.fromtimestamp((ref_millis or now_ms()) / 1000.0, tz=UTC).astimezone()
    anchor = max(due_dt, ref_dt)

    step = 1
    while step < 100_000:
        if freq == "DAILY":
            cand = due_dt + timedelta(days=interval * step)
        elif freq == "WEEKLY":
            cand = due_dt + timedelta(weeks=interval * step)
        elif freq == "MONTHLY":
            total = due_dt.year * 12 + (due_dt.month - 1) + interval * step
            y, m0 = divmod(total, 12)
            m = m0 + 1
            d = min(due_dt.day, calendar.monthrange(y, m)[1])
            cand = due_dt.replace(year=y, month=m, day=d)
        else:
            y = due_dt.year + interval * step
            d = min(due_dt.day, calendar.monthrange(y, due_dt.month)[1])
            cand = due_dt.replace(year=y, day=d)
        if cand > anchor:
            return int(cand.astimezone(UTC).timestamp() * 1000)
        step += 1
    raise ValueError("无法计算下一期重复时间")


class LocalDB:
    def __init__(self, db_path: pathlib.Path | str):
        self.path = pathlib.Path(db_path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(str(self.path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def _init_schema(self) -> None:
        with self._lock:
            self._conn.executescript(
                """
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS tasks (
                    id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    body TEXT NOT NULL DEFAULT '',
                    status TEXT NOT NULL DEFAULT 'todo',
                    due_type TEXT NOT NULL DEFAULT 'none',
                    due_date TEXT,
                    due_millis INTEGER,
                    completed_millis INTEGER,
                    priority INTEGER NOT NULL DEFAULT 0,
                    pinned INTEGER NOT NULL DEFAULT 0,
                    lead_minutes INTEGER,
                    rrule TEXT,
                    deleted_millis INTEGER,
                    version INTEGER NOT NULL DEFAULT 1,
                    base_version INTEGER NOT NULL DEFAULT 0,
                    dirty INTEGER NOT NULL DEFAULT 1,
                    updated_millis INTEGER NOT NULL,
                    device_id TEXT NOT NULL DEFAULT ''
                );
                CREATE TABLE IF NOT EXISTS meta (
                    k TEXT PRIMARY KEY,
                    v TEXT NOT NULL
                );
                """
            )
            if not self.get_meta("device_id"):
                self.set_meta("device_id", "win-" + uuid.uuid4().hex[:12])
            self._conn.commit()

    def get_meta(self, key: str, default: str = "") -> str:
        with self._lock:
            row = self._conn.execute("SELECT v FROM meta WHERE k = ?", (key,)).fetchone()
            return row["v"] if row else default

    def set_meta(self, key: str, value: str) -> None:
        with self._lock:
            self._conn.execute(
                "INSERT INTO meta(k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v",
                (key, value),
            )
            self._conn.commit()

    @property
    def device_id(self) -> str:
        return self.get_meta("device_id")

    @property
    def sync_cursor(self) -> int:
        return int(self.get_meta("sync_cursor", "0") or "0")

    @sync_cursor.setter
    def sync_cursor(self, value: int) -> None:
        self.set_meta("sync_cursor", str(value))

    def _row_to_task(self, r: sqlite3.Row) -> TaskRecord:
        return TaskRecord(
            id=r["id"],
            title=r["title"],
            body=r["body"],
            status=r["status"],
            due_type=r["due_type"],
            due_date=r["due_date"],
            due_millis=r["due_millis"],
            completed_millis=r["completed_millis"],
            priority=r["priority"],
            pinned=bool(r["pinned"]),
            lead_minutes=r["lead_minutes"],
            rrule=r["rrule"],
            deleted_millis=r["deleted_millis"],
            version=r["version"],
            base_version=r["base_version"],
            dirty=bool(r["dirty"]),
            updated_millis=r["updated_millis"],
            device_id=r["device_id"],
        )

    def _upsert(self, t: TaskRecord) -> None:
        with self._lock:
            self._conn.execute(
                """
                INSERT INTO tasks (
                    id, title, body, status, due_type, due_date, due_millis,
                    completed_millis, priority, pinned, lead_minutes, rrule,
                    deleted_millis, version, base_version, dirty, updated_millis, device_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    title=excluded.title, body=excluded.body, status=excluded.status,
                    due_type=excluded.due_type, due_date=excluded.due_date, due_millis=excluded.due_millis,
                    completed_millis=excluded.completed_millis, priority=excluded.priority,
                    pinned=excluded.pinned, lead_minutes=excluded.lead_minutes, rrule=excluded.rrule,
                    deleted_millis=excluded.deleted_millis, version=excluded.version,
                    base_version=excluded.base_version, dirty=excluded.dirty,
                    updated_millis=excluded.updated_millis, device_id=excluded.device_id
                """,
                (
                    t.id, t.title, t.body, t.status, t.due_type, t.due_date, t.due_millis,
                    t.completed_millis, t.priority, int(t.pinned), t.lead_minutes, t.rrule,
                    t.deleted_millis, t.version, t.base_version, int(t.dirty), t.updated_millis, t.device_id,
                ),
            )
            self._conn.commit()

    def list_active(self) -> list[TaskRecord]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM tasks WHERE deleted_millis IS NULL").fetchall()
            return [self._row_to_task(r) for r in rows]

    def list_all_including_deleted(self) -> list[TaskRecord]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM tasks").fetchall()
            return [self._row_to_task(r) for r in rows]

    def get(self, task_id: str) -> TaskRecord | None:
        with self._lock:
            row = self._conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
            return self._row_to_task(row) if row else None

    def create(
        self,
        title: str,
        due: date | datetime | None = None,
        freq: str | None = None,
        body: str = "",
        priority: int = 0,
        pinned: bool = False,
        lead_minutes: int | None = None,
        task_id: str | None = None,
        status: str = "todo",
        completed_millis: int | None = None,
    ) -> TaskRecord:
        due_type = "none"
        due_date = None
        due_millis = None
        effective_lead = lead_minutes
        rrule = None

        if isinstance(due, datetime):
            due_type = "datetime"
            aware = due.astimezone(UTC) if due.tzinfo else due.astimezone().astimezone(UTC)
            due_millis = int(aware.timestamp() * 1000)
            if effective_lead is None:
                effective_lead = -1  # default reminder enabled for timed tasks
            if freq:
                rrule = f"FREQ={freq.upper()}" if not freq.upper().startswith("FREQ=") else freq.upper()
        elif isinstance(due, date):
            due_type = "date"
            due_date = due.isoformat()
            effective_lead = None

        rec = TaskRecord(
            id=task_id or str(uuid.uuid4()),
            title=title.strip() or "未命名事项",
            body=body,
            status=status,
            due_type=due_type,
            due_date=due_date,
            due_millis=due_millis,
            completed_millis=completed_millis,
            priority=priority,
            pinned=pinned,
            lead_minutes=effective_lead,
            rrule=rrule,
            deleted_millis=None,
            version=1,
            base_version=0,
            dirty=True,
            updated_millis=now_ms(),
            device_id=self.device_id,
        )
        self._upsert(rec)
        return rec

    def update(self, task_id: str, **changes: Any) -> TaskRecord:
        with self._lock:
            cur = self.get(task_id)
            if not cur:
                raise KeyError(task_id)
            if "title" in changes and changes["title"].strip():
                cur.title = changes["title"]
            if "body" in changes:
                cur.body = changes["body"]
            if "priority" in changes:
                cur.priority = int(changes["priority"])
            if "pinned" in changes:
                cur.pinned = bool(changes["pinned"])
            if "due" in changes:
                d = changes["due"]
                if d is None:
                    if cur.rrule:
                        raise ValueError("重复任务需要保留具体时间")
                    cur.due_type = "none"
                    cur.due_date = None
                    cur.due_millis = None
                    cur.lead_minutes = None
                elif isinstance(d, datetime):
                    aware = d.astimezone(UTC) if d.tzinfo else d.astimezone().astimezone(UTC)
                    was_timed = cur.due_type == "datetime"
                    cur.due_type = "datetime"
                    cur.due_date = None
                    cur.due_millis = int(aware.timestamp() * 1000)
                    if not was_timed and "lead_minutes" not in changes:
                        cur.lead_minutes = -1
                elif isinstance(d, date):
                    if cur.rrule:
                        raise ValueError("重复任务需要保留具体时间")
                    cur.due_type = "date"
                    cur.due_date = d.isoformat()
                    cur.due_millis = None
                    cur.lead_minutes = None
            if "rrule" in changes:
                rr = changes["rrule"]
                if rr and cur.due_type != "datetime":
                    raise ValueError("重复任务需要具体时间")
                cur.rrule = rr or None
            if "lead_minutes" in changes:
                lm = changes["lead_minutes"]
                if lm is not None and cur.due_type != "datetime":
                    raise ValueError("请先设置具体时间")
                cur.lead_minutes = lm

            cur.version = max(cur.version, cur.base_version) + 1
            cur.dirty = True
            cur.updated_millis = now_ms()
            cur.device_id = self.device_id
            self._upsert(cur)
            return cur

    def toggle_complete(self, task_id: str) -> tuple[TaskRecord, TaskRecord]:
        """Returns (previous_snapshot, updated_record)."""
        with self._lock:
            cur = self.get(task_id)
            if not cur:
                raise KeyError(task_id)
            prev = TaskRecord(**cur.__dict__)
            ts = now_ms()
            if cur.is_done:
                cur.status = "todo"
                cur.completed_millis = None
            elif cur.rrule and cur.due_type == "datetime" and cur.due_millis is not None:
                cur.due_millis = advance_rrule_millis(cur.due_millis, cur.rrule, ts)
            else:
                cur.status = "done"
                cur.completed_millis = ts
            cur.version = max(cur.version, cur.base_version) + 1
            cur.dirty = True
            cur.updated_millis = ts
            cur.device_id = self.device_id
            self._upsert(cur)
            return prev, cur

    def undo_to(self, prev: TaskRecord) -> TaskRecord:
        with self._lock:
            latest = self.get(prev.id)
            next_ver = (max(latest.version, latest.base_version) if latest else prev.version) + 1
            base_ver = latest.base_version if latest else prev.base_version
            restored = TaskRecord(**prev.__dict__)
            restored.version = next_ver
            restored.base_version = base_ver
            restored.dirty = True
            restored.updated_millis = now_ms()
            restored.device_id = self.device_id
            self._upsert(restored)
            return restored

    def soft_delete(self, task_id: str) -> TaskRecord | None:
        with self._lock:
            cur = self.get(task_id)
            if not cur:
                return None
            ts = now_ms()
            cur.deleted_millis = ts
            cur.version = max(cur.version, cur.base_version) + 1
            cur.dirty = True
            cur.updated_millis = ts
            cur.device_id = self.device_id
            self._upsert(cur)
            return cur

    def list_deleted(self) -> list[TaskRecord]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT * FROM tasks WHERE deleted_millis IS NOT NULL ORDER BY deleted_millis DESC"
            ).fetchall()
            return [self._row_to_task(r) for r in rows]

    def restore(self, task_id: str) -> TaskRecord | None:
        with self._lock:
            cur = self.get(task_id)
            if not cur:
                return None
            ts = now_ms()
            cur.deleted_millis = None
            cur.version = max(cur.version, cur.base_version) + 1
            cur.dirty = True
            cur.updated_millis = ts
            cur.device_id = self.device_id
            self._upsert(cur)
            return cur

    def export_json(self) -> str:
        items = [t.to_payload() for t in self.list_active()]
        bundle = {
            "format": "daylist-bay-backup-v2",
            "exported_at": datetime.now(UTC).isoformat(),
            "count": len(items),
            "items": items,
        }
        return json.dumps(bundle, ensure_ascii=False, indent=2)

    def import_json(self, raw_text: str) -> tuple[int, int]:
        """Import tasks from exported JSON backup. Returns (added_count, updated_count)."""
        data = json.loads(raw_text)
        raw_items = data.get("items") if isinstance(data, dict) else data
        if not isinstance(raw_items, list):
            raise ValueError("备份文件格式不正确")
        added = 0
        updated = 0
        with self._lock:
            for item in raw_items:
                if not isinstance(item, dict) or not item.get("id"):
                    continue
                tid = str(item["id"])
                local = self.get(tid)
                ts = now_ms()
                if local is None:
                    rec = TaskRecord.from_payload(item, version=1, base_version=0, dirty=True)
                    rec.deleted_millis = None
                    rec.updated_millis = ts
                    rec.device_id = self.device_id
                    self._upsert(rec)
                    added += 1
                else:
                    next_ver = max(local.version, local.base_version) + 1
                    rec = TaskRecord.from_payload(item, version=next_ver, base_version=local.base_version, dirty=True)
                    rec.deleted_millis = None
                    rec.updated_millis = ts
                    rec.device_id = self.device_id
                    self._upsert(rec)
                    updated += 1
        return added, updated

    def export_ics(self) -> str:
        """Export active tasks as RFC 5545 VCALENDAR/VTODO (.ics)."""
        def esc(s: str) -> str:
            return (
                (s or "")
                .replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n")
            )

        stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
        lines = [
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//DayList Bay//v2.1//CN",
            "CALSCALE:GREGORIAN",
        ]
        for t in self.list_active():
            lines.append("BEGIN:VTODO")
            lines.append(f"UID:{esc(t.id)}")
            lines.append(f"DTSTAMP:{stamp}")
            lines.append(f"SUMMARY:{esc(t.title)}")
            if t.body:
                lines.append(f"DESCRIPTION:{esc(t.body)}")
            lines.append("STATUS:COMPLETED" if t.is_done else "STATUS:NEEDS-ACTION")
            if t.completed_millis:
                comp = datetime.fromtimestamp(t.completed_millis / 1000.0, tz=UTC).strftime("%Y%m%dT%H%M%SZ")
                lines.append(f"COMPLETED:{comp}")
            if t.due_type == "date" and t.due_date:
                lines.append(f"DUE;VALUE=DATE:{t.due_date.replace('-', '')}")
            elif t.due_type == "datetime" and t.due_millis is not None:
                due_s = datetime.fromtimestamp(t.due_millis / 1000.0, tz=UTC).strftime("%Y%m%dT%H%M%SZ")
                lines.append(f"DUE:{due_s}")
            if t.priority:
                lines.append(f"PRIORITY:{t.priority}")
            if t.pinned:
                lines.append("X-DAYLIST-PIN:1")
            if t.lead_minutes is not None:
                lines.append(f"X-DAYLIST-LEAD:{t.lead_minutes}")
            if t.rrule:
                lines.append(f"RRULE:{t.rrule}")
            lines.append("END:VTODO")
        lines.append("END:VCALENDAR")
        return "\r\n".join(lines) + "\r\n"

    def get_dirty(self) -> list[TaskRecord]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM tasks WHERE dirty = 1 ORDER BY updated_millis ASC").fetchall()
            return [self._row_to_task(r) for r in rows]

    def mark_all_dirty(self) -> None:
        with self._lock:
            self._conn.execute("UPDATE tasks SET dirty = 1, base_version = 0")
            self._conn.commit()

    def mark_synced(self, task_id: str, server_version: int) -> None:
        with self._lock:
            self._conn.execute(
                "UPDATE tasks SET version = ?, base_version = ?, dirty = 0 WHERE id = ? AND version <= ?",
                (server_version, server_version, task_id, server_version),
            )
            self._conn.execute(
                "UPDATE tasks SET base_version = ? WHERE id = ? AND version > ? AND base_version < ?",
                (server_version, task_id, server_version, server_version),
            )
            self._conn.commit()

    def apply_remote(self, remote: TaskRecord) -> bool:
        """Applies decrypted remote task. Ignores stale/self-echo versions; preserves conflict copy only on true cross-device concurrent edits."""
        with self._lock:
            local = self.get(remote.id)
            if local is not None:
                # 1. Stale or already-applied version (e.g. pull echo of our own earlier push)
                if remote.version <= local.base_version:
                    return False
                if local.dirty:
                    # 2. Echo of our own earlier edit while a newer local edit is pending
                    if remote.device_id == self.device_id and remote.version < local.version:
                        if remote.version > local.base_version:
                            local.base_version = remote.version
                            self._upsert(local)
                        return False
                    # 3. Exact same version & content from ourselves -> just clear dirty
                    if (
                        remote.device_id == self.device_id
                        and remote.version == local.version
                        and local.title == remote.title
                        and local.body == remote.body
                        and local.is_deleted == remote.is_deleted
                    ):
                        local.base_version = remote.version
                        local.dirty = False
                        self._upsert(local)
                        return False
                    # 4. True concurrent edit from another device (or diverged content) -> preserve conflict copy
                    if not local.is_deleted and not remote.is_deleted:
                        if local.title != remote.title or local.body != remote.body:
                            conflict = TaskRecord(
                                id=str(uuid.uuid4()),
                                title=f"{local.title}（冲突副本）",
                                body=local.body,
                                status=local.status,
                                due_type=local.due_type,
                                due_date=local.due_date,
                                due_millis=local.due_millis,
                                completed_millis=local.completed_millis,
                                priority=local.priority,
                                pinned=local.pinned,
                                lead_minutes=local.lead_minutes,
                                rrule=local.rrule,
                                deleted_millis=None,
                                version=1,
                                base_version=0,
                                dirty=True,
                                updated_millis=now_ms(),
                                device_id=self.device_id,
                            )
                            self._upsert(conflict)
            remote.base_version = remote.version
            remote.dirty = False
            self._upsert(remote)
            return True

    def merge_webdav_record(self, remote: TaskRecord) -> bool:
        """Merge remote record from per-device WebDAV encrypted snapshot."""
        with self._lock:
            local = self.get(remote.id)
            if local is None:
                remote.base_version = remote.version
                remote.dirty = False
                self._upsert(remote)
                return True
            if (remote.version, remote.updated_millis, remote.device_id) > (
                local.version,
                local.updated_millis,
                local.device_id,
            ):
                if local.dirty and local.device_id != remote.device_id and not local.is_deleted and not remote.is_deleted:
                    if local.title != remote.title or local.body != remote.body:
                        self.create(
                            title=f"{local.title}（冲突副本）",
                            due=local.due_value(),
                            freq=local.rrule,
                            body=local.body,
                            priority=local.priority,
                            pinned=local.pinned,
                            lead_minutes=local.lead_minutes,
                        )
                remote.base_version = remote.version
                remote.dirty = False
                self._upsert(remote)
                return True
            return False
