"""Non-destructive one-time importer: migrates existing CalDAV VTODOs (or a folder of .ics files)
into a DayList Bay v2 Local-First SQLite database (`daylist_v2.db`).
Never modifies or deletes any source CalDAV tasks.
"""
from __future__ import annotations

import argparse
import getpass
import pathlib
import sys
from datetime import date, datetime, timedelta, timezone

V2_ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(V2_ROOT / "desktop"))

from icalendar import Calendar
from local_db import LocalDB, now_ms

UTC = timezone.utc


def parse_ical_to_db(cal: Calendar, db: LocalDB) -> bool:
    todos = cal.walk("VTODO")
    if not todos:
        return False
    v = todos[0]
    status_raw = str(v.get("STATUS", "NEEDS-ACTION")).upper()
    if status_raw == "CANCELLED":
        return False

    uid = str(v.get("UID", "")).strip() or None
    title = str(v.get("SUMMARY", "无标题"))
    body = str(v.get("DESCRIPTION", ""))
    status = "done" if status_raw == "COMPLETED" else "todo"

    due_val = None
    if "DUE" in v:
        d = v.decoded("DUE")
        if type(d) is date:
            due_val = d
        elif isinstance(d, datetime):
            due_val = d if d.tzinfo else d.astimezone()

    completed_ms = None
    if "COMPLETED" in v:
        cd = v.decoded("COMPLETED")
        if isinstance(cd, datetime):
            aware = cd.astimezone(UTC) if cd.tzinfo else cd.astimezone().astimezone(UTC)
            completed_ms = int(aware.timestamp() * 1000)

    raw_prio = 0
    try:
        raw_prio = int(v.get("PRIORITY", 0))
    except (ValueError, TypeError):
        raw_prio = 0
    priority = 0 if raw_prio <= 0 else 1 if raw_prio < 5 else 5 if raw_prio == 5 else 9
    pinned = str(v.get("X-DAYLIST-PIN", "")) == "1"

    lead_minutes = None
    alarms = v.walk("VALARM")
    if alarms and isinstance(due_val, datetime):
        trig = alarms[0].decoded("TRIGGER") if "TRIGGER" in alarms[0] else None
        if isinstance(trig, timedelta) and (trig or "X-DAYLIST-LEAD" in v):
            lead_minutes = max(0, int(-trig.total_seconds() / 60))
        else:
            lead_minutes = -1  # default device lead

    rrule = None
    if "RRULE" in v:
        rrule = v["RRULE"].to_ical().decode("utf-8")

    db.create(
        title=title,
        due=due_val,
        freq=rrule,
        body=body,
        priority=priority,
        pinned=pinned,
        lead_minutes=lead_minutes,
        task_id=uid,
        status=status,
        completed_millis=completed_ms,
    )
    return True


def import_from_caldav(url: str, username: str, password: str, db: LocalDB) -> int:
    import requests
    from defusedxml import ElementTree as ET

    query = b'<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><c:calendar-data/></d:prop><c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VTODO"/></c:comp-filter></c:filter></c:calendar-query>'
    r = requests.request(
        "REPORT",
        url.rstrip("/") + "/",
        headers={"Depth": "1", "Content-Type": "application/xml"},
        data=query,
        auth=(username, password),
        timeout=(6, 30),
    )
    if r.status_code not in (200, 207):
        raise RuntimeError(f"CalDAV REPORT failed: HTTP {r.status_code}")

    root = ET.fromstring(r.content)
    count = 0
    for node in root.findall("{DAV:}response"):
        raw = node.findtext(".//{urn:ietf:params:xml:ns:caldav}calendar-data")
        if raw and parse_ical_to_db(Calendar.from_ical(raw), db):
            count += 1
    return count


def import_from_ics_folder(folder: pathlib.Path, db: LocalDB) -> int:
    count = 0
    for p in folder.glob("*.ics"):
        if parse_ical_to_db(Calendar.from_ical(p.read_bytes()), db):
            count += 1
    return count


def main() -> None:
    parser = argparse.ArgumentParser(description="Import CalDAV or .ics tasks into DayList Bay v2 SQLite DB")
    parser.add_argument("--db", required=True, help="Target v2 SQLite path (e.g. %LOCALAPPDATA%\\DayListV2\\daylist_v2.db)")
    parser.add_argument("--ics-dir", help="Local directory containing .ics files")
    parser.add_argument("--caldav-url", help="Source HTTPS CalDAV task collection URL")
    parser.add_argument("--caldav-user", help="Source CalDAV username")
    args = parser.parse_args()

    db = LocalDB(args.db)
    try:
        if args.ics_dir:
            n = import_from_ics_folder(pathlib.Path(args.ics_dir), db)
        elif args.caldav_url and args.caldav_user:
            pw = getpass.getpass("CalDAV App Password: ")
            n = import_from_caldav(args.caldav_url, args.caldav_user, pw, db)
        else:
            parser.error("Provide either --ics-dir or --caldav-url + --caldav-user")
        print(f"Successfully imported {n} tasks into {args.db} (marked dirty for next v2 sync).")
    finally:
        db.close()


if __name__ == "__main__":
    main()
