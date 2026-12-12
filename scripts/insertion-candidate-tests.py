"""Reuse the established isolated test harness with insertion-only inputs."""
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
source = (root / "scripts/reference-candidate-tests.py").read_text(encoding="utf-8")
replacements = {
    'stage = root / ".temp/reference-release-20261202/candidate-02"': 'stage = root / ".temp/insertion-release/backend"',
    'candidate = stage / "reference-candidate.jar"': 'candidate = stage / "insertion-candidate.jar"',
    'for name in TESTS + SUPPORT:': 'for name in TESTS + SUPPORT:',
}
for before, after in replacements.items():
    assert source.count(before) == 1
    source = source.replace(before, after)
namespace = {"__file__": str(root / "scripts/reference-candidate-tests.py"), "__name__": "insertion_tests"}
exec(compile(source, namespace["__file__"], "exec"), namespace)
namespace["TESTS"] = ["script/StoryboardInsertionTest", "script/StoryboardEditorQueryServiceTest",
                      "video/VideoContinuationSourceServiceTest", "video/VideoContinuationSnapshotTest"]
namespace["SUPPORT"] = []
namespace["main"]()
