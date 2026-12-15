#!/usr/bin/env python3
"""Fails when a module's tests read a file from the module folder that Gradle doesn't know about.

The build cache reuses a test task's results when none of its inputs changed. Gradle tracks the classpath (code,
dependencies, resources), but a test that reads `cluster/start-cluster.sh` or `docker/Dockerfile` straight from the
module folder - to copy it into a container, say - reads a file Gradle never saw: change only that file, and the
cached results come back as if nothing happened.

For every module in settings.gradle.kts, this lists the string literals in src/test that name an existing file or
folder of the module (outside src/ and build/), and requires the module's build.gradle.kts to declare its top folder
(or the file itself) as a test input: inputs.dir("<folder>") or inputs.file("<path>").

    .github/scripts/check-test-inputs.py
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
LITERAL = re.compile(r'"([A-Za-z0-9_.][A-Za-z0-9_./-]*)"')
IGNORED_TOP = {'src', 'build', '.', '..', '.gradle', 'python'}


def modules():
    settings = (ROOT / 'settings.gradle.kts').read_text()
    return [ROOT / p.strip(':').replace(':', '/') for p in re.findall(r'include\("([^"]+)"\)', settings)]


def referenced(module):
    """(top folder or file, a source file and the literal) for each literal naming something in the module."""
    found = {}
    for source in sorted((module / 'src/test').rglob('*.java')):
        for literal in LITERAL.findall(source.read_text()):
            top = literal.split('/')[0]
            if top in IGNORED_TOP or not (module / literal).exists():
                continue
            found.setdefault(top, (source.relative_to(ROOT), literal))
    return found


def declared(module):
    build = (module / 'build.gradle.kts').read_text()
    return set(re.findall(r'inputs\.(?:dir|file)\("([^"]+)"\)', build))


def main():
    problems = []
    for module in modules():
        inputs = declared(module)
        for top, (source, literal) in referenced(module).items():
            if top not in inputs and literal not in inputs:
                problems.append(f'{module.relative_to(ROOT)}: {source} reads "{literal}"; declare inputs.dir("{top}") '
                                f'on its Test tasks in build.gradle.kts')
    for problem in problems:
        print(f'::error::{problem}')
    print(f'{len(problems)} undeclared test input(s)')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
