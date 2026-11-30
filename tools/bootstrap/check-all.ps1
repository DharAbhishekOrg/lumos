# Lumos - tools/bootstrap / Run every developer-machine check in one go (Windows).
# Author: dhar.abhishek.email@gmail.com
# Implements: TRS-REP-006, TRS-CICD-001
# ADRs: -
# Threading: n/a
# Notes: Reads tools/bootstrap/check-all.steps, the one list check-all.sh reads
# too. Runs every step even after a failure, logs each to
# build\check-all\<n>.log, and ends with one PASS/FAIL table, also written to
# build\check-all\summary.txt, which is the thing to send back. Exit code is 0
# only when every step passed. Written for Windows PowerShell 5.1, the version
# Windows ships. Each command runs through cmd.exe so a tool that writes to
# stderr is not mistaken for a failure by PowerShell; only the exit code counts.
#
#   powershell -ExecutionPolicy Bypass -File tools\bootstrap\check-all.ps1
#   powershell -ExecutionPolicy Bypass -File tools\bootstrap\check-all.ps1 -Install
#
# LUMOS_CHECK_STEPS may name another steps file, and LUMOS_CHECK_OUT another
# output folder; the Go tests use both.

param(
    [switch]$Install
)

$ErrorActionPreference = 'Continue'

$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$steps = $env:LUMOS_CHECK_STEPS
if (-not $steps) { $steps = Join-Path $root 'tools\bootstrap\check-all.steps' }
$out = $env:LUMOS_CHECK_OUT
if (-not $out) { $out = Join-Path $root 'build\check-all' }
New-Item -ItemType Directory -Force $out | Out-Null
Get-ChildItem $out -Filter '*.log' -ErrorAction SilentlyContinue | Remove-Item -Force
Remove-Item (Join-Path $out 'summary.txt') -Force -ErrorAction SilentlyContinue

$hosts = @('all', 'windows')

# The deterministic sample environment, if this checkout has none yet.
$envLocal = Join-Path $root '.env.local'
if (-not (Test-Path $envLocal)) {
    Copy-Item (Join-Path $root 'tools\bootstrap\sample-env\lumos.env.sample') $envLocal
}

$bootstrap = 'powershell -NoProfile -ExecutionPolicy Bypass -File tools\bootstrap\bootstrap.ps1'
if ($Install) { $bootstrap = "$bootstrap -Install" }

$n = 0
$failed = 0
$rows = @()
foreach ($line in Get-Content $steps) {
    $t = $line.Trim()
    if ($t -eq '' -or $t.StartsWith('#')) { continue }
    $parts = $t.Split('|', 4)
    $stepHosts = $parts[0].Trim()
    $name = $parts[1].Trim()
    $dir = $parts[2].Trim()
    $cmd = $parts[3].Trim()
    if ($hosts -notcontains $stepHosts) { continue }

    $cmd = $cmd.Replace('{gradlew}', '.\gradlew.bat').Replace('{bootstrap}', $bootstrap)

    $n++
    $log = Join-Path $out "$n.log"
    Write-Host -NoNewline ('[{0,2}] {1,-32} ... ' -f $n, $name)
    $start = Get-Date
    Push-Location (Join-Path $root $dir)
    # Parentheses so a step joined with && is logged whole, not just its last command.
    cmd /c "($cmd) > `"$log`" 2>&1"
    $status = $LASTEXITCODE
    Pop-Location
    $secs = [int]((Get-Date) - $start).TotalSeconds
    if ($status -eq 0) {
        $verdict = 'PASS'
        Write-Host "PASS ($($secs)s)"
    }
    else {
        $verdict = 'FAIL'
        $failed++
        Write-Host "FAIL ($($secs)s) - last lines of build\check-all\$n.log:"
        Get-Content $log -Tail 25 | ForEach-Object { Write-Host "       $_" }
    }
    $rows += ('{0,-4}  {1,-32}  {2,5}s  build\check-all\{3}.log' -f $verdict, $name, $secs, $n)
}

$commit = (git -C $root rev-parse --short HEAD 2>$null)
if (-not $commit) { $commit = 'unknown' }
$summary = @()
$summary += 'Lumos check-all'
$summary += "commit:  $commit"
$summary += "host:    Windows $([Environment]::OSVersion.Version)"
$summary += "date:    $((Get-Date).ToUniversalTime().ToString('yyyy-MM-dd HH:mm')) UTC"
$summary += ''
$summary += $rows
$summary += ''
if ($failed -eq 0) { $summary += "ALL $n STEPS PASSED" } else { $summary += "$failed OF $n STEPS FAILED" }
$summary | Set-Content -Encoding ASCII (Join-Path $out 'summary.txt')

Write-Host ''
$summary | ForEach-Object { Write-Host $_ }
if ($failed -eq 0) { exit 0 } else { exit 1 }
