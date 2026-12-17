<#
.SYNOPSIS
    Starts the Knowledge Forum backend and frontend in the background.

.DESCRIPTION
    Calls start-backend.ps1 and start-frontend.ps1 in background mode, waits
    until both ports are listening, then prints the access URLs. It never
    installs software. Maven builds and npm installs run in offline mode.
    If node_modules is missing, start-frontend.ps1 restores project
    dependencies from the local npm cache (disable with -NoInstall).
    If the frontend fails to start, the backend started by this run is stopped.
    Stop both with scripts\stop-all.ps1.

.PARAMETER BackendPort
    Backend port. Default 8080. If changed, also update the Vite proxy target.

.PARAMETER FrontendPort
    Frontend dev server port. Default 5173.

.PARAMETER Build
    Force an offline Maven build (mvn -o -DskipTests clean package) first.

.PARAMETER UseMaven
    Start the backend with "mvn -o spring-boot:run" instead of a jar.

.PARAMETER NoInstall
    Never run npm install, even when node_modules is missing.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1
    powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -Build
    powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -NoInstall

.NOTES
    The child scripts are dot-invoked in the same PowerShell process and report
    their result through $LASTEXITCODE (each of them ends with exit 0/1). This
    avoids spawning extra consoles, which may be blocked in restricted
    environments. Logs: scripts\logs\*.log.
#>
[CmdletBinding()]
param(
    [int]$BackendPort = 8080,
    [int]$FrontendPort = 5173,
    [switch]$Build,
    [switch]$UseMaven,
    [switch]$NoInstall
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$root = Get-ProjectRoot -ScriptRootPath $PSScriptRoot

$backendScript = Join-Path $PSScriptRoot 'start-backend.ps1'
$frontendScript = Join-Path $PSScriptRoot 'start-frontend.ps1'
$stopScript = Join-Path $PSScriptRoot 'stop-all.ps1'

$backendCall = @{
    Background = $true
    Port       = $BackendPort
}
if ($Build) {
    $backendCall['Build'] = $true
}
if ($UseMaven) {
    $backendCall['UseMaven'] = $true
}

Write-Step '=== Starting backend ==='
$global:LASTEXITCODE = 0
& $backendScript @backendCall
$backendExit = $LASTEXITCODE
if ($null -eq $backendExit) {
    $backendExit = 1
}
if ($backendExit -ne 0) {
    Write-Err ("Backend failed to start (exit code {0}). Frontend was not started." -f $backendExit)
    exit 1
}

$frontendCall = @{
    Background = $true
    Port       = $FrontendPort
}
if ($NoInstall) {
    $frontendCall['NoInstall'] = $true
}

Write-Step '=== Starting frontend ==='
$global:LASTEXITCODE = 0
& $frontendScript @frontendCall
$frontendExit = $LASTEXITCODE
if ($null -eq $frontendExit) {
    $frontendExit = 1
}
if ($frontendExit -ne 0) {
    Write-Err ("Frontend failed to start (exit code {0}). Stopping the backend started by this run..." -f $frontendExit)
    & $stopScript
    exit 1
}

Write-Host ''
Write-Ok 'All services are running.'
Write-Host ("  Frontend : http://localhost:{0}" -f $FrontendPort) -ForegroundColor Green
Write-Host ("  Backend  : http://localhost:{0}  (API base: /api)" -f $BackendPort) -ForegroundColor Green
Write-Host ''
Write-Host '  Logs       : scripts\logs\backend.out.log / backend.err.log / frontend.out.log / frontend.err.log'
Write-Host '  Stop       : powershell -ExecutionPolicy Bypass -File .\scripts\stop-all.ps1'
Write-Host '  Demo users : admin / 123456 , demo / 123456 , momo / 123456'
exit 0
