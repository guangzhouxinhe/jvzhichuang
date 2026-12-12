"""Guarded production cutover for storyboard relative insertion."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request

PREVIOUS = Path('/opt/antv/releases/references-ui-20261202')
RELEASE = Path('/opt/antv/releases/storyboard-insertion-20261202')
STAGE = Path('/opt/antv/insertion-release-20261202')
CURRENT = Path('/opt/antv/current')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
BASE = '43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de'
NEW = '67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084'

def run(*args):
    return subprocess.check_output(args, text=True).strip()

def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def check():
    assert os.geteuid() == 0
    assert CURRENT.resolve() == PREVIOUS, 'Release changed'
    assert digest(PREVIOUS / JAR) == BASE, 'Backend changed'
    assert digest(PREVIOUS / 'frontend/dist/index.html') == '5b12d56fd39e5a75a3e0e695093f02e12f6d9ff1a97a760fe07d1b0e4f7f3524', 'Frontend changed'
    assert digest(STAGE / 'insertion-candidate.jar') == NEW
    manifest = json.loads((STAGE / 'release-manifest.json').read_text())
    for name, expected in manifest['frontendFiles'].items():
        path = (STAGE / 'dist' / name).resolve()
        assert path.is_relative_to(STAGE / 'dist')
        assert digest(path) == expected, name
    assert run('mysql', '-NBe', 'select max(cast(version as unsigned)) from ant_short_tv.flyway_schema_history where success=1') == '190'
    assert run('mysql', '-NBe', 'select count(*) from ant_short_tv.flyway_schema_history where success=0') == '0'
    assert run('systemctl', 'is-active', 'antv') == 'active'
    assert not RELEASE.exists(), 'Release already exists'
    run('nginx', '-t')
    return manifest

def switch(destination):
    temporary = Path('/opt/antv/insertion-current-next')
    assert not temporary.exists() and not temporary.is_symlink()
    temporary.symlink_to(destination)
    temporary.replace(CURRENT)

def healthy():
    for _ in range(90):
        try:
            with urllib.request.urlopen('http://127.0.0.1:8080/actuator/health', timeout=3) as response:
                if json.load(response).get('status') == 'UP':
                    return True
        except Exception:
            pass
        time.sleep(2)
    return False

def deploy():
    manifest = check()
    # Reuse the reviewed encrypted-backup routines with this exact live baseline.
    source = (STAGE / 'reference-release-backup.py').read_text()
    source = source.replace('/opt/antv/releases/tail-ref-20261201-102507', str(PREVIOUS))
    source = source.replace('95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26', BASE)
    namespace = {'__name__': 'insertion_backup'}
    exec(compile(source, 'insertion_backup', 'exec'), namespace)
    namespace['main']()
    snapshot = max(Path('/opt/antv/backups').glob('reference-preflight-*'), key=lambda p: p.stat().st_mtime)
    report = json.loads((snapshot / 'manifest.json').read_text())
    assert report['integrity_verified'] and report['jar_sha256'] == BASE
    shutil.copytree(PREVIOUS, RELEASE, symlinks=True)
    shutil.copyfile(STAGE / 'insertion-candidate.jar', RELEASE / JAR)
    shutil.copytree(STAGE / 'dist', RELEASE / 'frontend/dist', dirs_exist_ok=True)
    run('chown', '-R', 'antv:antv', str(RELEASE))
    run('chmod', '755', str(RELEASE))
    run('chmod', '-R', 'a+rX', str(RELEASE / 'frontend'))
    configs = {}
    stopped = False
    switched = False
    try:
        for name in ['antv-domain.conf', 'antv-ip.conf']:
            path = Path('/etc/nginx/conf.d') / name
            original = path.read_text()
            configs[path] = original
            lines = original.splitlines(keepends=True)
            count = 0
            for index in range(len(lines) - 1, -1, -1):
                if lines[index].strip().startswith('server_name '):
                    lines.insert(index + 1, '    return 503; # insertion release maintenance\n')
                    count += 1
            assert count > 0
            path.write_text(''.join(lines))
        run('nginx', '-t')
        run('systemctl', 'reload', 'nginx')
        count = 'unknown'
        for _ in range(60):
            count = run('mysql', '-NBe', "select count(*) from ant_short_tv.ai_execution_task where status in ('PENDING','RUNNING','WAITING_EXTERNAL')")
            if count == '0':
                break
            time.sleep(2)
        assert count == '0', 'Active tasks remain; no cancellation or cutover'
        assert CURRENT.resolve() == PREVIOUS and digest(PREVIOUS / JAR) == BASE
        run('systemctl', 'stop', 'antv')
        stopped = True
        database = snapshot / 'final-database.sql.gz.gpg'
        key = Path(report['key_file'])
        namespace['encrypted_archive'](['mysqldump', '--single-transaction', '--quick', '--no-tablespaces',
            '--set-gtid-purged=OFF', '--hex-blob', '--default-character-set=utf8mb4', '--routines', '--events', '--triggers',
            'ant_short_tv'], database, key)
        namespace['verify_archive'](database, key, sql=True)
        switch(RELEASE)
        switched = True
        run('systemctl', 'start', 'antv')
        assert healthy(), 'Candidate unhealthy'
        assert run('mysql', '-NBe', 'select max(cast(version as unsigned)) from ant_short_tv.flyway_schema_history where success=1') == '191'
        assert run('mysql', '-NBe', 'select count(*) from ant_short_tv.flyway_schema_history where success=0') == '0'
        assert digest(RELEASE / JAR) == NEW
        result = {'release': str(RELEASE), 'rollback': str(PREVIOUS), 'backup': str(snapshot),
                  'backendSha256': NEW, 'flyway': 191, 'health': 'UP', 'sessionsRevoked': False,
                  'finalDatabaseBackupSha256': digest(database), 'frontendIndex': manifest['frontendFiles']['index.html']}
        (STAGE / 'deployment-result.json').write_text(json.dumps(result, indent=2))
        print(json.dumps(result), flush=True)
    except Exception:
        if switched:
            run('systemctl', 'stop', 'antv')
            switch(PREVIOUS)
        if stopped:
            run('systemctl', 'start', 'antv')
            assert healthy(), 'Rollback backend failed; maintenance retained'
        raise
    finally:
        # Restore public access only when a running backend is healthy.
        if healthy():
            for path, original in configs.items():
                path.write_text(original)
            run('nginx', '-t')
            run('systemctl', 'reload', 'nginx')

if __name__ == '__main__':
    if sys.argv[1:] == ['--check']:
        check()
        print('INSERTION_PREFLIGHT_OK')
    elif sys.argv[1:] == ['--deploy']:
        deploy()
    else:
        raise SystemExit('Use --check or --deploy')
