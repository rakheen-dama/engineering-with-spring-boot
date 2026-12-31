#!/bin/sh
# Stands in for ../run.sh: the fake takes its containers down and up itself.
exec "$(dirname "$0")/docker" run.sh "$@" </dev/null
