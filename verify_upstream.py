"""Verify the desktop build source set against the pinned upstream Git tree."""

import hashlib
from pathlib import Path
import sys


def blob_hash(data):
    header = f"blob {len(data)}\0".encode("ascii")
    return hashlib.sha1(header + data).hexdigest()


source = Path(sys.argv[1])
manifest = Path(__file__).with_name("upstream-files.tsv")
errors = []
for record in manifest.read_text(encoding="utf-8").splitlines():
    expected, name = record.split("\t", 1)
    file = source / name
    if not file.is_file():
        errors.append(f"Missing {name}")
        continue
    data = file.read_bytes()
    if blob_hash(data) == expected:
        continue
    if name.endswith(".bat") and blob_hash(data.replace(b"\r\n", b"\n")) == expected:
        continue
    errors.append(f"Git blob checksum differs for {name}")
if errors:
    sys.exit("\n".join(errors[:20]) + f"\n{len(errors)} invalid or missing files")
print(f"Verified pinned RWX source tree at {source}")
