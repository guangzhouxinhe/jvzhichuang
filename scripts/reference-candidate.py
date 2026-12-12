"""Assemble a local candidate from exact live bytes and explicitly scoped sources."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile


LIVE_SHA256 = "95313bd39af48a0461da0c7de7e566fc05e3521b8f5c24f527ad1233da6c8b26"
SOURCES = """
material/ProjectAssetLibraryController
material/ProjectAssetLibraryService
material/StoryboardCharacterVoiceService
material/StoryboardVideoFrameController
script/ScriptWorkflowService
script/StoryboardAgentAdapter
script/StoryboardEditorController
script/StoryboardEditorQueryService
script/StoryboardPromptCompiler
script/StoryboardPromptDocuments
video/AiVideoTaskService
video/CharacterVoiceVideoReferences
video/VideoReferenceSubsetSelector
video/VideoTaskReferenceResolver
workflowagent/agent/StoryboardAgentBootstrap
workflowagent/run/WorkflowAgentRunContract
workflowagent/run/WorkflowAgentRunner
workflowagent/run/WorkflowAgentScopeGuard
workflowagent/tool/ScreenplayToolConfiguration
workflowagent/tool/StoryboardToolDataService
workflowagent/tool/VideoFrameCatalogService
workflowagent/tool/VoiceReferenceCatalogService
""".split()
MIGRATIONS = [
    "V188__storyboard_reference_tools.sql",
    "V189__storyboard_voice_reference_tool.sql",
    "V190__storyboard_run_members.sql",
]


def sha(data):
    return hashlib.sha256(data).hexdigest()


def assemble(live, replacements, destination):
    with zipfile.ZipFile(live) as source:
        infos = source.infolist()
        names = [item.filename for item in infos]
        if len(names) != len(set(names)):
            raise ValueError("Duplicate live entries")
        with zipfile.ZipFile(destination, "x") as output:
            for item in infos:
                output.writestr(item, replacements.get(item.filename, source.read(item)))
            for name in sorted(replacements.keys() - set(names)):
                output.writestr(name, replacements[name], compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(live) as before, zipfile.ZipFile(destination) as after:
        assert after.testzip() is None
        assert set(after.namelist()) == set(before.namelist()) | replacements.keys()
        for item in before.infolist():
            assert after.read(item.filename) == replacements.get(item.filename, before.read(item))
            assert after.getinfo(item.filename).compress_type == item.compress_type
        for name, data in replacements.items():
            assert after.read(name) == data


def main():
    root = Path(__file__).resolve().parents[1]
    work = root / ".temp/reference-release-20261202"
    live = work / "live-backend.jar"
    assert sha(live.read_bytes()) == LIVE_SHA256, "Live baseline changed"
    stage_name = sys.argv[1] if len(sys.argv) > 1 else "candidate-01"
    assert stage_name.startswith("candidate-") and stage_name[10:].isdigit()
    stage = work / stage_name
    stage.mkdir(exist_ok=False)
    frozen = stage / "sources"
    inputs = {}
    for source in SOURCES:
        relative = "backend/src/main/java/com/antshorttv/" + source + ".java"
        target = frozen / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(root / relative, target)
        inputs[relative] = sha(target.read_bytes())
    replacements = {}
    for migration in MIGRATIONS:
        relative = "backend/src/main/resources/db/migration/" + migration
        target = frozen / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(root / relative, target)
        inputs[relative] = sha(target.read_bytes())
        replacements["BOOT-INF/classes/db/migration/" + migration] = target.read_bytes()
    runtime = stage / "live"
    with zipfile.ZipFile(live) as archive:
        for item in archive.infolist():
            if item.filename.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/")):
                target = (runtime / item.filename).resolve()
                assert target.is_relative_to(runtime.resolve())
                archive.extract(item, runtime)
    classes = stage / "compiled"
    classes.mkdir()
    java = Path("C:/Program Files/Java/jdk-17/bin")
    command = [str(java / "javac.exe"), "-J-Duser.language=en", "-J-Duser.country=US",
               "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "17",
               "-parameters", "-g", "-implicit:none", "-sourcepath", str(frozen),
               "-cp", str(runtime / "BOOT-INF/classes") + ";" + str(runtime / "BOOT-INF/lib/*"),
               "-d", str(classes)]
    command += [str(frozen / path) for path in inputs if path.endswith(".java")]
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace")
    (stage / "compile.log").write_text(result.stdout + result.stderr, encoding="utf-8")
    (stage / "inputs.json").write_text(json.dumps(inputs, indent=2, sort_keys=True), encoding="utf-8")
    if result.returncode or "error:" in result.stderr:
        print(result.stdout + result.stderr)
        raise SystemExit(result.returncode or 1)
    expected = {"com/antshorttv/" + source for source in SOURCES}
    for target in classes.rglob("*.class"):
        relative = target.relative_to(classes).as_posix()
        assert relative[:-6].split("$")[0] in expected, relative
        replacements["BOOT-INF/classes/" + relative] = target.read_bytes()
    for source in expected:
        assert "BOOT-INF/classes/" + source + ".class" in replacements, source
    output = stage / "reference-candidate.jar"
    assemble(live, replacements, output)
    with zipfile.ZipFile(live) as archive:
        before = {item.filename: sha(archive.read(item)) for item in archive.infolist() if not item.is_dir()}
    changed = {name: {"before": before.get(name), "after": sha(data)}
               for name, data in replacements.items() if before.get(name) != sha(data)}
    manifest = {"baselineSha256": LIVE_SHA256, "candidateSha256": sha(output.read_bytes()),
                "provenance": "Composite live binary plus isolated scoped javac output; not a clean-source build",
                "sources": inputs, "changedEntries": changed,
                "preservedEntries": len(before.keys() - changed.keys())}
    (stage / "manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")
    assert all(sha((root / path).read_bytes()) == digest for path, digest in inputs.items()), "Inputs changed during build"
    print(json.dumps({"candidate": str(output), "sha256": manifest["candidateSha256"],
                      "changedEntries": len(changed), "preservedEntries": manifest["preservedEntries"]}))


if __name__ == "__main__":
    main()
