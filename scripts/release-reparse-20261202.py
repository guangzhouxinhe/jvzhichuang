"""Deploy the prompt overwrite patch without migrations or paid task submissions."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request

PREVIOUS = Path('/opt/antv/releases/storyboard-insertion-20261202')
RELEASE = Path('/opt/antv/releases/reparse-overwrite-20261202')
STAGE = Path('/opt/antv/reparse-release-20261202')
CURRENT = Path('/opt/antv/current')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
BASE = '67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084'
NEW = 'b1c2504976a2c197b68d3a7c58af1dba800fe45e346c3bedd09e65231b98188c'
INDEX = 'a0eaf562e5051d2010dab36097bb944637bbf7b587aa7bfc73721f3d80776a38'


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def check():
    assert os.geteuid() == 0
    assert CURRENT.resolve() == PREVIOUS, 'Release changed'
    assert digest(PREVIOUS / JAR) == BASE, 'Backend changed'
    assert digest(PREVIOUS / 'frontend/dist/index.html') == INDEX, 'Frontend changed'
    assert digest(STAGE / 'candidate.jar') == NEW
    manifest = json.loads((STAGE / 'release-manifest.json').read_text())
    for name, expected in manifest['frontendFiles'].items():
        path = (STAGE / 'dist' / name).resolve()
        assert path.is_relative_to(STAGE / 'dist')
        assert digest(path) == expected, name
    assert run('mysql', '-NBe', 'select max(cast(version as unsigned)) from ant_short_tv.flyway_schema_history where success=1') == '191'
    assert run('mysql', '-NBe', 'select count(*) from ant_short_tv.flyway_schema_history where success=0') == '0'
    assert run('systemctl', 'is-active', 'antv') == 'active'
    if RELEASE.exists():
        assert digest(RELEASE / JAR) == NEW, 'Prepared release differs'
        for name, expected in manifest['frontendFiles'].items():
            assert digest(RELEASE / 'frontend/dist' / name) == expected, name
    run('nginx', '-t')
    return manifest


def switch(destination):
    temporary = Path('/opt/antv/reparse-current-next')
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
    source = (STAGE / 'reference-release-backup.py').read_text()
    source = source.replace('/opt/antv/releases/tail-ref-20261201-102507', str(PREVIOUS))
    source = source.replace('95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26', BASE)
    namespace = {'__name__': 'reparse_backup'}
    exec(compile(source, 'reparse_backup', 'exec'), namespace)
    namespace['main']()
    snapshot = max(Path('/opt/antv/backups').glob('reference-preflight-*'), key=lambda p: p.stat().st_mtime)
    report = json.loads((snapshot / 'manifest.json').read_text())
    assert report['integrity_verified'] and report['jar_sha256'] == BASE
    if not RELEASE.exists():
        shutil.copytree(PREVIOUS, RELEASE, symlinks=True)
        shutil.copyfile(STAGE / 'candidate.jar', RELEASE / JAR)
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
                    lines.insert(index + 1, '    return 503; # reparse release maintenance\n')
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
        assert digest(PREVIOUS / 'frontend/dist/index.html') == INDEX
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
                  'finalDatabaseBackupSha256': digest(database), 'frontendIndex': manifest['frontendFiles']['index.html'],
                  'migrationsAdded': False, 'reparseSubmitted': False}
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
        if healthy():
            for path, original in configs.items():
                path.write_text(original)
            run('nginx', '-t')
            run('systemctl', 'reload', 'nginx')


if __name__ == '__main__':
    if sys.argv[1:] == ['--check']:
        check()
        print('REPARSE_PREFLIGHT_OK')
    elif sys.argv[1:] == ['--deploy']:
        deploy()
    else:
        raise SystemExit('Use --check or --deploy')
