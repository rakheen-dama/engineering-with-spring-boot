#!/usr/bin/env python3
"""Checks that every known-broken demo still fails, class by class.

Two ways to run it. Gradle's verifyKnownBroken task (one module, results from knownBrokenResults; CI runs this, and the
build cache skips modules whose inputs didn't change):

    .github/scripts/check-known-broken.py --module key-technologies/redis \\
        --java-results key-technologies/redis/build/test-results/knownBrokenResults --out <verdict file>

Or after `./gradlew <tasks> --continue`, with the same task arguments (reads the knownBroken results):

    .github/scripts/check-known-broken.py knownBroken                      # every module
    .github/scripts/check-known-broken.py :key-technologies:dynamodb:knownBroken

For each module it lists the test classes tagged @Tag("known-broken") in src/test/java (comments ignored, so a
Javadoc that only mentions the tag doesn't count) and reads the JUnit XML that Gradle wrote to
build/test-results/knownBroken/. Every tagged class must have run and have at least one failing test. Some tests
in a known-broken class pass on purpose (the bug is elsewhere), so one failure per class is the rule.

Gradle's own exit code can't do this: with several modules in one run it fails if any class fails, so a demo
that started passing would hide behind the others.

An ML module (ml-system-design/) also has a Python half: every test function marked @pytest.mark.known_broken
in python/tests must have run and failed, according to the JUnit XML pytest wrote to
build/test-results/pythonKnownBroken/pytest.xml (task pythonKnownBroken, which runs after knownBroken). Tests are
found by parsing the source (ast): the marker on a test function, on a test class, or in a module's `pytestmark`.
"""
import ast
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


def results(module, java_results=None):
    """Class name -> (tests, failing tests) from Gradle's JUnit XML."""
    out = {}
    for report in (java_results or module / 'build/test-results/knownBroken').glob('TEST-*.xml'):
        suite = ET.parse(report).getroot()
        out[suite.get('name')] = (int(suite.get('tests', 0)), int(suite.get('failures', 0)) + int(suite.get('errors', 0)))
    return out


def _known_broken(expression):
    """True for pytest.mark.known_broken, called or not, alone or in a list/tuple (as in pytestmark = [...])."""
    if isinstance(expression, (ast.List, ast.Tuple)):
        return any(_known_broken(e) for e in expression.elts)
    target = expression.func if isinstance(expression, ast.Call) else expression
    return isinstance(target, ast.Attribute) and target.attr == 'known_broken'


def _marked(node):
    return any(_known_broken(d) for d in node.decorator_list)


def marked_python_tests(module):
    """Every test marked known_broken, keyed as pytest's JUnit XML names it: '<file stem>.<function>', or
    '<Class>.<method>' for a test in a class."""
    found = set()
    for source in sorted((module / 'python/tests').rglob('test_*.py')):
        tree = ast.parse(source.read_text())
        whole_module = any(isinstance(n, ast.Assign) and any(getattr(t, 'id', None) == 'pytestmark' for t in n.targets)
                           and _known_broken(n.value) for n in tree.body)
        for node in tree.body:
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name.startswith('test'):
                if whole_module or _marked(node):
                    found.add(f'{source.stem}.{node.name}')
            elif isinstance(node, ast.ClassDef) and node.name.startswith('Test'):
                for method in node.body:
                    if (isinstance(method, (ast.FunctionDef, ast.AsyncFunctionDef)) and method.name.startswith('test')
                            and (whole_module or _marked(node) or _marked(method))):
                        found.add(f'{node.name}.{method.name}')
    return found


def python_results(module, report=None):
    """'<file stem>.<function>' -> (runs, failed runs, errored runs); each parameter of a parametrized test is a run.

    pytest writes <failure> for an assertion or an exception in the test body, and <error> for one in setup or
    teardown (a fixture that raised). Only a failure shows the pitfall: an errored demo never reached its assertion.
    """
    out = {}
    report = report or module / 'build/test-results/pythonKnownBroken/pytest.xml'
    if not report.exists():
        return out
    for case in ET.parse(report).getroot().iter('testcase'):
        key = f"{case.get('classname', '').rsplit('.', 1)[-1]}.{case.get('name', '').split('[', 1)[0]}"
        runs, failed, errored = out.get(key, (0, 0, 0))
        skipped = case.find('skipped') is not None
        out[key] = (runs + (0 if skipped else 1),
                    failed + (1 if case.find('failure') is not None else 0),
                    errored + (1 if case.find('error') is not None else 0))
    return out


def check_python(module, name, problems, report=None):
    expected = marked_python_tests(module)
    if not expected:
        return
    ran = python_results(module, report)
    failing = []
    for test in sorted(expected):
        runs, failed, errored = ran.get(test, (0, 0, 0))
        if runs == 0:
            problems.append(f'{name}: python {test} is marked known_broken but did not run')
        elif errored > 0:   # even if another parameter failed: an error means part of the demo never ran
            problems.append(f'{name}: python {test} errored in setup or teardown in {errored} of {runs} runs')
        elif failed > 0:
            failing.append(test)
        else:
            problems.append(f'{name}: python {test} passed; the demo no longer demonstrates its pitfall')
    print(f'{name}: {len(failing)} of {len(expected)} known-broken Python tests fail as expected: {", ".join(failing)}')


def check_module(module, problems, java_results=None, python_report=None):
    """Checks one module's Java and Python known-broken demos; returns the summary lines."""
    name = str(module.relative_to(ROOT))
    lines = []
    python_problems = []
    check_python(module, name, python_problems, python_report)
    problems += python_problems
    expected = tagged_classes(module)
    if expected:
        ran = results(module, java_results)
        failing = []
        for cls in sorted(expected):
            short = cls.rsplit('.', 1)[-1]
            if cls not in ran:
                problems.append(f'{name}: {short} is tagged known-broken but did not run')
            elif ran[cls][1] == 0:
                problems.append(f'{name}: {short} passed all {ran[cls][0]} tests; the demo no longer demonstrates its bug')
            else:
                failing.append(short)
        lines.append(f'{name}: {len(failing)} of {len(expected)} known-broken classes fail as expected: {", ".join(failing)}')
    return lines


def main(tasks):
    problems = []
    for module in modules(tasks):
        for line in check_module(module, problems):
            print(line)
    for problem in problems:
        print(f'::error::{problem}')
    return 1 if problems else 0


def main_module(argv):
    """One module, results from given places; writes the verdict to --out (Gradle's verifyKnownBroken task)."""
    import argparse
    parser = argparse.ArgumentParser(prog='check-known-broken.py --module')
    parser.add_argument('--module', type=pathlib.Path, required=True)
    parser.add_argument('--java-results', type=pathlib.Path)
    parser.add_argument('--python-results', type=pathlib.Path)
    parser.add_argument('--out', type=pathlib.Path, required=True)
    args = parser.parse_args(argv)
    problems = []
    lines = check_module(args.module.resolve(), problems, args.java_results, args.python_results)
    for line in lines:
        print(line)
    for problem in problems:
        print(f'::error::{problem}')
    if problems:
        return 1
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text('\n'.join(lines) + '\n')
    return 0


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit('usage: check-known-broken.py knownBroken | :<area>:<module>:knownBroken ...\n'
                 '       check-known-broken.py --module <dir> [--java-results <dir>] [--python-results <xml>] --out <file>')
    sys.exit(main_module(sys.argv[1:]) if sys.argv[1].startswith('--') else main(sys.argv[1:]))
