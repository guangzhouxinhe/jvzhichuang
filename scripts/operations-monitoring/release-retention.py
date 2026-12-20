"""antv-prod only. Plan by receipt chain; require an off-host archive acknowledgement."""
import collections
import datetime as dt
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess as sp
import sys

APP = Path('/opt/antv')
ROOT = APP / 'releases'
STATE = Path('/var/lib/antv-release-retention')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
INDEX = 'frontend/dist/index.html'
RECEIPT = 'release-receipt.json'
# This release rolls back by flag only. Its previous field is lineage, not a safe JAR.
FLAG_ONLY_RELEASE = 'video-snapshot-2b9fbd6-y4e8ekbf'
FLAG_ONLY_RECEIPT = '403c05ba0375e6cb137dc71fe8bb880fdd4b3a7c6893d3e67531902c3d68bfa9'
INITIAL_PLAN = '7a5e58e7183547867fefbe63fba2c49902dd0657db7b9ed7f835498746cedc59'
INITIAL_LIST = 'fb305e7b2f93186439ebbbe8f5fa7251a38a7d1cefb896df8c59830388156106'
META = {RECEIPT, 'frontend-hashes.json', 'frontend-manifest.json',
        'previous-contract.md', 'previous-release.txt', 'split-SKILL.md'}
NOW = dt.timezone(dt.timedelta(hours=8))
LOCKS = [Path('/run/lock/antv-capacity.lock')] + [
    APP / n for n in ('deploy.lock', '.deployment.lock', 'deployment.lock', 'release.lock')]


