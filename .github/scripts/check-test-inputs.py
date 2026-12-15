#!/usr/bin/env python3
"""Fails when a module's tests read a file from the module folder that Gradle doesn't know about.

The build cache reuses a test task's results when none of its inputs changed. Gradle tracks the classpath (code,
dependencies, resources), but a test that reads `cluster/start-cluster.sh` or `docker/Dockerfile` straight from the
module folder - to copy it into a container, say - reads a file Gradle never saw: change only that file, and the
cached results come back as if nothing happened.

For every module in settings.gradle.kts, this lists the string literals in src/test that name an existing file or
folder of the module (outside src/ and build/), and requires every one of them to be covered by a test input that the
module's build.gradle.kts declares on its Test tasks: inputs.dir("<a folder above it, or itself>") or
inputs.file("<the path>"). Only declarations inside a block that configures Test tasks count
(tasks.withType<Test>()..., tasks.named<Test>(...), tasks.test), with comments stripped first: a commented-out line or
an input of some other task tracks nothing for the tests.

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


COMMENTS = re.compile(r'/\*.*?\*/|//[^\n]*', re.S)
TEST_BLOCK = re.compile(r'tasks\.(?:withType<Test>\(\)(?:\.configureEach)?|named<Test>\([^)]*\)|test)\s*\{')


def referenced(module):
    """Each distinct literal naming an existing file or folder of the module -> the first source file naming it."""
    found = {}
    for source in sorted((module / 'src/test').rglob('*.java')):
        for literal in LITERAL.findall(source.read_text()):
            literal = literal.rstrip('/')
            if literal.split('/')[0] in IGNORED_TOP or not (module / literal).exists():
                continue
            found.setdefault(literal, source.relative_to(ROOT))
    return found


def test_blocks(build):
    """The bodies of the blocks that configure Test tasks (matched braces), comments removed."""
    code = COMMENTS.sub('', build)
    for match in TEST_BLOCK.finditer(code):
        depth, i = 1, match.end()
        while depth and i < len(code):
            depth += {'{': 1, '}': -1}.get(code[i], 0)
            i += 1
        yield code[match.end():i - 1]


def declared(module):
    """(folders, files) declared as inputs of the module's Test tasks."""
    folders, files = set(), set()
    for body in test_blocks((module / 'build.gradle.kts').read_text()):
        folders |= {d.rstrip('/') for d in re.findall(r'inputs\.dir\("([^"]+)"\)', body)}
        files |= set(re.findall(r'inputs\.file\("([^"]+)"\)', body))
    return folders, files


def covered(literal, folders, files):
    return literal in files or any(literal == d or literal.startswith(d + '/') for d in folders)


def main():
    problems = []
    for module in modules():
        folders, files = declared(module)
        for literal, source in referenced(module).items():
            if not covered(literal, folders, files):
                top = literal.split('/')[0]
                problems.append(f'{module.relative_to(ROOT)}: {source} reads "{literal}"; declare inputs.dir("{top}") '
                                f'(or inputs.file("{literal}")) on its Test tasks in build.gradle.kts')
    for problem in problems:
        print(f'::error::{problem}')
    print(f'{len(problems)} undeclared test input(s)')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
