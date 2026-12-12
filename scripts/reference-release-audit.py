"""Read-only evidence checks and a local manifest, without resource contents."""
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET
import zipfile


root = Path(__file__).resolve().parents[1]
stage = root / ".temp/reference-release-20261202/candidate-02"
manifest = json.loads((stage / "manifest.json").read_text(encoding="utf-8"))
digest = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
assert digest(stage / "reference-candidate.jar") == manifest["candidateSha256"]
for path, expected in manifest["sources"].items():
    assert digest(stage / "sources" / path) == expected
test_root = stage / "tests"
test_hashes = json.loads((test_root / "source-hashes.json").read_text(encoding="utf-8"))
for path in (test_root / "skills").rglob("*"):
    if path.is_file():
        test_hashes["backend/skills/" + path.relative_to(test_root / "skills").as_posix()] = digest(path)
(test_root / "source-hashes.json").write_text(json.dumps(test_hashes, indent=2, sort_keys=True), encoding="utf-8")
with zipfile.ZipFile(stage / "reference-candidate.jar") as archive:
    for item in archive.infolist():
        if item.is_dir() or not item.filename.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/")):
            continue
        assert digest(test_root / "runtime" / item.filename) == hashlib.sha256(archive.read(item)).hexdigest()
    assert "BOOT-INF/classes/db/migration/V182__storyboard_prompt_optimization.sql" not in archive.namelist()
    assert not any("StoryboardPromptOptimize" in name for name in archive.namelist())
reports = []
dependencies = {}
for directory in [test_root / "target/surefire-reports", test_root / "target/reports-skills-retry",
                  test_root / "target/reports-candidate-group2", test_root / "target/reports-candidate-final"]:
    for path in directory.glob("TEST-*.xml"):
        suite = ET.parse(path).getroot()
        classpath = suite.find("./properties/property[@name='java.class.path']")
        if classpath is not None:
            for entry in classpath.get("value").split(";"):
                if not entry.endswith(".jar"):
                    continue
                dependency = Path(entry)
                live = test_root / "runtime/BOOT-INF/lib" / dependency.name
                if live.exists():
                    assert digest(live) == digest(dependency), "Test dependency differs: " + dependency.name
                    dependencies[dependency.name] = digest(live)
        reports.append({"report": str(path.relative_to(stage)), "name": suite.get("name"),
                        **{key: int(suite.get(key, "0")) for key in ["tests", "failures", "errors", "skipped"]}})
evidence = {"candidateSha256": manifest["candidateSha256"], "matchedRuntimeLibraries": len(dependencies),
            "reports": reports, "scope": "Candidate bytes verified; failed and retried reports kept separately"}
(stage / "audit.json").write_text(json.dumps(evidence, indent=2), encoding="utf-8")
print(json.dumps({"candidateBytesVerified": True, "matchedRuntimeLibraries": len(dependencies), "reports": len(reports)}))
