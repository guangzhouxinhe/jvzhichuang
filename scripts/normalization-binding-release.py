"""Add only the approved normalization instruction to the current release."""
import hashlib
import json
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import time
import urllib.request
import zipfile

PREFIX = "以下已包含完整资产清单、全部剧集原文及绑定。一次分析全部输入，直接调用 save_asset_normalization 提交完整结果。\n"
RULE = ("bindings 是当前有效绑定；splits.bindingIds 只能从 bindings 中选择，且 asset_type、asset_id 必须与拆分源资产一致。"
        "historicalBindings 仅供身份判断和合并证据参考，不能用于拆分。"
        "没有当前 bindings 的资产不得拆分；历史绑定仍可用于有原文证据的合并判断。\n")
ENTRY = 'BOOT-INF/classes/com/antshorttv/script/AssetNormalizationService.class'
BASE = '/opt/antv/releases/20261205-storyboard-missing-assets'
EXPECTED = '7cb0a62a7e48ebe2c9776dde37da5225dfbf1b14d3f219dd87584b16213edbe5'
RELEASE = Path('/opt/antv/releases/normalization-bindings-20261206')
JAR = 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'


def digest(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def patch_class(data):
    assert data[:4] == b'\xca\xfe\xba\xbe'
    count = struct.unpack_from('>H', data, 8)[0]
    offset, index, hits = 10, 1, 0
    output = bytearray(data[:10])
    sizes = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4,
             11: 4, 12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    while index < count:
        start = offset
        tag = data[offset]
        offset += 1
        if tag == 1:
            length = struct.unpack_from('>H', data, offset)[0]
            value = data[offset + 2:offset + 2 + length]
            offset += 2 + length
            if value.startswith(PREFIX.encode()):
                assert RULE.encode() not in value, 'Already patched'
                value = PREFIX.encode() + RULE.encode() + value[len(PREFIX.encode()):]
                assert len(value) < 65536
                output.extend(b'\x01' + struct.pack('>H', len(value)) + value)
                hits += 1
            else:
                output.extend(data[start:offset])
        else:
            offset += sizes[tag]
            output.extend(data[start:offset])
            if tag in (5, 6):
                index += 1
        index += 1
    assert hits == 1, hits
    output.extend(data[offset:])
    return bytes(output)


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def prepare():
    current = Path('/opt/antv/current').resolve()
    assert str(current) == BASE, current
    assert digest(current / JAR) == EXPECTED, 'Live JAR changed'
    assert not RELEASE.exists(), 'Release already exists'
    shutil.copytree(current, RELEASE, symlinks=True)
    source = current / JAR
    destination = RELEASE / JAR
    with zipfile.ZipFile(source) as old, zipfile.ZipFile(destination, 'w') as new:
        for info in old.infolist():
            data = old.read(info)
            new.writestr(info, patch_class(data) if info.filename == ENTRY else data)
    with zipfile.ZipFile(source) as old, zipfile.ZipFile(destination) as new:
        assert old.namelist() == new.namelist()
        changed = [name for name in old.namelist() if old.read(name) != new.read(name)]
        assert changed == [ENTRY], changed
    subprocess.check_call(['chown', '-R', 'antv:antv', str(RELEASE)])
    manifest = {'base': BASE, 'baseSha256': EXPECTED, 'release': str(RELEASE),
                'sha256': digest(destination), 'changed': changed}
    (RELEASE / 'normalization-binding-manifest.json').write_text(json.dumps(manifest, indent=2))
    print(json.dumps(manifest))


def switch(target):
    link = Path('/opt/antv/normalization-current-next')
    assert not link.exists() and not link.is_symlink()
    link.symlink_to(target)
    link.replace('/opt/antv/current')


def health():
    for _ in range(60):
        try:
            with urllib.request.urlopen('http://127.0.0.1:8080/actuator/health', timeout=3) as r:
                if json.load(r).get('status') == 'UP':
                    return True
        except Exception:
            pass
        time.sleep(2)
    return False


def deploy():
    manifest = json.loads((RELEASE / 'normalization-binding-manifest.json').read_text())
    assert str(Path('/opt/antv/current').resolve()) == BASE
    assert digest(Path(BASE) / JAR) == EXPECTED
    assert digest(RELEASE / JAR) == manifest['sha256']
    assert run('systemctl', 'is-active', 'antv') == 'active'
    subprocess.check_call(['systemctl', 'stop', 'antv'])
    try:
        switch(RELEASE)
        subprocess.check_call(['systemctl', 'start', 'antv'])
        assert health(), 'Health check failed'
        assert run('systemctl', 'is-active', 'antv') == 'active'
        print('DEPLOYED', RELEASE, manifest['sha256'])
    except BaseException:
        subprocess.call(['systemctl', 'stop', 'antv'])
        switch(BASE)
        subprocess.check_call(['systemctl', 'start', 'antv'])
        print('ROLLED_BACK', BASE, 'HEALTH', health())
        raise


if __name__ == '__main__':
    if sys.argv[1] == 'class':
        Path(sys.argv[3]).write_bytes(patch_class(Path(sys.argv[2]).read_bytes()))
    elif sys.argv[1] == 'prepare':
        prepare()
    elif sys.argv[1] == 'deploy':
        deploy()
    else:
        raise ValueError(sys.argv[1])
