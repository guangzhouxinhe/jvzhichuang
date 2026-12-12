"""Build an isolated insertion patch against verified live runtime bytes."""
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import zipfile

root = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("candidate", root / "scripts/reference-candidate.py")
helper = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helper)
live = root / ".temp/reference-release-20261202/candidate-02/reference-candidate.jar"
assert helper.sha(live.read_bytes()) == "43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de"
stage = root / ".temp/insertion-release/backend"
stage.mkdir(parents=True, exist_ok=False)
runtime = stage / "runtime"
with zipfile.ZipFile(live) as archive:
    for item in archive.infolist():
        if item.filename.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/")):
            assert (runtime / item.filename).resolve().is_relative_to(runtime.resolve())
            archive.extract(item, runtime)
sources = ["ScriptWorkflowService", "ScriptWorkflowController", "ScriptWorkflowRequests"]
inputs = {}
paths = []
for name in sources:
    relative = "backend/src/main/java/com/antshorttv/script/" + name + ".java"
    target = stage / "sources" / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(root / relative, target)
    inputs[relative] = helper.sha(target.read_bytes())
    paths.append(str(target))
classes = stage / "compiled"
classes.mkdir()
command = ["C:/Program Files/Java/jdk-17/bin/javac.exe", "-J-Xmx512m", "-encoding", "UTF-8",
           "--release", "17", "-parameters", "-g", "-implicit:none", "-sourcepath", str(stage / "sources"),
           "-cp", str(runtime / "BOOT-INF/classes") + ";" + str(runtime / "BOOT-INF/lib/*"),
           "-d", str(classes), *paths]
result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace")
(stage / "compile.log").write_text(result.stdout + result.stderr, encoding="utf-8")
assert result.returncode == 0, result.stderr
replacements = {}
for file in classes.rglob("*.class"):
    relative = file.relative_to(classes).as_posix()
    assert relative.startswith("com/antshorttv/script/")
    replacements["BOOT-INF/classes/" + relative] = file.read_bytes()
migration = "backend/src/main/resources/db/migration/V191__storyboard_insertion_requests.sql"
target = stage / "sources" / migration
target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(root / migration, target)
inputs[migration] = helper.sha(target.read_bytes())
replacements["BOOT-INF/classes/db/migration/" + target.name] = target.read_bytes()
output = stage / "insertion-candidate.jar"
helper.assemble(live, replacements, output)
with zipfile.ZipFile(live) as archive:
    before = {i.filename: helper.sha(archive.read(i)) for i in archive.infolist() if not i.is_dir()}
changed = {name: {"before": before.get(name), "after": helper.sha(data)}
           for name, data in replacements.items() if before.get(name) != helper.sha(data)}
manifest = {"baselineSha256": helper.sha(live.read_bytes()), "candidateSha256": helper.sha(output.read_bytes()),
            "provenance": "Verified live binary plus isolated javac classes; not a clean-source build",
            "sources": inputs, "changedEntries": changed}
(stage / "manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")
assert all(helper.sha((root / path).read_bytes()) == digest for path, digest in inputs.items())
print(json.dumps({"candidate": str(output), "sha256": manifest["candidateSha256"], "changed": len(changed)}))
