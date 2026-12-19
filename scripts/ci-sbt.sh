#!/usr/bin/env bash
# Keep successful test output off the Actions console. Preserve sbt's exit code.
set -eu
export LOG_DIR="${RUNNER_TEMP:?}/platform-logs"
mkdir -p "$LOG_DIR"
output=$(mktemp "$RUNNER_TEMP/sbt.XXXXXX")
trap 'rm -f "$output"' EXIT
if sbt -batch "$@" >"$output" 2>&1; then
  exit 0
else
  result=$?
  tail -n 300 "$output" >&2
  exit "$result"
fi
