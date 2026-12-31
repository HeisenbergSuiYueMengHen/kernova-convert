"""Normalize only build-path text embedded in native tool diagnostics, keeping byte offsets."""
import re
from pathlib import Path
def clean(data):
    return re.sub(rb'/Users/[^/\x00\s]+/Library/Android/sdk/',
                  lambda m: b'/build/'.ljust(len(m[0]) - len(b'/Android/sdk/'), b'_')+b'/Android/sdk/', data)
for lib in sorted((Path(__file__).resolve().parents[1]/'app/src/main/jniLibs').glob('*/*.so')):
    raw=lib.read_bytes()
    fixed=clean(raw)
    if raw!=fixed:
        assert len(raw)==len(fixed)
        lib.write_bytes(fixed)
        print(lib.parent.name,lib.name)
