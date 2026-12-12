"""Frontend-only cutover from the verified deployed reference baseline."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import urllib.request

PREVIOUS = Path('/opt/antv/releases/references-20261202-43538b36')
RELEASE = Path('/opt/antv/releases/references-ui-20261202')
STAGE = Path('/opt/antv/reference-ui-release-20261202')
CURRENT = Path('/opt/antv/current')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
JAR_HASH = '43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de'


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def validate():
    require(os.geteuid() == 0, 'Root required')
    require(CURRENT.resolve() == PREVIOUS, 'Current release changed')
    require(digest(PREVIOUS / JAR) == JAR_HASH, 'Backend changed')
    manifest = json.loads((STAGE / 'manifest.json').read_text())
    require(digest(PREVIOUS / 'frontend/dist/index.html') == manifest['baselineIndex'], 'Live frontend changed')
    root = STAGE / 'dist'
    for name, expected in manifest['files'].items():
        target = (root / name).resolve()
        require(target.is_relative_to(root), 'Unsafe artifact path')
        require(digest(target) == expected, 'Artifact hash mismatch: ' + name)
    require(run('systemctl', 'is-active', 'antv') == 'active', 'Backend inactive')
    require(not RELEASE.exists(), 'Release already exists')
    run('nginx', '-t')
    return manifest


def switch(destination):
    temporary = Path('/opt/antv/current-reference-ui-next')
    require(not temporary.exists() and not temporary.is_symlink(), 'Switch link already exists')
    temporary.symlink_to(destination)
    temporary.replace(CURRENT)


def deploy():
    manifest = validate()
    pid = run('systemctl', 'show', '-p', 'MainPID', '--value', 'antv')
    # Keep the entire prior release, including hashed assets, as the rollback copy.
    shutil.copytree(PREVIOUS, RELEASE, symlinks=True)
    shutil.copytree(STAGE / 'dist', RELEASE / 'frontend/dist', dirs_exist_ok=True)
    run('chown', '-R', 'antv:antv', str(RELEASE))
    run('chmod', '755', str(RELEASE))
    run('chmod', '-R', 'a+rX', str(RELEASE / 'frontend'))
    require(digest(RELEASE / JAR) == JAR_HASH, 'Copied backend differs')
    require(CURRENT.resolve() == PREVIOUS, 'Concurrent release detected')
    require(digest(PREVIOUS / 'frontend/dist/index.html') == manifest['baselineIndex'], 'Concurrent frontend change')
    switch(RELEASE)
    try:
        with urllib.request.urlopen('http://127.0.0.1:8080/actuator/health', timeout=10) as response:
            require(json.load(response).get('status') == 'UP', 'Backend unhealthy')
        with urllib.request.urlopen('https://aigc.h-xz.cn/index.html', timeout=20) as response:
            require(hashlib.sha256(response.read()).hexdigest() == manifest['files']['index.html'], 'Public index mismatch')
        require(run('systemctl', 'show', '-p', 'MainPID', '--value', 'antv') == pid, 'Backend PID changed')
        require(run('systemctl', 'is-active', 'antv') == 'active', 'Backend inactive')
    except Exception:
        if CURRENT.resolve() == RELEASE:
            switch(PREVIOUS)
        raise
    result = {'release': str(RELEASE), 'rollbackRelease': str(PREVIOUS),
              'indexSha256': manifest['files']['index.html'], 'backendSha256': JAR_HASH,
              'backendPid': pid, 'backendRestarted': False, 'databaseChanged': False,
              'sessionsRevoked': False, 'health': 'UP'}
    (STAGE / 'deployment-result.json').write_text(json.dumps(result, indent=2))
    print(json.dumps(result), flush=True)


if __name__ == '__main__':
    if sys.argv[1:] == ['--check']:
        validate()
        print('REFERENCE_UI_PREFLIGHT_OK')
    elif sys.argv[1:] == ['--deploy']:
        deploy()
    else:
        raise SystemExit('Use --check or --deploy')
