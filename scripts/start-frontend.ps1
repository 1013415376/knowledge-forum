<#
.SYNOPSIS
    Starts the Knowledge Forum frontend dev server (Vite, default port 5173).

.DESCRIPTION
    - Locates the project root from this script's own location.
    - Checks Node.js/npm, the target port and frontend dependencies.
    - If node_modules is missing (or vite is not installed), runs
      "npm install --offline --no-audit --no-fund" automatically. This only
      restores project dependencies from the local npm cache; it never installs
      Node.js, npm or any other software. Use -NoInstall to disable it.
    - Never installs Node.js/npm.
    - Works in Windows PowerShell 5.1 and PowerShell 7+.

.PARAMETER Port
    Dev server port. Default 5173.

.PARAMETER Background
    Start detached, write logs to scripts\logs\frontend.*.log and the PID to
    scripts\.run\frontend.pid, wait until the port is listening, then return.
    Stop it with scripts\stop-all.ps1.

.PARAMETER NoInstall
    Do not run the offline npm install even when node_modules is missing.

.PARAMETER WaitSeconds
    How long -Background waits for the port to open. Default 90.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1
    powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1 -Background
    powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1 -NoInstall
#>
[CmdletBinding()]
param(
    [int]$Port = 5173,
    [switch]$Background,
    [switch]$NoInstall,
    [int]$WaitSeconds = 90
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$root = Get-ProjectRoot -ScriptRootPath $PSScriptRoot
$frontendDir = Join-Path $root 'frontend'
$packageJson = Join-Path $frontendDir 'package.json'

if (-not (Test-Path -LiteralPath $packageJson)) {
    Write-Err "frontend\package.json not found: $packageJson"
    Write-Err 'The frontend module has not been generated yet.'
    exit 1
}

# ----------------------------------------------------------- Node/npm check
$node = Resolve-CommandPath 'node'
$npm = Resolve-CommandPath 'npm'
if ($null -eq $node -or $null -eq $npm) {
    Write-Err 'Node.js and npm were not found in PATH. Install Node.js 20 (which includes npm) first. This script does not install software.'
    exit 1
}

$previousEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $nodeVersionRaw = (& node -v 2>&1 | Out-String).Trim()
}
catch {
    $nodeVersionRaw = ''
}
finally {
    $ErrorActionPreference = $previousEap
}

$nodeMajor = $null
$nodeMatch = [regex]::Match($nodeVersionRaw, '^v(\d+)')
if ($nodeMatch.Success) {
    $nodeMajor = [int]$nodeMatch.Groups[1].Value
}
if ($null -ne $nodeMajor -and $nodeMajor -lt 18) {
    Write-Err ("Node.js {0} was detected, but Vite 5 requires Node.js 18+ (Node.js 20 recommended)." -f $nodeVersionRaw)
    exit 1
}
if ($null -ne $nodeMajor -and $nodeMajor -lt 20) {
    Write-Warn ("Node.js {0} detected; Node.js 20 is recommended." -f $nodeVersionRaw)
}

# ------------------------------------------------------------- Port check
if (Test-TcpPort -Port $Port -TimeoutMs 300) {
    $owner = Get-PortOwner -Port $Port
    if ($null -ne $owner) {
        Write-Err ("Port {0} is already in use by {1}." -f $Port, $owner)
    }
    else {
        Write-Err ("Port {0} is already in use." -f $Port)
    }
    Write-Err 'Stop the process that owns the port, or start with -Port <other>.'
    exit 1
}

# -------------------------------------------------------- Dependencies check
$depsReady = (Test-Path -LiteralPath (Join-Path $frontendDir 'node_modules')) -and
    (Test-Path -LiteralPath (Join-Path $frontendDir 'node_modules\vite\package.json'))
