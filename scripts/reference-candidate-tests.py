"""Freeze focused tests and run them against candidate classes, never local main output."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile


TESTS = """
material/ProjectAssetLibraryServiceTest
material/StoryboardInlineVoiceTest
material/StoryboardVideoFrameControllerTest
script/AssetNameStoryboardSaveTest
script/StoryboardAgentAdapterTest
script/StoryboardEditorQueryServiceTest
script/StoryboardPromptCompilerTest
script/StoryboardPromptPlanTest
script/StoryboardPromptToolsTest
video/AiVideoTaskControllerTest
video/AvailableVideoReferencesTest
video/CharacterVoiceVideoReferencesTest
video/VideoFrameReferenceResolverTest
video/VideoReferenceSubsetSelectorTest
video/VideoTaskReferenceResolverTest
workflowagent/agent/StoryboardAgentBootstrapTest
workflowagent/agent/StoryboardReferenceMigrationTest
workflowagent/run/StoryboardAgentRunContractTest
workflowagent/run/StoryboardLookupContractTest
workflowagent/run/StoryboardVoiceToolContractTest
workflowagent/run/WorkflowAgentRunnerTest
workflowagent/run/WorkflowAgentScopeGuardTest
workflowagent/tool/StoryboardSaveTransactionTest
workflowagent/tool/StoryboardToolDataServiceTest
workflowagent/tool/StoryboardVoiceMigrationTest
workflowagent/tool/VideoFrameCatalogServiceTest
workflowagent/tool/VoiceReferenceCatalogServiceTest
""".split()
SUPPORT = """
support/ModelBillingTestSupport
support/OfflineMediaTestSupport
support/RegistrationTestSupport
support/SessionTestSupport
video/AgentVoiceRequestTestSupport
""".split()


def main():
    root = Path(__file__).resolve().parents[1]
    stage = root / ".temp/reference-release-20261202/candidate-02"
    candidate = stage / "reference-candidate.jar"
    manifest = json.loads((stage / "manifest.json").read_text(encoding="utf-8"))
    assert hashlib.sha256(candidate.read_bytes()).hexdigest() == manifest["candidateSha256"]
    test = stage / "tests"
    test.mkdir(exist_ok=False)
    runtime = test / "runtime"
    with zipfile.ZipFile(candidate) as archive:
        for item in archive.infolist():
            if item.filename.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/")):
                assert (runtime / item.filename).resolve().is_relative_to(runtime.resolve())
                archive.extract(item, runtime)
    sources = test / "sources"
    hashes = {}
    for name in TESTS + SUPPORT:
        relative = "backend/src/test/java/com/antshorttv/" + name + ".java"
        target = sources / (name + ".java")
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(root / relative, target)
        hashes[relative] = hashlib.sha256(target.read_bytes()).hexdigest()
    output = test / "test-classes"
    shutil.copytree(root / "backend/src/test/resources", output)
    shutil.copytree(root / "backend/skills", test / "skills")
    for path in (test / "skills").rglob("*"):
        if path.is_file():
            hashes["backend/skills/" + path.relative_to(test / "skills").as_posix()] = hashlib.sha256(path.read_bytes()).hexdigest()
    for path in output.rglob("*"):
        if path.is_file():
            hashes["backend/src/test/resources/" + path.relative_to(output).as_posix()] = hashlib.sha256(path.read_bytes()).hexdigest()
    (test / "source-hashes.json").write_text(json.dumps(hashes, indent=2, sort_keys=True), encoding="utf-8")
    main_classes = runtime / "BOOT-INF/classes"
    libs = runtime / "BOOT-INF/lib"
    dependencies = [Path(p) for p in (root / ".temp/local-preview-tested-classpath.txt").read_text().strip().split(";")
                    if p.endswith(".jar") and not (libs / Path(p).name).exists()]
    assert all(p.is_file() for p in dependencies)
    command = ["C:/Program Files/Java/jdk-17/bin/javac.exe", "-J-Duser.language=en",
               "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "17", "-parameters",
               "-implicit:none", "-sourcepath", str(sources), "-d", str(output), "-cp",
               ";".join([str(main_classes), str(libs / "*")] + [str(p) for p in dependencies])]
    command += [str(sources / (name + ".java")) for name in TESTS + SUPPORT]
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace")
    (test / "compile.log").write_text(result.stdout + result.stderr, encoding="utf-8")
    if result.returncode:
        print(result.stdout + result.stderr)
        raise SystemExit(result.returncode)
    ns = "{http://maven.apache.org/POM/4.0.0}"
    ET.register_namespace("", ns[1:-1])
    pom = ET.parse(root / "backend/pom.xml")
    project = pom.getroot()
    project.remove(project.find(ns + "build"))
    build = ET.SubElement(project, ns + "build")
    ET.SubElement(build, ns + "directory").text = str(test / "target")
    ET.SubElement(build, ns + "outputDirectory").text = str(main_classes)
    ET.SubElement(build, ns + "testOutputDirectory").text = str(output)
    plugins = ET.SubElement(build, ns + "plugins")
    plugin = ET.SubElement(plugins, ns + "plugin")
    ET.SubElement(plugin, ns + "groupId").text = "org.apache.maven.plugins"
    ET.SubElement(plugin, ns + "artifactId").text = "maven-surefire-plugin"
    ET.SubElement(plugin, ns + "version").text = "3.2.5"
    config = ET.SubElement(plugin, ns + "configuration")
    for key, value in {"forkCount": "1", "reuseForks": "false", "argLine": "-Xmx512m",
                       "redirectTestOutputToFile": "true", "failIfNoTests": "true"}.items():
        ET.SubElement(config, ns + key).text = value
    config.find(ns + "argLine").text = "-Xmx512m -XX:ActiveProcessorCount=2 -XX:ReservedCodeCacheSize=128m"
    pom.write(test / "pom.xml", encoding="utf-8", xml_declaration=True)
    print(json.dumps({"pom": str(test / "pom.xml"), "testClasses": len(TESTS), "mainClasses": str(main_classes)}))


if __name__ == "__main__":
    main()
