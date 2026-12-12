"""Assembly checks: unrelated entries and nested-JAR storage must survive."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile


spec = importlib.util.spec_from_file_location("candidate", Path(__file__).with_name("reference-candidate.py"))
candidate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(candidate)


class AssemblyTest(unittest.TestCase):
    def test_scoped_replacement_preserves_live_only_code_and_stored_libraries(self):
        with tempfile.TemporaryDirectory() as directory:
            live, output = Path(directory) / "live.jar", Path(directory) / "candidate.jar"
            with zipfile.ZipFile(live, "x") as archive:
                archive.writestr("BOOT-INF/lib/runtime.jar", b"stored-library")
                archive.writestr("BOOT-INF/classes/LiveOnly.class", b"hotfix", zipfile.ZIP_DEFLATED)
                archive.writestr("BOOT-INF/classes/Feature.class", b"old")
            candidate.assemble(live, {"BOOT-INF/classes/Feature.class": b"new",
                                      "BOOT-INF/classes/New.class": b"added"}, output)
            with zipfile.ZipFile(output) as archive:
                self.assertEqual(archive.read("BOOT-INF/classes/LiveOnly.class"), b"hotfix")
                self.assertEqual(archive.read("BOOT-INF/classes/Feature.class"), b"new")
                self.assertEqual(archive.read("BOOT-INF/classes/New.class"), b"added")
                self.assertEqual(archive.getinfo("BOOT-INF/lib/runtime.jar").compress_type, zipfile.ZIP_STORED)
            with self.assertRaises(FileExistsError):
                candidate.assemble(live, {}, output)


if __name__ == "__main__":
    unittest.main()
