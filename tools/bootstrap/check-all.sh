#!/usr/bin/env bash
# Lumos - tools/bootstrap / Run every developer-machine check in one go (Linux, macOS).
# Author: dhar.abhishek.email@gmail.com
# Implements: TRS-REP-006, TRS-CICD-001
# ADRs: -
# Threading: n/a
# Notes: Reads tools/bootstrap/check-all.steps, the one list check-all.ps1
# reads too. Runs every step even after a failure, logs each to
# build/check-all/<n>.log, and ends with one PASS/FAIL table, also written to
# build/check-all/summary.txt, which is the thing to send back. Exit status is
# 0 only when every step passed.
#
#   ./tools/bootstrap/check-all.sh            # run everything
#   ./tools/bootstrap/check-all.sh --install  # let bootstrap install missing tools first
#
# LUMOS_CHECK_STEPS may name another steps file, and LUMOS_CHECK_OUT another
# output folder; the Go tests use both.

set -u

INSTALL=""
for arg in "$@"; do
  case "$arg" in
    --install) INSTALL="--install" ;;
    -h | --help)
      sed -n '2,18p' "$0"
      exit 0
      ;;
    *)
      echo "unknown argument: $arg (try --help)" >&2
      exit 2
      ;;
  esac
done

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
STEPS="${LUMOS_CHECK_STEPS:-$ROOT/tools/bootstrap/check-all.steps}"
OUT="${LUMOS_CHECK_OUT:-$ROOT/build/check-all}"
mkdir -p "$OUT"
rm -f "$OUT"/*.log "$OUT/summary.txt"

case "$(uname -s)" in
  Darwin) HOSTS="all unix macos" ;;
  *) HOSTS="all unix" ;;
esac

# The deterministic sample environment, if this checkout has none yet.
if [ ! -f "$ROOT/.env.local" ]; then
  cp "$ROOT/tools/bootstrap/sample-env/lumos.env.sample" "$ROOT/.env.local"
fi

trim() { sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//'; }

n=0
failed=0
rows=()
while IFS= read -r line || [ -n "$line" ]; do
  case "$line" in '' | '#'*) continue ;; esac
  hosts="$(printf '%s' "$line" | cut -d'|' -f1 | trim)"
  name="$(printf '%s' "$line" | cut -d'|' -f2 | trim)"
  dir="$(printf '%s' "$line" | cut -d'|' -f3 | trim)"
  cmd="$(printf '%s' "$line" | cut -d'|' -f4- | trim)"
  case " $HOSTS " in *" $hosts "*) ;; *) continue ;; esac

  cmd="${cmd//\{gradlew\}/./gradlew}"
  cmd="${cmd//\{bootstrap\}/./tools/bootstrap/bootstrap.sh $INSTALL}"

  n=$((n + 1))
  log="$OUT/$n.log"
  printf '[%2d] %-32s ... ' "$n" "$name"
  start=$(date +%s)
  (cd "$ROOT/$dir" && bash -c "$cmd") >"$log" 2>&1
  status=$?
  secs=$(($(date +%s) - start))
  if [ "$status" -eq 0 ]; then
    verdict="PASS"
    echo "PASS (${secs}s)"
  else
    verdict="FAIL"
    failed=$((failed + 1))
    echo "FAIL (${secs}s) - last lines of build/check-all/$n.log:"
    tail -n 25 "$log" | sed 's/^/       /'
  fi
  rows+=("$(printf '%-4s  %-32s  %5ss  build/check-all/%s.log' "$verdict" "$name" "$secs" "$n")")
done <"$STEPS"

{
  echo "Lumos check-all"
  echo "commit:  $(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)"
  echo "host:    $(uname -s) $(uname -m)"
  echo "date:    $(date -u '+%Y-%m-%d %H:%M UTC')"
  echo
  printf '%s\n' "${rows[@]}"
  echo
  if [ "$failed" -eq 0 ]; then
    echo "ALL $n STEPS PASSED"
  else
    echo "$failed OF $n STEPS FAILED"
  fi
} >"$OUT/summary.txt"

echo
cat "$OUT/summary.txt"
[ "$failed" -eq 0 ]
