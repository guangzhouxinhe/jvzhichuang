"""Restore one verified encrypted snapshot to a new isolated schema, never production."""
import gzip
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys

BACKUP = Path('/opt/antv/backups/reference-preflight-20261202T013116Z-fc85f8')
SCHEMA = 'antv_reference_restore_20261202_fc85f8'
USER = 'reference_check_fc85f8'
ROOT = Path('/opt/antv/reference-preflight-20261202-fc85f8')


def mysql(sql):
    return subprocess.check_output(['mysql', '--batch', '--skip-column-names'], input=sql, text=True).strip()


def verify_restored():
    client = ['mysql', f'--defaults-file={ROOT / "mysql.cnf"}', '--no-login-paths', '--batch', '--skip-column-names']
    identity = subprocess.check_output([*client, '-e', 'SELECT CURRENT_USER()'], text=True).strip()
    assert identity == f'{USER}@127.0.0.1', f'Unexpected identity: {identity}'
    metadata = subprocess.check_output([*client, SCHEMA, '-e',
        'SELECT count(*) FROM information_schema.tables WHERE table_schema=DATABASE(); '
        'SELECT count(*) FROM storyboard; '
        'SELECT max(cast(version as unsigned)) FROM flyway_schema_history WHERE success=1'], text=True).strip()
    assert metadata.splitlines() == ['187', '2098', '187'], f'Unexpected restored metadata: {metadata}'
    grants = subprocess.check_output([*client, '-e', 'SHOW GRANTS'], text=True)
    assert f'`{SCHEMA}`.*' in grants
    assert all(' ON *.* ' not in line or line.startswith('GRANT USAGE ON *.* ') for line in grants.splitlines())
    denied = subprocess.run([*client, 'ant_short_tv', '-e', 'SELECT 1'], capture_output=True)
    assert denied.returncode != 0 and b'1044' in denied.stderr, 'Production access must be denied'
    result = {'schema': SCHEMA, 'directory': str(ROOT), 'tables': 187, 'storyboards': 2098,
              'flyway_version': 187, 'restricted_user': USER, 'restore_passed': True,
              'production_access_denied': True, 'production_modified': False,
              'retained_for_migration_check': True}
    (ROOT / 'restore-result.json').write_text(json.dumps(result, indent=2))
    print(json.dumps(result, indent=2))


def main():
    assert os.geteuid() == 0
    os.umask(0o077)
    if sys.argv[1:] == ['--verify-existing']:
        verify_restored()
        return
    report = json.loads((BACKUP / 'manifest.json').read_text())
    dump = BACKUP / 'database.sql.gz.gpg'
    with dump.open('rb') as stream:
        assert hashlib.file_digest(stream, 'sha256').hexdigest() == report['artifacts'][dump.name]['sha256']
    assert not mysql(f"SELECT schema_name FROM information_schema.schemata WHERE schema_name='{SCHEMA}'"), 'Schema already exists'
    assert not mysql(f"SELECT user FROM mysql.user WHERE user='{USER}'"), 'User already exists'
    root = ROOT
    root.mkdir(mode=0o700)
    password = secrets.token_hex(24)
    mysql(f"CREATE DATABASE `{SCHEMA}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; "
          f"CREATE USER '{USER}'@'127.0.0.1' IDENTIFIED BY '{password}'; "
          f"GRANT ALL ON `{SCHEMA}`.* TO '{USER}'@'127.0.0.1'")
    config = root / 'mysql.cnf'
    config.write_text(f'[client]\nprotocol=TCP\nhost=127.0.0.1\nport=3306\nuser={USER}\npassword={password}\n')
    (root / 'database.properties').write_text(
        f'url=jdbc:mysql://127.0.0.1:3306/{SCHEMA}\nuser={USER}\npassword={password}\n')
    decrypt = subprocess.Popen(['gpg', '--batch', '--pinentry-mode', 'loopback', '--passphrase-file',
        report['key_file'], '--decrypt', str(dump)], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    client = ['mysql', f'--defaults-file={config}', '--no-login-paths']
    identity = subprocess.check_output([*client, '--batch', '--skip-column-names', '-e', 'SELECT CURRENT_USER()'], text=True).strip()
    assert identity == f'{USER}@127.0.0.1', 'Refuse restore with another account'
    restore = subprocess.Popen([*client, '--binary-mode', SCHEMA],
        stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    with gzip.GzipFile(fileobj=decrypt.stdout) as stream:
        while chunk := stream.read(1024 * 1024):
            restore.stdin.write(chunk)
    restore.stdin.close()
    restore_error = restore.stderr.read()
    decrypt.stdout.close()
    decrypt.stderr.read()
    codes = [decrypt.wait(), restore.wait()]
    assert not any(codes), f'Restore failed: {codes}, stderr bytes={len(restore_error)}; isolated schema retained'
    verify_restored()


if __name__ == '__main__':
    main()
