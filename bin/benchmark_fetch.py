#!/usr/bin/env python3
"""Download URL to FILE and verify its md5 (empty md5: only record it in FILE.md5)."""
import hashlib
import sys
import urllib.request

url, name, expected = sys.argv[1], sys.argv[2], (sys.argv[3] if len(sys.argv) > 3 else "")
h = hashlib.md5()
with urllib.request.urlopen(url) as r, open(name, "wb") as out:
    while chunk := r.read(16 * 1024 * 1024):
        h.update(chunk)
        out.write(chunk)
with open(name + ".md5", "w") as fh:
    fh.write(f"{h.hexdigest()}  {name}\n")
if expected and expected != h.hexdigest():
    sys.exit(f"md5 mismatch for {name}: expected {expected}, got {h.hexdigest()}")
print(f"{name} md5 {h.hexdigest()}")
