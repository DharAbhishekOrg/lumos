#!/bin/bash
# Lumos - CI / A minute-by-minute record of the Mac's resources during the iPhone journeys.
# Author: dhar.abhishek.email@gmail.com
# Implements: TRS-TST-001
# ADRs: -
# Threading: n/a
# Notes: Three iPhone journey runs lost their Mac ("The hosted runner lost
# communication with the server") and every log went with them, so nobody
# knows what killed it. Once a minute this writes one line: free memory and
# memory pressure, swap, load, free disk, the app's and the simulator's CPU
# and memory, the three biggest processes, and the last test line. Each line
# goes to the step log, to a file that is uploaded at the end, and, because a
# lost runner loses both, to a check run on the commit ("iphone flight
# recorder"), which GitHub keeps whatever happens to the runner. Only machine
# numbers and process names leave the runner: the journeys use made-up people.
#
# Usage: flight-recorder.sh <record file> <journey log dir>
#   GH_TOKEN, GITHUB_REPOSITORY and GITHUB_SHA set: also keeps the check run up to date.

set -u
record="$1"
logs="$2"
every="${FLIGHT_EVERY_SECONDS:-60}"
keep=80 # the newest lines on the check run (its text is capped at 64 kB)
started=$(date +%s)
: > "$record"
# The machine itself, once: cores, memory, macOS, and the simulator runtimes.
{
  echo "machine: $(sysctl -n hw.ncpu 2>/dev/null) cores, $(( $(sysctl -n hw.memsize 2>/dev/null || echo 0) / 1073741824 )) GB, macOS $(sw_vers -productVersion 2>/dev/null)"
  echo "runtimes: $(xcrun simctl list runtimes 2>/dev/null | grep -E '^iOS' | cut -d'(' -f1 | tr -s ' ' | paste -sd ',' -)"
} >> "$record"

check_id=""
if [ -n "${GH_TOKEN:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ] && [ -n "${GITHUB_SHA:-}" ]; then
  check_id=$(gh api -X POST "repos/$GITHUB_REPOSITORY/check-runs" \
    -f name="iphone flight recorder" -f head_sha="$GITHUB_SHA" -f status=in_progress \
    -f "output[title]=The Mac, minute by minute" \
    -f "output[summary]=Written once a minute while the iPhone journeys run. If the run lost its runner, the last line is the last minute it lived." \
    --jq .id 2>/dev/null || true)
fi

mb_free() {
  # Free plus inactive plus purgeable pages: what the system can hand out now.
  vm_stat 2>/dev/null | awk -v ps="$(pagesize 2>/dev/null || echo 16384)" '
    /Pages free/ {f=$3} /Pages inactive/ {i=$3} /Pages purgeable/ {p=$3}
    END {gsub(/\./,"",f); gsub(/\./,"",i); gsub(/\./,"",p); printf "%d", (f+i+p)*ps/1048576}'
}

one_line() {
  local now mins free pressure swap load disk app sim big last
  now=$(date -u +%H:%M:%S)
  mins=$(( ($(date +%s) - started) / 60 ))
  free=$(mb_free)
  pressure=$(memory_pressure -Q 2>/dev/null | awk -F': ' '/percentage/ {print $2}')
  swap=$(sysctl -n vm.swapusage 2>/dev/null | awk '{print $6}')
  load=$(sysctl -n vm.loadavg 2>/dev/null | awk '{print $2}')
  disk=$(df -m / 2>/dev/null | awk 'NR==2 {print $4}')
  app=$(ps -Aceo pid=,pcpu=,rss=,comm= 2>/dev/null | awk '$4=="Lumos" {printf "%s%% %dMB", $2, $3/1024; exit}')
  sim=$(ps -Aceo pcpu=,rss=,comm= 2>/dev/null | awk '/Simulator|launchd_sim|SpringBoard|backboardd|testmanagerd|XCTRunner/ {c+=$1; m+=$2} END {printf "%d%% %dMB", c, m/1024}')
  big=$(ps -Aceo rss=,comm= 2>/dev/null | sort -rn | head -n 3 | awk '{printf "%s %dMB, ", $2, $1/1024}')
  busy=$(ps -Aceo pcpu=,comm= 2>/dev/null | sort -rn | head -n 3 | awk '{printf "%s %s%%, ", $2, $1}')
  procs=$(ps -A 2>/dev/null | wc -l | tr -d ' ')
  # Load counts runnable and waiting threads: with the CPU idle, a load of
  # hundreds means a spawn storm or a starved disk, and these tell which.
  same=$(ps -Aceo comm= 2>/dev/null | sort | uniq -c | sort -rn | head -n 1 | awk '{printf "%s x%s", $2, $1}')
  last=$(cat "$logs"/journeys-*.log 2>/dev/null | grep -E "Test Case|error:|Timed out|idle" | tail -n 1 | cut -c1-90)
  echo "$now +${mins}m free ${free}MB pressure-free ${pressure:-?} swap ${swap:-?} load ${load:-?} disk ${disk:-?}MB | app ${app:-none} | sim ${sim} | top ${big%, } | cpu ${busy%, } | ${procs} procs, most ${same} | ${last:-no test yet}"
}

post() {
  [ -n "$check_id" ] || return 0
  local text
  text=$(tail -n "$keep" "$record" | sed 's/^/    /')
  gh api -X PATCH "repos/$GITHUB_REPOSITORY/check-runs/$check_id" \
    -f "output[title]=The Mac, minute by minute" \
    -f "output[summary]=$(tail -n 1 "$record")" \
    -f "output[text]=$text" > /dev/null 2>&1 || true
}

finish() {
  echo "$(date -u +%H:%M:%S) recorder stopped: the journeys step ended" >> "$record"
  post
  if [ -n "$check_id" ]; then
    gh api -X PATCH "repos/$GITHUB_REPOSITORY/check-runs/$check_id" \
      -f status=completed -f conclusion=neutral > /dev/null 2>&1 || true
  fi
  exit 0
}
trap finish TERM INT

while true; do
  line=$(one_line)
  echo "$line" >> "$record"
  echo "flight: $line"
  # In the background: a call to GitHub that hangs must not stop the record
  # (the check run went quiet for 30 minutes in run 53152236850).
  post &
  sleep "$every" &
  wait $!
done
