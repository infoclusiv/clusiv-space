"""Stage a private, standalone SQLite copy from a verified Android recovery TAR.

No device, Firebase, or credentials are accessed. Output stays beside the TAR.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import sqlite3
import tarfile
import tempfile
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    args = parser.parse_args()
    source = args.archive.resolve(strict=True)
    expected = (source.parent / "SHA256.txt").read_text().split()[0]
    if hashlib.sha256(source.read_bytes()).hexdigest() != expected:
        raise RuntimeError("Archive checksum mismatch.")
    dest = source.parent / "room-v10-validation.sqlite"
    if dest.exists():
        raise RuntimeError("Validation copy already exists. Keep it or move it privately before rerunning.")
    with tempfile.TemporaryDirectory(dir=source.parent) as work, tarfile.open(source, "r") as archive:
        work = Path(work)
        members = {m.name.removeprefix("./"): m for m in archive.getmembers() if m.isfile()}
        for suffix in ("", "-wal", "-shm"):
            name = "reminder_database" + suffix
            member = members.get("databases/" + name)
            if member:
                with archive.extractfile(member) as src, (work / name).open("wb") as out:
                    shutil.copyfileobj(src, out)
        db = work / "reminder_database"
        if not db.is_file():
            raise RuntimeError("Database missing.")
        conn = sqlite3.connect(db)
        try:
            if conn.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
                raise RuntimeError("Source database integrity check failed.")
            if conn.execute("PRAGMA user_version").fetchone()[0] != 10:
                raise RuntimeError("Expected database version 10.")
            for table in ("reminders", "notes"):
                count, blank = conn.execute(
                    f"SELECT COUNT(*), COALESCE(SUM(CASE WHEN TRIM(COALESCE(cloudId,''))='' THEN 1 ELSE 0 END),0) FROM {table}"
                ).fetchone()
                duplicates = conn.execute(
                    f"SELECT COUNT(*) FROM (SELECT cloudId FROM {table} WHERE TRIM(cloudId)<>'' GROUP BY cloudId HAVING COUNT(*)>1)"
                ).fetchone()[0]
                print(f"{table}: {count} records; {blank} without cloud ID; {duplicates} duplicate nonblank ID groups")
            prefs = members.get("shared_prefs/sync_prefs.xml")
            owner = False
            if prefs:
                with archive.extractfile(prefs) as stream:
                    root = ET.parse(stream).getroot()
                owner = any(node.get("name") == "active_cloud_uid" and bool((node.text or "").strip()) for node in root)
            print("Recorded local owner:", "present" if owner else "not recorded")
            print("Account stash files:", sum(n.startswith("files/account_stash_") for n in members))
            print("Account transition journal present:", any(n.startswith("files/account_transition_journal.json") for n in members))
            staged = work / "standalone.sqlite"
            out = sqlite3.connect(staged)
            try:
                conn.backup(out)
                out.execute("PRAGMA journal_mode=DELETE")
                if out.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
                    raise RuntimeError("Standalone copy integrity check failed.")
            finally:
                out.close()
        finally:
            conn.close()
        if dest.exists():
            raise RuntimeError("Destination already exists.")
        staged.rename(dest)
    print("PRIVATE VALIDATION COPY:", dest)
    print("Original archive unchanged. Cloud IDs do not establish current server sync status.")


if __name__ == "__main__":
    main()
