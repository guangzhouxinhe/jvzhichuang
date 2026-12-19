"""Run the existing importer with instance-role credentials held only in memory."""
import importlib.util
import json
from urllib.request import urlopen

spec = importlib.util.spec_from_file_location("audio_import", "/tmp/import-system-audio.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
original = module.load_env

def load_env(path):
    values = original(path)
    base = "http://metadata.tencentyun.com/latest/meta-data/cam/security-credentials/"
    with urlopen(base, timeout=5) as response:
        role = response.read().decode().strip()
    if not role or "/" in role or "\n" in role:
        raise ValueError("Invalid instance role")
    with urlopen(base + role, timeout=5) as response:
        credentials = json.load(response)
    values.update(OBJECT_STORAGE_ACCESS_KEY=credentials["TmpSecretId"],
                  OBJECT_STORAGE_SECRET_KEY=credentials["TmpSecretKey"],
                  OBJECT_STORAGE_SESSION_TOKEN=credentials["Token"])
    return values

module.load_env = load_env
module.main()
