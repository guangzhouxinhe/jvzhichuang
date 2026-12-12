import hashlib
import os
from pathlib import Path
import shutil
import time

release = Path('/opt/antv/releases/asset-origin-20261130')
assert Path('/opt/antv/current').resolve() == release
dist = release / 'frontend/dist'
index = dist / 'index.html'
original = index.read_bytes()
css = b'.storyboard-prompt-section .storyboard-prompt-heading-actions{display:flex;align-items:center;flex-wrap:nowrap;gap:8px;min-width:0;max-width:100%}.storyboard-prompt-section .storyboard-prompt-heading-actions>*{flex-shrink:0}\n'
name = 'storyboard-actions-row.' + hashlib.sha256(css).hexdigest()[:12] + '.css'
link = ('<link rel="stylesheet" href="/' + name + '">\n').encode()
assert link not in original
assert original.count(b'</head>') == 1
backup = Path('/opt/antv/backups') / ('storyboard-actions-row-' + time.strftime('%Y%m%d-%H%M%S'))
backup.mkdir(mode=0o700)
shutil.copy2(index, backup / 'index.html')
(backup / 'release.txt').write_text(str(release) + '\n')
(dist / name).write_bytes(css)
os.chmod(dist / name, 0o644)
temporary = dist / 'index.html.actions-row.tmp'
temporary.write_bytes(original.replace(b'</head>', link + b'</head>'))
shutil.copystat(index, temporary)
assert Path('/opt/antv/current').resolve() == release
os.replace(temporary, index)
assert index.read_bytes().replace(link, b'') == original
print('BACKUP=' + str(backup))
print('CSS=' + name)
print('CSS_SHA256=' + hashlib.sha256(css).hexdigest())
print('STYLESHEET_PATCH_INSTALLED')
