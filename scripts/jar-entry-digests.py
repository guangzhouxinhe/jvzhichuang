"""Print entry hashes only; never print application resource contents."""
import hashlib
import json
import sys
import zipfile


with zipfile.ZipFile(sys.argv[1]) as archive:
    entries = {
        entry.filename: hashlib.sha256(archive.read(entry)).hexdigest()
        for entry in archive.infolist()
        if not entry.is_dir()
        and entry.filename.startswith(('BOOT-INF/classes/', 'BOOT-INF/lib/'))
    }
print(json.dumps(entries, sort_keys=True))
