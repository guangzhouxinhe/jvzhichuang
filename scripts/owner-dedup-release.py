"""Release only bytecode-verified asset ownership and default deduplication classes."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

BASE = Path('/opt/antv/releases/prompt-tags-20261207')
RELEASE = Path('/opt/antv/releases/asset-owner-dedup-20261207')
EXPECTED = 'bdf47b7208af3fd87256f75505779a2d18a638c2ebcccf47a5e7d5938d99d27f'
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
PATCH = Path('/tmp/asset-owner-dedup-20261207/classes.zip')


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
        'com/antshorttv/script/AssetNormalizationService.class',
        'com/antshorttv/script/CharacterVariantReferenceFallback.class',
        'com/antshorttv/script/DefaultVariantDeduplicator.class',
        'com/antshorttv/workflowagent/tool/ScreenplayToolDataService.class',
        'com/antshorttv/workflowagent/tool/ScreenplayToolConfiguration.class',
    }
    assert set(replacements) == allowed, set(replacements)
    replacements = {'BOOT-INF/classes/' + k: v for k, v in replacements.items()}
    shutil.copytree(BASE, RELEASE, symlinks=True)
    with zipfile.ZipFile(BASE / JAR) as old, zipfile.ZipFile(RELEASE / JAR, 'w') as new:
        for info in old.infolist():
            new.writestr(info, replacements.get(info.filename, old.read(info)))
        for name in replacements.keys() - set(old.namelist()):
            new.writestr(name, replacements[name])
    with zipfile.ZipFile(BASE / JAR) as old, zipfile.ZipFile(RELEASE / JAR) as new:
        changed = {n for n in old.namelist() if old.read(n) != new.read(n)}
        added = set(new.namelist()) - set(old.namelist())
        assert changed | added == set(replacements), (changed, added)
        assert added == {'BOOT-INF/classes/com/antshorttv/script/DefaultVariantDeduplicator.class'}
        for name, data in replacements.items():
            assert new.read(name) == data
    manifest = {'base': str(BASE), 'baseSha256': EXPECTED, 'sha256': digest(RELEASE / JAR),
                'changed': sorted(changed), 'added': sorted(added)}
    (RELEASE / 'asset-owner-dedup-manifest.json').write_text(json.dumps(manifest, indent=2))
    subprocess.check_call(['chown', '-R', 'antv:antv', str(RELEASE)])
    print(json.dumps(manifest))


def switch(target):
    link = Path('/opt/antv/asset-owner-current-next')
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
    manifest = json.loads((RELEASE / 'asset-owner-dedup-manifest.json').read_text())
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
