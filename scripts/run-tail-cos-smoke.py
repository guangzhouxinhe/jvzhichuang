"""Run storage-only acceptance using deployed dependencies, without starting the app."""
import hashlib
from pathlib import Path
import subprocess
import zipfile


def main():
    root = Path(__file__).resolve().parent
    jar = Path('/opt/antv/current/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar').resolve()
    runtime = root / 'runtime'
    runtime.mkdir(exist_ok=False)
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    print('Runtime JAR SHA-256:', digest, flush=True)
    with zipfile.ZipFile(jar) as archive:
        for member in archive.infolist():
            if not member.filename.startswith(('BOOT-INF/classes/', 'BOOT-INF/lib/')):
                continue
            target = (runtime / member.filename).resolve()
            if not target.is_relative_to(runtime.resolve()):
                raise ValueError('Unsafe archive path')
            archive.extract(member, runtime)
    classpath = ':'.join(str(path) for path in (
        root / 'tail-cos-smoke.jar', runtime / 'BOOT-INF/classes', runtime / 'BOOT-INF/lib/*'))
    # Only the named synthetic file and the confirmed production bucket are accepted here.
    result = subprocess.run([
        'java', '-Xmx128m', '-cp', classpath, 'com.antshorttv.storage.TailCosSmoke',
        '/tmp/antv-tail-smoke-E1ntQZ/tail.mp4', 'jvzhichuang-1300885142', 'ap-guangzhou',
    ], timeout=600, check=False)
    raise SystemExit(result.returncode)


if __name__ == '__main__':
    main()
