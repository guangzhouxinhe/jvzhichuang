"""Patch one verified class, preserving every other deployed JAR entry."""
import hashlib
import pathlib
import shutil
import time
import zipfile

root = pathlib.Path('/opt/antv/current').resolve()
assert root == pathlib.Path('/opt/antv/releases/tail-ref-20261201-102507')
jar = root / 'backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar'
entry = 'BOOT-INF/classes/com/antshorttv/workflowagent/run/WorkflowAgentRunner.class'
before = pathlib.Path('/tmp/antv-WorkflowAgentRunner-before.class').read_bytes()
after = pathlib.Path('/tmp/antv-WorkflowAgentRunner-fixed.class').read_bytes()
backup = pathlib.Path('/opt/antv/backups') / ('asset-snapshot-guard-' + time.strftime('%Y%m%d-%H%M%S'))
with zipfile.ZipFile(jar) as source:
    assert source.read(entry) == before, 'Live class changed; abort'
    backup.mkdir()
    shutil.copy2(jar, backup / jar.name)
    target = jar.with_suffix('.patch.jar')
    with zipfile.ZipFile(target, 'w') as destination:
        for info in source.infolist():
            destination.writestr(info, after if info.filename == entry else source.read(info))
with zipfile.ZipFile(jar) as source, zipfile.ZipFile(target) as destination:
    changed = [name for name in source.namelist() if source.read(name) != destination.read(name)]
    assert changed == [entry], changed
shutil.copystat(jar, target)
target.replace(jar)
print('BACKUP', backup)
print('CLASS_SHA256', hashlib.sha256(after).hexdigest())
print('CHANGED', changed)
