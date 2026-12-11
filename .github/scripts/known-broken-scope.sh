#!/usr/bin/env bash
# Which known-broken suites a pull request has to run, from the files it changes (one path per line on stdin).
# Prints "knownBroken" (every module) or one ":<area>:<module>:knownBroken" per changed module, or nothing.
#
#   git diff --name-only origin/main HEAD | .github/scripts/known-broken-scope.sh
#
# A module's tests read only that module (modules never depend on each other; CLAUDE.md), so a change inside
# one module needs only its suite. Anything else could change every module's behaviour - the version catalog,
# build-logic, settings, the workflow - and runs them all. So does any path this script doesn't recognise.
set -euo pipefail

modules=()
while IFS= read -r file; do
  [[ -z "$file" ]] && continue
  case "$file" in
    *.md|articles/*|tasks/*|load-tests/*|.claude/*)
      ;;   # read by people and k6, never by a test
    core-concepts/*/*|engineering-patterns/*/*|key-technologies/*/*|ml-system-design/*/*)
      dir=$(cut -d/ -f1-2 <<<"$file")
      # Module folders are lowercase kebab-case; a path that isn't is treated as unknown, not turned into a task.
      [[ "${dir#*/}" =~ ^[a-z0-9-]+$ ]] || { echo knownBroken; exit 0; }
      # A planned folder with no build file isn't a Gradle module yet: nothing to run. (Adding one changes
      # settings.gradle.kts, which runs everything.)
      if [[ -f "$dir/build.gradle.kts" ]]; then modules+=(":${dir//\//:}:knownBroken"); fi
      ;;
    *)
      echo knownBroken
      exit 0
      ;;
  esac
done

if (( ${#modules[@]} > 0 )); then printf '%s\n' "${modules[@]}" | sort -u; fi