def check(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def digest(path):
    with path.open('rb') as file:
        return hashlib.file_digest(file, 'sha256').hexdigest()


def audit(event, **data):
    line = json.dumps(dict(time=dt.datetime.now(NOW).isoformat(), event=event, **data))
    with (STATE / 'audit.jsonl').open('a') as file:
        file.write(line + '\n')
        file.flush()
        os.fsync(file)
    print(line, flush=True)


def guard_time():
    now = dt.datetime.now(NOW)
    check(now.hour == 3 and now.minute < 50, 'outside 03:00-03:50 Beijing')
    check(sp.check_output(['timedatectl', 'show', '-p', 'NTPSynchronized', '--value'],
                          text=True).strip() == 'yes', 'time not synchronized')


def baseline():
    pid = int(sp.check_output(['systemctl', 'show', 'antv', '-p', 'MainPID', '--value']))
    check(pid > 1 and (APP / 'current').is_symlink(), 'no active release')
    front = (APP / 'current').resolve(strict=True)
    proc = Path('/proc') / str(pid)
    cwd = (proc / 'cwd').resolve(strict=True)
    check(front.parent == ROOT and cwd.parent.parent == ROOT and cwd.name == 'backend',
          'unexpected runtime paths')
    check(any(os.readlink(f) == str(cwd.parent / JAR) for f in (proc / 'fd').iterdir()),
          'cannot verify open backend JAR')
    return front, cwd.parent, pid


def receipt(d):
    check(d.parent == ROOT and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{1,149}', d.name)
          and d.resolve(strict=True) == d, 'invalid release path')
    for p in (d, d / RECEIPT):
        s = p.lstat()
        check(s.st_uid == 0 and not s.st_mode & 0o022 and not p.is_symlink(),
              'untrusted release or receipt')
    return json.loads((d / RECEIPT).read_text())


def policy():
    front, back, pid = baseline()
    keep = {front, back}
    chain = []
    d = front
    check(digest(STATE / 'initial.list') == INITIAL_LIST, 'initial list changed')
    initial = set((STATE / 'initial.list').read_text().splitlines())
    while d.is_dir() and d.parent == ROOT:
        check(d not in chain, 'receipt cycle')
        r = receipt(d)
        if d.name == FLAG_ONLY_RELEASE:
            check(digest(d / RECEIPT) == FLAG_ONLY_RECEIPT, 'flag-only receipt changed')
        protect = len(keep - {front, back}) < 6 or d in keep
        if protect or d.name not in initial:
            check(r.get('health') == 'UP' and r.get('status', 'ACTIVE') == 'ACTIVE'
                  and r.get('activatedAt') and (d / INDEX).is_file()
                  and (d / JAR).is_file(), 'unverified protected release')
        if protect:
            keep.add(d)
        chain.append(d)
        prev = r.get('previous')
        if not prev:
            break
        if d.name != FLAG_ONLY_RELEASE:
            check(r.get('rollback', prev) == prev, 'nonstandard rollback target')
        d = Path(prev)
        check(d.parent == ROOT, 'unknown predecessor')
    check(set(ROOT.iterdir()) == set(chain), 'unregistered or disconnected release')
    check(len(keep - {front, back}) >= 6, 'fewer than six verified previous releases')
    return (front, back, pid), [p.name for p in chain if p in keep], [
        p.name for p in chain if p not in keep]


def inventory(names):
    links = collections.Counter()
    expected = {}
    total = 0
    signatures = {}
    device = ROOT.stat().st_dev
    for d in ROOT.iterdir():
        r = receipt(d)
        key = hashlib.sha256()
        size = 0
        for p in [d, *sorted(d.rglob('*'))]:
            rel = str(p.relative_to(d))
            s = p.lstat()
            check(s.st_dev == device, 'device boundary')
            key.update(repr((rel, s.st_ino, s.st_mode, s.st_uid, s.st_gid,
                             s.st_size, s.st_mtime_ns)).encode())
            if stat.S_ISLNK(s.st_mode):
                dest = os.readlink(p)
                if rel == 'backend':
                    target = Path(dest)
                    check(target.parent.parent == ROOT and target.name == 'backend'
                          and p.resolve(strict=True) == target and (target.parent.name not in names
                          or (d.name in names and names.index(d.name) < names.index(target.parent.name))),
                          'invalid backend dependency')
                else:
                    check(rel == 'backend/env' and dest == '/opt/antv/shared/env',
                          'unrecognized symlink')
                key.update(dest.encode())
            elif stat.S_ISREG(s.st_mode):
                check(rel in META or rel == JAR or (rel.startswith('frontend/dist/')
                      and not p.name.startswith('.')), 'unrecognized release content')
                links[s.st_ino] += 1
                expected[s.st_ino] = s.st_nlink
                size += s.st_size
            else:
                check(stat.S_ISDIR(s.st_mode), 'special file')
        check(size <= 512 * 1024**2, 'release over 512 MiB')
        if d.name in names:
            total += size
        check(digest(d / JAR) == r['jar_sha256'], 'JAR mismatch: ' + d.name)
        key.update(digest(d / RECEIPT).encode())
        signatures[d.name] = key.hexdigest()
    check(dict(links) == expected, 'unexplained hard link')
    return signatures, total


def idle(names):
    needle = re.compile(rb'/opt/antv/releases/(?:' + b'|'.join(
        re.escape(n.encode()) for n in names) + rb')(?=/|$|\s|\x00)')
    check(not needle.search(Path('/proc/self/mountinfo').read_bytes()), 'mount under target')
    for proc in Path('/proc').glob('[0-9]*'):
        try:
            cmd = (proc / 'cmdline').read_bytes()
            check(not re.search(rb'(^|/)(mysqldump|mysqlpump|xtrabackup|mydumper|mariabackup)\x00',
                                cmd), 'backup active')
            check(not needle.search(cmd) and not needle.search((proc / 'maps').read_bytes()),
                  'process reference')
            for link in [proc / 'cwd', proc / 'root', *(proc / 'fd').iterdir()]:
                try:
                    check(not needle.search(os.readlink(link).encode()), 'busy release')
                except FileNotFoundError:
                    continue
        except (FileNotFoundError, ProcessLookupError):
            continue
    for base in (APP, Path('/etc/systemd/system'), Path('/etc/nginx'), Path('/etc/cron.d')):
        for p in (base.iterdir() if base == APP else base.rglob('*')):
            if p.is_symlink():
                check(not needle.search(str(p.resolve()).encode()), 'external symlink')
            elif base != APP and p.is_file():
                check(not needle.search(p.read_bytes()), 'configuration reference')


def compare(archive):
    with sp.Popen(['zstd', '-qdc', '--long=29', archive], stdout=sp.PIPE) as proc:
        result = sp.run(['tar', '--compare', '-C', ROOT, '-f', '-'], stdin=proc.stdout)
        proc.stdout.close()
        check(not result.returncode and proc.wait() == 0, 'archive mismatch')


def verify_tree(archive, names):
    # tar --compare alone does not reject extra files added after archival.
    archived = sp.check_output(['tar', '-I', 'zstd --long=29', '-tf', archive],
                               text=True).splitlines()
    contents = {p.relative_to(ROOT).as_posix() for n in names
                for p in [ROOT / n, *(ROOT / n).rglob('*')]}
    check({n.rstrip('/') for n in archived} == contents, 'archive contents differ')
    compare(archive)


def capacity():
    return shutil.disk_usage(ROOT).free


def run(action, token):
    check(action in ('plan', 'prepare', 'apply'), 'unknown operation')
    check(os.geteuid() == 0 and ROOT.resolve() == ROOT and STATE.resolve() == STATE
          and STATE.stat().st_uid == 0 and not STATE.stat().st_mode & 0o077, 'unsafe roots')
    if action != 'plan':
        guard_time()
    before = baseline()
    locks = []
    for path in LOCKS:
        fd = os.open(path, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
        locks.append(fd)
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    live, keep, names = policy()
    check(live == before, 'runtime changed while acquiring locks')
    if not names:
        audit('nothing-to-do', keep=keep)
        return
    idle(names)
    signatures, size = inventory(names)
    manifest = dict(keep=keep, candidates=names, signatures=signatures, size=size,
                    current=str(live[0]), backend=str(live[1]), pid=live[2])
    code = hashlib.sha256(json.dumps(manifest, sort_keys=True).encode()).hexdigest()
    audit('dry-run', plan=code, **manifest)
    if action == 'plan':
        return
    check(not (STATE / 'pending').exists(), 'previous operation unresolved')
    if action == 'apply':
        check(token.startswith(code + ':'), 'off-host plan changed')
    if (STATE / 'initial.tar.zst').exists() and code == INITIAL_PLAN:
        check(names == (STATE / 'initial.list').read_text().splitlines(),
              'initial plan changed')
        archive = STATE / 'initial.tar.zst'
    else:
        archive = STATE / (code + '.tar.zst')
        if not archive.exists() and action == 'prepare':
            check(capacity() > 10 * 1024**3 + size, 'archive space insufficient')
            check(not [f for f in STATE.glob('*.tar.zst*') if f.name != 'initial.tar.zst'],
                  'uncollected archive')
            partial = archive.with_suffix('.zst.partial')
            with sp.Popen(['tar', '--one-file-system', '-C', ROOT, '-cf', '-', '--', *names],
                          stdout=sp.PIPE) as proc:
                result = sp.run(['zstd', '-q', '-1', '--long=29', '-T1', '-o', partial],
                                stdin=proc.stdout)
                proc.stdout.close()
                check(not result.returncode and proc.wait() == 0, 'archive failed')
            partial.rename(archive)
    sha = digest(archive)
    verify_tree(archive, names)
    audit('verified', archive=archive.name, sha256=sha, plan=code)
    if action != 'apply':
        return
    check(token == code + ':' + sha, 'off-host acknowledgement mismatch')
    check(shutil.rmtree.avoids_symlink_attacks, 'unsafe rmtree')
    check(policy() == (live, keep, names) and inventory(names)[0] == signatures,
          'plan changed')
    # Recheck every unit. Newer symlink owners must go before their targets.
    parent = os.open(ROOT, os.O_DIRECTORY | os.O_NOFOLLOW)
    private = os.open(STATE, os.O_DIRECTORY | os.O_NOFOLLOW)
    inode = {n: (ROOT / n).lstat().st_ino for n in names}
    initial = capacity()
    for index, name in enumerate(names):
        guard_time()
        check(baseline() == live and set(os.listdir(parent)) == set(keep + names[index:]),
              'release changed')
        idle(names[index:])
        check(os.stat(name, dir_fd=parent, follow_symlinks=False).st_ino == inode[name],
              'replaced directory')
        check(not os.path.lexists(STATE / 'pending'), 'pending work')
        audit('intent', name=name, plan=code, archive=sha, available=capacity())
        os.rename(name, 'pending', src_dir_fd=parent, dst_dir_fd=private)
        check(os.stat('pending', dir_fd=private, follow_symlinks=False).st_ino == inode[name],
              'moved identity mismatch')
        guard_time()
        shutil.rmtree('pending', dir_fd=private)
        audit('retired', name=name, available=capacity())
    check(policy() == (live, keep, []), 'unexpected final release set')
    sp.run(['systemctl', 'is-active', 'antv', 'nginx'], check=True)
    guard_time()
    check(digest(archive) == sha, 'staging file changed')
    audit('staging-unlink', archive=archive.name, sha256=sha)
    archive.unlink()
    audit('complete', keep=keep, plan=code, free_delta=capacity() - initial)


if __name__ == '__main__':
    os.umask(0o077)
    try:
        run(sys.argv[1] if len(sys.argv) > 1 else 'plan', sys.argv[2] if len(sys.argv) > 2 else '')
    except Exception as error:
        audit('stopped', error=str(error))
        raise
