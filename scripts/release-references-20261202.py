"""Deploy the verified reference candidate; never roll old code over v3 writes."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request

PREVIOUS = Path('/opt/antv/releases/tail-ref-20261201-102507')
RELEASE = Path('/opt/antv/releases/references-20261202-43538b36')
STAGE = Path('/opt/antv/reference-release-20261202')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
BASE_HASH = '95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26'
NEW_HASH = '43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de'


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def require(value, message):
    if not value:
        raise RuntimeError(message)


def validate():
    require(os.geteuid() == 0, 'Root required')
    require(Path('/opt/antv/current').resolve() == PREVIOUS, 'Release changed')
    require(digest(PREVIOUS / JAR) == BASE_HASH, 'Live binary changed')
    require(digest(PREVIOUS / 'frontend/dist/index.html') ==
            '726a8e156dc5ef3207bc596350ea6e9702c3e9d6347d11c19bb968bca82b5d84', 'Live index changed')
    require(digest(STAGE / 'reference-candidate.jar') == NEW_HASH, 'Candidate changed')
    manifest = json.loads((STAGE / 'frontend/manifest.json').read_text())
    for name, expected in manifest['files'].items():
        target = (STAGE / 'frontend/dist' / name).resolve()
        require(target.is_relative_to(STAGE / 'frontend/dist'), 'Unsafe artifact path')
        require(digest(target) == expected, 'Frontend digest mismatch: ' + name)
    require(run('mysql', '-NBe', 'select max(cast(version as unsigned)) from '
                'ant_short_tv.flyway_schema_history where success=1') == '187', 'Database changed')
    require(run('systemctl', 'is-active', 'antv') == 'active', 'Service not active')
    require(not RELEASE.exists(), 'Release directory already exists')
    run('nginx', '-t')
    print('REFERENCE_RELEASE_PREFLIGHT_OK', flush=True)


def deploy():
    validate()
    os.umask(0o077)
    spec = importlib.util.spec_from_file_location('backup', '/tmp/reference-release-backup-20261202.py')
    backup = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(backup)
    backup.main()
    backups = Path('/opt/antv/backups')
    snapshot = max(backups.glob('reference-preflight-*'), key=lambda p: p.stat().st_mtime)
    report_path = snapshot / 'manifest.json'
    report = json.loads(report_path.read_text())
    key = Path(report['key_file'])
    require(report['jar_sha256'] == BASE_HASH and report['integrity_verified'], 'Backup invalid')
    shutil.copytree(PREVIOUS, RELEASE, symlinks=True)
    shutil.copyfile(STAGE / 'reference-candidate.jar', RELEASE / JAR)
    # Keep old hashed assets available; the verified new index selects new bundles.
    shutil.copytree(STAGE / 'frontend/dist', RELEASE / 'frontend/dist', dirs_exist_ok=True)
    run('chown', '-R', 'antv:antv', str(RELEASE))
    run('chmod', '-R', 'a+rX', str(RELEASE / 'frontend'))
    run('chmod', '755', str(RELEASE))
    require(digest(RELEASE / JAR) == NEW_HASH, 'Staged JAR differs')
    configs = {Path('/etc/nginx/conf.d') / name: None for name in ['antv-domain.conf', 'antv-ip.conf']}
    switched = False
    maintenance = False
    stopped = False
    try:
        for path in configs:
            original = path.read_text()
            configs[path] = original
            shutil.copy2(path, snapshot / path.name)
            lines = original.splitlines(keepends=True)
            count = 0
            for index in range(len(lines) - 1, -1, -1):
                if lines[index].strip().startswith('server_name '):
                    lines.insert(index + 1, '    return 503; # reference release maintenance\n')
                    count += 1
            require(count > 0, 'No expected server block')
            path.write_text(''.join(lines))
        run('nginx', '-t')
        run('systemctl', 'reload', 'nginx')
        maintenance = True
        for attempt in range(60):
            count = run('mysql', '-NBe', "select count(*) from ant_short_tv.ai_execution_task "
                        "where status in ('PENDING','RUNNING','WAITING_EXTERNAL')")
            if count == '0':
                break
            time.sleep(2)
        require(count == '0', 'In-flight tasks did not drain; no cancellation performed')
        run('systemctl', 'stop', 'antv')
        stopped = True
        database = snapshot / 'database.sql.gz.gpg'
        backup.encrypted_archive(['mysqldump', '--single-transaction', '--quick', '--no-tablespaces',
                                  '--set-gtid-purged=OFF', '--hex-blob', '--default-character-set=utf8mb4',
                                  '--routines', '--events', '--triggers', 'ant_short_tv'], database, key)
        backup.verify_archive(database, key, sql=True)
        report['final_database_snapshot'] = 'Application stopped; public entry in maintenance; no active AI executions'
        report['artifacts'][database.name] = {'bytes': database.stat().st_size, 'sha256': digest(database)}
        report_path.write_text(json.dumps(report, indent=2))
        # A fresh login prevents already-open old editors from writing old-format documents.
        run('mysql', '-NBe', "update ant_short_tv.auth_session set status='REVOKED', revoked_at=now(), "
            "revoked_reason='reference-release-refresh', updated_at=now() where status='ACTIVE'")
        temporary = Path('/opt/antv/current-reference-next')
        require(not temporary.exists() and not temporary.is_symlink(), 'Temporary link exists')
        temporary.symlink_to(RELEASE)
        temporary.replace('/opt/antv/current')
        switched = True
        run('systemctl', 'start', 'antv')
        healthy = False
        for attempt in range(90):
            try:
                with urllib.request.urlopen('http://127.0.0.1:8080/actuator/health', timeout=3) as response:
                    healthy = json.load(response).get('status') == 'UP'
                if healthy:
                    break
            except Exception:
                pass
            time.sleep(2)
        require(healthy, 'New backend health failed; maintenance retained, no automatic old-binary rollback')
        require(run('mysql', '-NBe', 'select max(cast(version as unsigned)) from '
                    'ant_short_tv.flyway_schema_history where success=1') == '190', 'Migration version differs')
        require(run('mysql', '-NBe', 'select count(*) from ant_short_tv.flyway_schema_history where success=0') == '0',
                'Failed migration exists')
        require(run('systemctl', 'is-active', 'antv') == 'active', 'New service inactive')
        for path, original in configs.items():
            path.write_text(original)
        run('nginx', '-t')
        run('systemctl', 'reload', 'nginx')
        maintenance = False
        result = {'release': str(RELEASE), 'backup': str(snapshot), 'jarSha256': NEW_HASH,
                  'flyway': 190, 'health': 'UP', 'sessionsRevoked': True,
                  'rollback': 'Do not restore old binary after v3 writes; no automatic database restore'}
        (STAGE / 'deployment-result.json').write_text(json.dumps(result, indent=2))
        print('REFERENCE_RELEASE_HEALTHY ' + json.dumps(result), flush=True)
    except Exception:
        if not switched:
            if stopped:
                run('systemctl', 'start', 'antv')
            for path, original in configs.items():
                if original is not None:
                    path.write_text(original)
            run('nginx', '-t')
            if maintenance:
                run('systemctl', 'reload', 'nginx')
        print('REFERENCE_RELEASE_FAILED switched=' + str(switched) + ' backup=' + str(snapshot), flush=True)
        raise


if __name__ == '__main__':
    if sys.argv[1:] == ['--check']:
        validate()
    elif sys.argv[1:] == ['--deploy']:
        deploy()
    else:
        raise SystemExit('Use --check or --deploy on the verified production host')
