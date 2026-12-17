<#
.SYNOPSIS
    Stops the backend and frontend started by the scripts in background mode.

.DESCRIPTION
    Reads scripts\.run\backend.pid and scripts\.run\frontend.pid and kills the
    whole process tree of each stored PID (java / mvn / cmd / node children).
    Processes started in the foreground with Ctrl+C are not tracked here.
    Works in Windows PowerShell 5.1 and PowerShell 7+.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\stop-all.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$runDir = Join-Path $PSScriptRoot '.run'
$taskkill = Join-Path $env:SystemRoot 'System32\taskkill.exe'

foreach ($name in @('backend', 'frontend')) {
    $pidFile = Join-Path $runDir ($name + '.pid')
    if (-not (Test-Path -LiteralPath $pidFile)) {
        Write-Step ("No PID file for {0}; it was not started in background mode or is already stopped." -f $name)
        continue
    }

    $raw = Get-Content -LiteralPath $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1
    $procId = 0
    if ($null -eq $raw -or -not [int]::TryParse($raw.ToString().Trim(), [ref]$procId)) {
        Write-Warn ("Invalid PID file for {0}; removing it." -f $name)
        Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
        continue
    }

    $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
    if ($null -eq $proc) {
        Write-Step ("{0} process (PID {1}) is not running; removing the stale PID file." -f $name, $procId)
        Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
        continue
    }

    Write-Step ("Stopping {0} process tree (PID {1}, {2}) ..." -f $name, $procId, $proc.ProcessName)
    if (Test-Path -LiteralPath $taskkill) {
        & $taskkill /PID $procId /T /F | Out-Null
    }
    else {
        Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
    }
    Start-Sleep -Milliseconds 800

    if (Get-Process -Id $procId -ErrorAction SilentlyContinue) {
        Write-Warn ("{0} (PID {1}) is still running; stop it manually." -f $name, $procId)
    }
    else {
        Write-Ok ("{0} stopped." -f $name)
        Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
    }
}

Write-Host ''
Write-Host 'If a port is still occupied, find the owner with:'
Write-Host '  Get-NetTCPConnection -LocalPort 8080 -State Listen | Select-Object LocalPort,OwningProcess'
Write-Host '  Get-NetTCPConnection -LocalPort 5173 -State Listen | Select-Object LocalPort,OwningProcess'
exit 0
