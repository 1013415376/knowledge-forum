# Shared helpers for the Knowledge Forum startup scripts.
# This file is intentionally ASCII-only: Windows PowerShell 5.1 reads BOM-less
# scripts as ANSI, so non-ASCII text here could be garbled or fail to parse.

function Get-ProjectRoot {
    param([string]$ScriptRootPath)
    if ([string]::IsNullOrWhiteSpace($ScriptRootPath)) {
        throw 'Get-ProjectRoot requires -ScriptRootPath.'
    }
    return (Split-Path -Parent $ScriptRootPath)
}

function Write-Step {
    param([string]$Message)
    Write-Host "[INFO] $Message" -ForegroundColor Cyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "[ OK ] $Message" -ForegroundColor Green
}

function Write-Warn {
    param([string]$Message)
    Write-Host "[WARN] $Message" -ForegroundColor Yellow
}

function Write-Err {
    param([string]$Message)
    Write-Host "[FAIL] $Message" -ForegroundColor Red
}

function Resolve-CommandPath {
    param([string]$Name)
    $cmd = Get-Command -Name $Name -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -ne $cmd) {
        return $cmd.Source
    }
    return $null
}

function Ensure-Directory {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        New-Item -ItemType Directory -Path $Path -Force | Out-Null
    }
    return $Path
}

# Returns $true when something accepts TCP connections on the given port.
# For "localhost" both 127.0.0.1 and ::1 are tried, because Node/Vite may bind
# to the IPv6 loopback only.
function Test-TcpPort {
    param(
        [string]$ComputerName = 'localhost',
        [int]$Port,
        [int]$TimeoutMs = 800
    )
    $targets = @($ComputerName)
    if ($ComputerName -eq 'localhost') {
        $targets = @('127.0.0.1', '::1')
    }
    foreach ($target in $targets) {
        $client = New-Object System.Net.Sockets.TcpClient
        try {
            $async = $client.BeginConnect($target, $Port, $null, $null)
            if ($async.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) {
                $client.EndConnect($async)
                if ($client.Connected) {
                    return $true
                }
            }
        }
        catch {
            # Address family not available / connection refused; try the next one.
        }
        finally {
            $client.Close()
        }
    }
    return $false
}

# Returns a human-readable owner of a listening port, or $null if unknown.
function Get-PortOwner {
    param([int]$Port)
    try {
        $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction Stop | Select-Object -First 1
        if ($null -ne $conn) {
            $proc = Get-Process -Id $conn.OwningProcess -ErrorAction SilentlyContinue
            if ($null -ne $proc) {
                return ('{0} (PID {1})' -f $proc.ProcessName, $proc.Id)
            }
            return ('PID {0}' -f $conn.OwningProcess)
        }
    }
    catch {
        # Get-NetTCPConnection is not available on very old systems.
    }
    return $null
}

# Finds the newest runnable Spring Boot jar under backend\target.
# Skips *-sources.jar, *-javadoc.jar, *-tests.jar, *-plain.jar and *.original.
function Find-BackendJar {
    param([string]$BackendDir)
    $target = Join-Path $BackendDir 'target'
    if (-not (Test-Path -LiteralPath $target)) {
        return $null
    }
    $jars = @(
        Get-ChildItem -LiteralPath $target -Filter '*.jar' -File -ErrorAction SilentlyContinue |
            Where-Object {
                $_.Name -notmatch '(sources|javadoc|tests|plain)\.jar$' -and
                $_.Name -notmatch '\.original$'
            }
    )
    if ($jars.Count -eq 0) {
        return $null
    }
    return ($jars | Sort-Object LastWriteTime -Descending | Select-Object -First 1)
}

function Wait-ForPort {
    param(
        [int]$Port,
        [int]$TimeoutSeconds = 90
    )
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if (Test-TcpPort -Port $Port -TimeoutMs 500) {
            return $true
        }
        Start-Sleep -Milliseconds 1000
    }
    return $false
}
