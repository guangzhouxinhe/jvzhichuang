"""Server-only encrypted preflight backup; never changes the running application."""
import datetime
import gzip
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys


def sha256(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def encrypted_archive(command, target, key):
    producer = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    compressor = subprocess.Popen(['gzip', '-c'], stdin=producer.stdout, stdout=subprocess.PIPE)
    producer.stdout.close()
    encrypted = subprocess.run([
        'gpg', '--batch', '--yes', '--pinentry-mode', 'loopback', '--passphrase-file', str(key),
        '--symmetric', '--cipher-algo', 'AES256', '--output', str(target),
    ], stdin=compressor.stdout, capture_output=True)
    compressor.stdout.close()
    error = producer.stderr.read()
    codes = [producer.wait(), compressor.wait(), encrypted.returncode]
    if any(codes):
        raise RuntimeError(f'Backup pipeline failed: {codes}; stderr bytes={len(error)}')
    os.chmod(target, 0o600)


def verify_archive(path, key, sql=False):
    decrypt = subprocess.Popen([
        'gpg', '--batch', '--pinentry-mode', 'loopback', '--passphrase-file', str(key),
        '--decrypt', str(path),
    ], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if sql:
        tail = b''
        with gzip.GzipFile(fileobj=decrypt.stdout) as stream:
            while chunk := stream.read(1024 * 1024):
                tail = (tail + chunk)[-4096:]
        assert b'Dump completed on' in tail, 'Incomplete SQL dump'
    else:
        checked = subprocess.run(['tar', '-tzf', '-'], stdin=decrypt.stdout,
                                 stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        assert checked.returncode == 0, 'Unreadable archive'
    decrypt.stdout.close()
    decrypt.stderr.read()
    assert decrypt.wait() == 0, 'Decryption or integrity validation failed'


def main():
    assert os.geteuid() == 0, 'Root-only server backup'
    os.umask(0o077)
    release = Path('/opt/antv/current').resolve(strict=True)
    assert release == Path('/opt/antv/releases/tail-ref-20261201-102507'), 'Release changed'
    jar = release / 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
    assert sha256(jar) == '95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26', 'Binary changed'
    assert subprocess.check_output(['systemctl', 'is-active', 'antv'], text=True).strip() == 'active'
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    name = f'reference-preflight-{stamp}-{secrets.token_hex(3)}'
    root = Path('/opt/antv/backups') / name
    keys = Path('/root/.antv-backup-keys')
    keys.mkdir(mode=0o700, exist_ok=True)
    key = keys / f'{name}.key'
    with key.open('x') as stream:
        stream.write(secrets.token_urlsafe(48))
    root.mkdir(mode=0o700)
    report = {'directory': str(root), 'key_file': str(key), 'release': str(release),
              'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat(),
              'scope': 'database, runtime, shared env/skills, service and nginx configuration',
              'limits': 'Live preflight snapshot; no cross-filesystem transaction or COS media backup. Not final cutover backup.'}
    (root / 'manifest.json').write_text(json.dumps(report, indent=2))
    encrypted_archive(['mysqldump', '--single-transaction', '--quick', '--no-tablespaces',
                       '--set-gtid-purged=OFF', '--hex-blob', '--default-character-set=utf8mb4',
                       '--routines', '--events', '--triggers', 'ant_short_tv'], root / 'database.sql.gz.gpg', key)
    encrypted_archive(['tar', '-C', str(release), '-cf', '-',
                       'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar', 'frontend/dist'],
                      root / 'runtime.tar.gz.gpg', key)
    config = ['opt/antv/shared/env', 'opt/antv/shared/workflow-skills',
              str(release / 'backend/application.properties').lstrip('/'),
              'etc/systemd/system/antv.service', 'etc/nginx', 'root/.my.cnf']
    for extra in ['etc/systemd/system/antv.service.d', 'etc/letsencrypt']:
        if Path('/' + extra).exists():
            config.append(extra)
    encrypted_archive(['tar', '-C', '/', '-cf', '-', *config], root / 'configuration.tar.gz.gpg', key)
    for path in sorted(root.glob('*.gpg')):
        verify_archive(path, key, sql=path.name.startswith('database'))
    assert Path('/opt/antv/current').resolve() == release, 'Release changed during backup'
    assert sha256(jar) == '95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26'
    assert subprocess.check_output(['systemctl', 'is-active', 'antv'], text=True).strip() == 'active'
    report.update({'finished_at': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                   'jar_sha256': sha256(jar), 'integrity_verified': True,
                   'artifacts': {p.name: {'bytes': p.stat().st_size, 'sha256': sha256(p)}
                                 for p in sorted(root.glob('*.gpg'))}})
    (root / 'manifest.json').write_text(json.dumps(report, indent=2))
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    if sys.argv[1:] == ['--help']:
        print('Run as root on the verified production host. Creates encrypted backup only; no restore or cutover.')
    else:
        main()
