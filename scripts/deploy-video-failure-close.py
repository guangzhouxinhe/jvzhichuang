"""Move the existing failure dismiss control without replacing live bundles."""
import hashlib
import os
from pathlib import Path
import shutil
import time

release = Path('/opt/antv/current').resolve()
assert release == Path('/opt/antv/releases/references-ui-20261202')
dist = release / 'frontend/dist'
index = dist / 'index.html'
original = index.read_bytes()
assert original.count(b'</head>') == 1
selector = '.container___CRNJ1'
assert any(selector + ' .close___gQ62F{position:absolute;top:8px;right:8px;' in p.read_text()
           for p in dist.glob('*.css'))
css = (selector + '>.close___gQ62F.ant-btn{position:static;inset:auto;z-index:auto;'
       'order:1;flex-shrink:0;width:32px;height:32px;align-self:center}'
       + selector + '>.retry___REPLACE{order:2}\n')
# The optional retry control follows dismissal rather than the error details.
import re
retries = set()
for path in dist.glob('*.css'):
    text = path.read_text()
    if selector in text:
        retries.update(re.findall(r'\.(retry___[\w]+)\{flex-shrink:0\}', text))
assert len(retries) == 1, retries
css = css.replace('retry___REPLACE', next(iter(retries))).encode()
name = 'video-failure-close.' + hashlib.sha256(css).hexdigest()[:12] + '.css'
link = ('<link rel="stylesheet" href="/' + name + '">\n').encode()
assert link not in original
backup = Path('/opt/antv/backups') / ('video-failure-close-' + time.strftime('%Y%m%d-%H%M%S'))
backup.mkdir(mode=0o700)
shutil.copy2(index, backup / 'index.html')
(backup / 'release.txt').write_text(str(release) + '\n')
(dist / name).write_bytes(css)
os.chmod(dist / name, 0o644)
temporary = dist / 'index.html.failure-close.tmp'
temporary.write_bytes(original.replace(b'</head>', link + b'</head>'))
shutil.copystat(index, temporary)
assert Path('/opt/antv/current').resolve() == release
assert index.read_bytes() == original
os.replace(temporary, index)
assert index.read_bytes().replace(link, b'') == original
print('BACKUP', backup)
print('CSS', name)
print('SHA256', hashlib.sha256(css).hexdigest())
