"""Copy legacy local backup data to Clusiv Space without deleting the original."""
from pathlib import Path
import hashlib
import os
import shutil
import socket
import tempfile

def manifest(root):
    return {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in root.rglob('*') if p.is_file()}

def migrate(source, target):
    if not source.exists():
        print("No legacy data folder; nothing to migrate.")
        return
    if target.exists():
        old, new = manifest(source), manifest(target)
        if not all(new.get(k) == v for k, v in old.items()):
            raise RuntimeError("Both folders exist and differ. No files changed; review before continuing.")
        print("Legacy files already present and verified in destination.")
        return
    before = manifest(source)
    temp = Path(tempfile.mkdtemp(prefix="clusiv-migration-", dir=target.parent))
    try:
        shutil.copytree(source, temp, dirs_exist_ok=True)
        if manifest(temp) != before or manifest(source) != before:
            raise RuntimeError("Copy verification failed or source changed. Original retained.")
        if target.exists():
            raise RuntimeError("Destination appeared during migration. Original retained.")
        temp.rename(target)
        print(f"Verified {len(before)} files copied. Original retained.")
    finally:
        if temp.exists():
            shutil.rmtree(temp)

if __name__ == "__main__":
    with socket.socket() as sock:
        sock.settimeout(1)
        if sock.connect_ex(("127.0.0.1", 8000)) == 0:
            raise SystemExit("Close the old desktop server on port 8000 first.")
    root = Path(os.environ["LOCALAPPDATA"])
    migrate(root / "FlowSpace", root / "Clusiv Space")
