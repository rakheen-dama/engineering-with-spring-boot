#!/usr/bin/env python3
"""Checks that every known-broken demo still fails, class by class.

Run after `./gradlew <tasks> --continue`, with the same task arguments:

    .github/scripts/check-known-broken.py knownBroken                      # every module
    .github/scripts/check-known-broken.py :key-technologies:dynamodb:knownBroken

For each module it lists the test classes tagged @Tag("known-broken") in src/test/java (comments ignored, so a
Javadoc that only mentions the tag doesn't count) and reads the JUnit XML that Gradle wrote to
build/test-results/knownBroken/. Every tagged class must have run and have at least one failing test. Some tests
in a known-broken class pass on purpose (the bug is elsewhere), so one failure per class is the rule.

Gradle's own exit code can't do this: with several modules in one run it fails if any class fails, so a demo
that started passing would hide behind the others.

Java only: an ML module's Python known-broken tests (pytest marker) are not checked here.
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
# @Tag("known-broken") or @Tag(value = "known-broken"), alone or inside @Tags({...})
TAG = re.compile(r'@Tag\s*\(\s*(?:value\s*=\s*)?"known-broken"\s*\)')
COMMENTS = re.compile(r'/\*.*?\*/|//[^\n]*', re.S)


def modules(tasks):
    """Module directories for the Gradle task arguments; the bare task `knownBroken` means every module."""
    if tasks == ['knownBroken']:
        settings = (ROOT / 'settings.gradle.kts').read_text()
        return [ROOT / path.strip(':').replace(':', '/') for path in re.findall(r'include\("([^"]+)"\)', settings)]
    return [ROOT / task.rsplit(':', 1)[0].strip(':').replace(':', '/') for task in tasks]


def tagged_classes(module):
    found = set()
    for source in sorted((module / 'src/test/java').rglob('*.java')):
        code = COMMENTS.sub('', source.read_text())
        if not TAG.search(code):
            continue
        package = re.search(r'^\s*package\s+([\w.]+)\s*;', code, re.M)
        found.add(f'{package.group(1)}.{source.stem}' if package else source.stem)
    return found


def results(module):
    """Class name -> (tests, failing tests) from Gradle's JUnit XML."""
    out = {}
    for report in (module / 'build/test-results/knownBroken').glob('TEST-*.xml'):
        suite = ET.parse(report).getroot()
        out[suite.get('name')] = (int(suite.get('tests', 0)), int(suite.get('failures', 0)) + int(suite.get('errors', 0)))
    return out


def main(tasks):
    problems = []
    for module in modules(tasks):
        name = str(module.relative_to(ROOT))
        expected = tagged_classes(module)
        if not expected:
            continue
        ran = results(module)
        failing = []
        for cls in sorted(expected):
            short = cls.rsplit('.', 1)[-1]
            if cls not in ran:
                problems.append(f'{name}: {short} is tagged known-broken but did not run')
            elif ran[cls][1] == 0:
                problems.append(f'{name}: {short} passed all {ran[cls][0]} tests; the demo no longer demonstrates its bug')
            else:
                failing.append(short)
        print(f'{name}: {len(failing)} of {len(expected)} known-broken classes fail as expected: {", ".join(failing)}')
    for problem in problems:
        print(f'::error::{problem}')
    return 1 if problems else 0


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit('usage: check-known-broken.py knownBroken | :<area>:<module>:knownBroken ...')
    sys.exit(main(sys.argv[1:]))