if (-not $depsReady) {
    if ($NoInstall) {
        Write-Err 'frontend\node_modules is missing or incomplete and -NoInstall was specified.'
        Write-Err 'Run manually: cd frontend; npm install --offline --no-audit --no-fund'
        exit 1
    }
    Write-Step 'Frontend dependencies are missing; running: npm install --offline --no-audit --no-fund'
    Push-Location -LiteralPath $frontendDir
    try {
        & $npm 'install' '--offline' '--no-audit' '--no-fund'
        if ($LASTEXITCODE -ne 0) {
            Write-Err ("npm install failed with exit code {0}. Check the npm offline cache and frontend\package.json." -f $LASTEXITCODE)
            exit 1
        }
    }
    finally {
        Pop-Location
    }
    Write-Ok 'Frontend dependencies are ready.'
}

if (-not (Test-Path -LiteralPath (Join-Path $frontendDir 'vite.config.js'))) {
    Write-Warn 'frontend\vite.config.js was not found; the dev server may not proxy /api and /uploads to the backend.'
}

$runDir = Ensure-Directory (Join-Path $PSScriptRoot '.run')
$logDir = Ensure-Directory (Join-Path $PSScriptRoot 'logs')
$pidFile = Join-Path $runDir 'frontend.pid'
$outLog = Join-Path $logDir 'frontend.out.log'
$errLog = Join-Path $logDir 'frontend.err.log'
$proc = $null

if ($Background) {
    $cmdLine = '/c npm run dev -- --port {0} --strictPort' -f $Port
    $proc = Start-Process -FilePath 'cmd.exe' -ArgumentList $cmdLine -WorkingDirectory $frontendDir `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
    Set-Content -LiteralPath $pidFile -Value $proc.Id -Encoding ASCII
    Write-Step ("Frontend dev server started in background (PID {0})." -f $proc.Id)

    Write-Step ("Waiting up to {0}s for http://localhost:{1} ..." -f $WaitSeconds, $Port)
    $deadline = (Get-Date).AddSeconds($WaitSeconds)
    $ready = $false
    while ((Get-Date) -lt $deadline) {
        if (Test-TcpPort -Port $Port -TimeoutMs 500) {
            $ready = $true
            break
        }
        if ($proc.HasExited) {
            break
        }
        Start-Sleep -Milliseconds 1000
    }

    if ($ready) {
        Write-Ok ("Frontend is listening: http://localhost:{0}" -f $Port)
        Write-Step 'The backend configured in frontend\vite.config.js (default http://localhost:8080) must be running for /api and /uploads to work.'
        Write-Step ("Logs: {0} , {1}" -f $outLog, $errLog)
        Write-Step 'Stop it with: powershell -ExecutionPolicy Bypass -File .\scripts\stop-all.ps1'
        exit 0
    }

    if ($proc.HasExited) {
        $exitCodeText = ''
        try {
            $proc.Refresh()
            if ($null -ne $proc.ExitCode) {
                $exitCodeText = (' (exit code {0})' -f $proc.ExitCode)
            }
        }
        catch {
            # Exit code is not always readable for processes started without -Wait.
        }
        Write-Err ("Frontend exited before opening port {0}{1}." -f $Port, $exitCodeText)
    }
    else {
        Write-Err ("Frontend did not open port {0} within {1}s." -f $Port, $WaitSeconds)
    }
    Write-Step ("Check logs: {0} , {1}" -f $outLog, $errLog)
    exit 1
}
else {
    Write-Step ("Starting Vite dev server on port {0}. Press Ctrl+C to stop." -f $Port)
    Write-Host ("Frontend URL: http://localhost:{0}" -f $Port) -ForegroundColor Green
    Write-Step 'The backend configured in frontend\vite.config.js (default http://localhost:8080) must be running for /api and /uploads to work.'
    Push-Location -LiteralPath $frontendDir
    try {
        & $npm 'run' 'dev' '--' '--port' $Port '--strictPort'
    }
    finally {
        Pop-Location
    }
    exit $LASTEXITCODE
}
