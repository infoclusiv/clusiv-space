"""Compare the private standalone Android recovery DB to one verified desktop backup.

Read-only, offline, aggregate output only. Never infer account ownership from a match
or treat a missing cloud document as permission to recreate it.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import sqlite3

PROJECT = "gen-lang-client-0253551104"
DATABASE = "ai-studio-android-recordat-9d43f46d-bae2-4de2-9618-2f092f409bf0"
FIELDS = {
    "reminders": {
        "title": "title", "description": "description",
        "dateTimeMillis": "dateTimeMillis", "isCompleted": "completed",
        "category": "category", "recurrenceType": "recurrenceType",
        "recurrenceDaysOfWeek": "recurrenceDaysOfWeek",
        "recurrenceDayOfMonth": "recurrenceDayOfMonth",
        "recurrenceTimes": "recurrenceTimes", "type": "type",
        "includeOnHolidays": "includeOnHolidays", "playAlarmSound": "playAlarmSound",
    },
    "notes": {
        "title": "title", "content": "content", "category": "category",
        "createdAtMillis": "createdAtMillis",
    },
}
BOOL_FIELDS = {"isCompleted", "includeOnHolidays", "playAlarmSound"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("database", type=Path)
    parser.add_argument("desktop_backup", type=Path)
    args = parser.parse_args()
    envelope = json.loads(args.desktop_backup.read_text(encoding="utf-8"))
    if envelope.get("format") not in ("FlowSpace backup", "Clusiv Space backup"):
        raise RuntimeError("Unsupported backup format.")
    p = envelope["payload"]
    raw = json.dumps(p, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("utf-8")
    if hashlib.sha256(raw).hexdigest() != envelope.get("sha256"):
        raise RuntimeError("Desktop backup checksum mismatch.")
    if p.get("schema") != 1 or p.get("project") != PROJECT or p.get("database") != DATABASE:
        raise RuntimeError("Unexpected backup schema or Firebase project/database.")
    uid = p.get("uid")
    if not isinstance(uid, str) or not uid:
        raise RuntimeError("Desktop account missing.")
    print("Desktop backup verified. Saved:", p.get("savedAt"))
    uri = args.database.resolve(strict=True).as_uri() + "?mode=ro"
    conn = sqlite3.connect(uri, uri=True)
    conn.row_factory = sqlite3.Row
    try:
        if conn.execute("PRAGMA integrity_check").fetchall()[0][0] != "ok":
            raise RuntimeError("Android DB integrity check failed.")
        if conn.execute("PRAGMA user_version").fetchone()[0] != 10:
            raise RuntimeError("Expected original schema 10.")
        for table, mapping in FIELDS.items():
            rows = conn.execute(f"SELECT * FROM {table}").fetchall()
            local = {r["cloudId"]: r for r in rows}
            if len(local) != len(rows) or any(not isinstance(k, str) or not k.strip() for k in local):
                raise RuntimeError("Duplicate or missing local cloud ID.")
            remote = {}
            for item in p[table]:
                key, data = item["id"], item["data"]
                if not isinstance(key, str) or not key.strip() or key in remote or data.get("userId") != uid:
                    raise RuntimeError("Invalid desktop record owner or ID.")
                remote[key] = data
            overlap = local.keys() & remote.keys()
            exact = 0
            differences = Counter()
            missing_fields = Counter()
            for key in overlap:
                equal = True
                for lf, rf in mapping.items():
                    lv = local[key][lf]
                    if rf not in remote[key]:
                        missing_fields[rf] += 1
                        equal = False
                        continue
                    rv = remote[key][rf]
                    if lf in BOOL_FIELDS:
                        same = lv in (0, 1) and type(rv) is bool and bool(lv) == rv
                    else:
                        same = type(lv) is type(rv) and lv == rv
                    if not same:
                        differences[rf] += 1
                        equal = False
                exact += int(equal)
            print("\n" + table.upper())
            print("Android:", len(local), "| Desktop snapshot:", len(remote))
            print("Matching IDs:", len(overlap), "| Android only:", len(local.keys() - remote.keys()), "| Desktop only:", len(remote.keys() - local.keys()))
            print("Matching IDs with equal mapped fields:", exact)
            print("Matching IDs with differences or missing fields:", len(overlap) - exact)
            print("Differences by field:", dict(sorted(differences.items())))
            print("Missing cloud fields:", dict(sorted(missing_fields.items())))
    finally:
        conn.close()
    print("\nComparison only. No records changed. Matching IDs alone do not prove ownership or synchronization at this moment.")


if __name__ == "__main__":
    main()
