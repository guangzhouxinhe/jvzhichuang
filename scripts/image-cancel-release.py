"""Release only the image cancellation and stale-owner handling classes."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

BASE = Path('/opt/antv/releases/asset-owner-dedup-20261207')
RELEASE = Path('/opt/antv/releases/image-cancel-20261208')
EXPECTED = 'd077f9e5091d0c95a630b93baf8ddf8886bb630d2dac8629be10a8fe2978db2a'
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
PATCH = Path('/tmp/image-cancel-20261208/classes.zip')


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def guard():
    assert Path('/opt/antv/current').resolve() == BASE, 'Live release changed'
    assert digest(BASE / JAR) == EXPECTED, 'Live JAR changed'


def prepare():
    guard()
    assert not RELEASE.exists(), 'Release already exists'
    with zipfile.ZipFile(PATCH) as patch:
        replacements = {i.filename: patch.read(i) for i in patch.infolist()}
    allowed = {
        'com/antshorttv/aiimage/AiImageTaskService.class',
        'com/antshorttv/aiimage/AiImageExecutionHandler.class',
    }
    assert set(replacements) == allowed, set(replacements)
    replacements = {'BOOT-INF/classes/' + k: v for k, v in replacements.items()}
    shutil.copytree(BASE, RELEASE, symlinks=True)
    with zipfile.ZipFile(BASE / JAR) as old, zipfile.ZipFile(RELEASE / JAR, 'w') as new:
        for info in old.infolist():
            new.writestr(info, replacements.get(info.filename, old.read(info)))
    with zipfile.ZipFile(BASE / JAR) as old, zipfile.ZipFile(RELEASE / JAR) as new:
        changed = {n for n in old.namelist() if old.read(n) != new.read(n)}
        assert changed == set(replacements), (changed, set(replacements))
        for name, data in replacements.items():
            assert new.read(name) == data
    manifest = {'base': str(BASE), 'baseSha256': EXPECTED, 'sha256': digest(RELEASE / JAR),
                'changed': sorted(changed)}
    (RELEASE / 'image-cancel-manifest.json').write_text(json.dumps(manifest, indent=2))
    subprocess.check_call(['chown', '-R', 'antv:antv', str(RELEASE)])
    print(json.dumps(manifest))


def switch(target):
    link = Path('/opt/antv/image-cancel-current-next')
    assert not link.exists() and not link.is_symlink()
    link.symlink_to(target)
    link.replace('/opt/antv/current')


def health():
    for _ in range(60):
        try:
            with urllib.request.urlopen('http://127.0.0.1:8080/actuator/health', timeout=3) as response:
                if json.load(response).get('status') == 'UP':
                    return True
        except Exception:
            pass
        time.sleep(2)
    return False


def deploy():
    guard()
    manifest = json.loads((RELEASE / 'image-cancel-manifest.json').read_text())
    assert digest(RELEASE / JAR) == manifest['sha256']
    subprocess.check_call(['systemctl', 'is-active', '--quiet', 'antv'])
    subprocess.check_call(['systemctl', 'stop', 'antv'])
    try:
        switch(RELEASE)
        subprocess.check_call(['systemctl', 'start', 'antv'])
        assert health(), 'Health check failed'
        subprocess.check_call(['systemctl', 'is-active', '--quiet', 'antv'])
        print('DEPLOYED', RELEASE, manifest['sha256'])
    except BaseException:
        subprocess.call(['systemctl', 'stop', 'antv'])
        switch(BASE)
        subprocess.check_call(['systemctl', 'start', 'antv'])
        print('ROLLED_BACK', BASE, 'HEALTH', health())
        raise


if __name__ == '__main__':
    {'prepare': prepare, 'deploy': deploy}[sys.argv[1]]()
