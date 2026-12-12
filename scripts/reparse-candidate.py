"""Build and test a scoped patch against the deployed reference binary."""
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET
import zipfile
spec = importlib.util.spec_from_file_location('reference_candidate', Path(__file__).with_name('reference-candidate.py'))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
assemble = module.assemble

ROOT = Path(__file__).resolve().parents[1]
STAGE = ROOT / '.temp/reparse-release-20261202-v2'
BASE = ROOT / '.temp/insertion-release/backend/insertion-candidate.jar'
SOURCES = ['script/ScriptWorkflowRequests', 'script/ScriptWorkflowService',
           'script/StoryboardAgentAdapter', 'workflowagent/tool/StoryboardToolDataService']
TESTS = ['workflowagent/tool/StoryboardToolDataServiceTest', 'script/StoryboardAgentAdapterTest',
         'workflowagent/tool/StoryboardSaveTransactionTest']
JAVA = Path('C:/Program Files/Java/jdk-17/bin/javac.exe')


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def compile_files(files, output, classpath):
    output.mkdir(parents=True, exist_ok=True)
    subprocess.run([str(JAVA), '-J-Duser.language=en', '-encoding', 'UTF-8', '--release', '17',
                    '-parameters', '-g', '-implicit:none', '-sourcepath', str(STAGE / 'empty'),
                    '-cp', classpath, '-d', str(output), *map(str, files)], check=True)


def main():
    mode = sys.argv[1]
    runtime = STAGE / 'runtime'
    classes = runtime / 'BOOT-INF/classes'
    libs = runtime / 'BOOT-INF/lib'
    if mode == 'prepare':
        STAGE.mkdir(exist_ok=False)
        assert sha(BASE) == '67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084'
        with zipfile.ZipFile(BASE) as archive:
            for entry in archive.infolist():
                if entry.filename.startswith(('BOOT-INF/classes/', 'BOOT-INF/lib/')):
                    assert (runtime / entry.filename).resolve().is_relative_to(runtime.resolve())
                    archive.extract(entry, runtime)
        prior = ROOT / '.temp/reference-release-20261202/candidate-02/tests'
        shutil.copytree(prior / 'test-classes', STAGE / 'test-classes')
        shutil.copytree(prior / 'skills', STAGE / 'skills')
        ns = '{http://maven.apache.org/POM/4.0.0}'
        ET.register_namespace('', ns[1:-1])
        pom = ET.parse(prior / 'pom.xml')
        build = pom.getroot().find(ns + 'build')
        for key, value in {'directory': STAGE / 'target', 'outputDirectory': classes,
                           'testOutputDirectory': STAGE / 'test-classes'}.items():
            build.find(ns + key).text = str(value)
        pom.write(STAGE / 'pom.xml', encoding='utf-8', xml_declaration=True)
        shutil.copytree(ROOT / '.temp/insertion-release/frontend', STAGE / 'frontend',
                        ignore=shutil.ignore_patterns('node_modules', 'dist', '.umi*', '.cache'))
    elif mode == 'build':
        frozen = STAGE / 'sources'
        files = []
        for name in SOURCES:
            relative = 'backend/src/main/java/com/antshorttv/' + name + '.java'
            destination = frozen / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            if name == 'script/ScriptWorkflowService':
                prior = ROOT / '.temp/insertion-release/backend/sources' / relative
                source = prior.read_text(encoding='utf-8')
                old = 'Boolean.TRUE.equals(request.overwriteMaterials()));'
                assert source.count(old) == 1
                destination.write_text(source.replace(old, 'Boolean.TRUE.equals(request.overwriteMaterials()), Boolean.TRUE.equals(request.overwritePrompts()));'), encoding='utf-8')
            else:
                shutil.copyfile(ROOT / '.temp/reparse-release-20261202/sources' / relative, destination)
            files.append(destination)
        output = STAGE / 'compiled'
        compile_files(files, output, str(classes) + ';' + str(libs / '*'))
        allowed = {'ScriptWorkflowService', 'StoryboardAgentAdapter', 'StoryboardToolDataService', 'StoryboardBreakdownRequest'}
        replacements = {'BOOT-INF/classes/' + p.relative_to(output).as_posix(): p.read_bytes()
                        for p in output.rglob('*.class') if p.stem.split('$')[0] in allowed}
        candidate = STAGE / 'candidate.jar'
        assemble(BASE, replacements, candidate)
        for name, data in replacements.items():
            (runtime / name).write_bytes(data)
        with zipfile.ZipFile(BASE) as archive:
            changed = [name for name, data in replacements.items() if name not in archive.namelist() or archive.read(name) != data]
        (STAGE / 'backend-manifest.json').write_text(json.dumps({
            'baselineSha256': sha(BASE), 'candidateSha256': sha(candidate), 'changedEntries': changed,
            'sources': {str(p.relative_to(frozen)): sha(p) for p in files},
        }, indent=2))
        print('CANDIDATE', sha(candidate), 'CHANGED', changed)
    elif mode == 'package':
        frontend = STAGE / 'frontend'
        prior = ROOT / '.temp/insertion-release/frontend'
        changed = []
        sources = {}
        for folder in ('src', 'config', 'public'):
            for path in (prior / folder).rglob('*'):
                if not path.is_file() or any(part.startswith('.umi') for part in path.parts):
                    continue
                relative = path.relative_to(prior)
                current = frontend / relative
                sources[relative.as_posix()] = sha(current)
                if sha(current) != sha(path):
                    changed.append(relative.as_posix())
        assert sorted(changed) == sorted('src/pages/projects/production-workbench/' + name
                                        for name in ('storyboard.tsx', 'storyboard.test.tsx', 'service.ts')), changed
        manifest = {'baselineSha256': sha(BASE), 'candidateSha256': sha(STAGE / 'candidate.jar'),
                    'frontendFiles': {p.relative_to(frontend / 'dist').as_posix(): sha(p)
                                      for p in (frontend / 'dist').rglob('*') if p.is_file()},
                    'changedFrontendSources': changed, 'frontendSources': sources,
                    'provenance': 'Scoped patch over verified production binary, not a clean-source build',
                    'migrationsAdded': False}
        (STAGE / 'release-manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        with tarfile.open(STAGE / 'release.tar.gz', 'w:gz') as archive:
            archive.add(frontend / 'dist', arcname='dist')
            for name in ('candidate.jar', 'release-manifest.json', 'backend-manifest.json'):
                archive.add(STAGE / name, arcname=name)
            for name in ('release-reparse-20261202.py', 'reference-release-backup.py'):
                archive.add(ROOT / 'scripts' / name, arcname=name)
        print('PACKAGE', sha(STAGE / 'release.tar.gz'), 'FRONTEND', manifest['frontendFiles']['index.html'])
    if mode in ('prepare', 'tests'):
        dependencies = [p for p in (ROOT / '.temp/local-preview-tested-classpath.txt').read_text().strip().split(';')
                        if p.endswith('.jar') and not (libs / Path(p).name).exists()]
        files = [ROOT / ('backend/src/test/java/com/antshorttv/' + name + '.java') for name in TESTS]
        compile_files(files, STAGE / 'test-classes', ';'.join([str(classes), str(libs / '*'),
                      str(STAGE / 'test-classes'), *dependencies]))


if __name__ == '__main__':
    main()
