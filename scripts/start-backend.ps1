<#
.SYNOPSIS
    Starts the Knowledge Forum backend (Spring Boot, default port 8080).

.DESCRIPTION
    - Locates the project root from this script's own location.
    - Checks Java, the target port and MySQL/Redis reachability.
    - Runs backend\target\*.jar when a jar is present, otherwise falls back to
      "mvn -o spring-boot:run". With -Build it first runs
      "mvn -o -DskipTests clean package".
    - Never installs software. Maven always runs offline (-o).
    - Works in Windows PowerShell 5.1 and PowerShell 7+.

.PARAMETER Port
    Port the backend listens on (passed to Spring Boot as --server.port).
    Default 8080. The frontend Vite proxy points to 8080, so update
    frontend\vite.config.js if you change this.

.PARAMETER Build
    Force "mvn -o -DskipTests clean package" before starting.

.PARAMETER UseMaven
    Ignore an existing jar and start with "mvn -o spring-boot:run".

.PARAMETER Background
    Start detached, write logs to scripts\logs\backend.*.log and the PID to
    scripts\.run\backend.pid, wait until the port is listening, then return.
    Stop it with scripts\stop-all.ps1.

.PARAMETER WaitSeconds
    How long -Background waits for the port to open. Default 150.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
    powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -Build
    powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -Background
#>
[CmdletBinding()]
param(
    [int]$Port = 8080,
    [switch]$Build,
    [switch]$UseMaven,
    [switch]$Background,
    [int]$WaitSeconds = 150
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$root = Get-ProjectRoot -ScriptRootPath $PSScriptRoot
$backendDir = Join-Path $root 'backend'
$pomPath = Join-Path $backendDir 'pom.xml'

if (-not (Test-Path -LiteralPath $pomPath)) {
    Write-Err "backend\pom.xml not found: $pomPath"
    Write-Err 'The backend module has not been generated yet.'
    exit 1
}

# ---------------------------------------------------------------- Java check
$java = Resolve-CommandPath 'java'
if ($null -eq $java) {
    Write-Err 'Java was not found in PATH. Install JDK 21 and make "java" available. This script does not install software.'
    exit 1
}

$previousEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $javaVersionRaw = (& $java -version 2>&1 | Out-String)
}
catch {
    $javaVersionRaw = ''
}
finally {
    $ErrorActionPreference = $previousEap
}

$javaMajor = $null
$versionMatch = [regex]::Match($javaVersionRaw, 'version\s+"(\d+)')
if ($versionMatch.Success) {
    $javaMajor = [int]$versionMatch.Groups[1].Value
}
if ($null -ne $javaMajor -and $javaMajor -lt 17) {
    Write-Err ("Java {0} was detected; Spring Boot 3.4 requires Java 17+ (the project target is Java 21). Check JAVA_HOME and PATH." -f $javaMajor)
    exit 1
}
if ($null -ne $javaMajor -and $javaMajor -lt 21) {
    Write-Warn ("Java {0} detected; the project target is Java 21. Spring Boot 3.4 can still run on Java 17+." -f $javaMajor)
}
elseif ($null -ne $javaMajor) {
    Write-Step ("Java {0} detected." -f $javaMajor)
}
else {
    Write-Warn 'Could not parse the Java version; continuing (the project target is Java 21).'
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
    Write-Err ("Stop the process that owns the port, or start with -Port <other> and update the Vite proxy target.")
    exit 1
}

# ------------------------------------------- MySQL / Redis reachability hint
if (-not (Test-TcpPort -Port 3306 -TimeoutMs 500)) {
    Write-Warn 'MySQL (localhost:3306) is not reachable. The backend will fail to start until MySQL is running.'
}
if (-not (Test-TcpPort -Port 6379 -TimeoutMs 500)) {
    Write-Warn 'Redis (localhost:6379) is not reachable. Login, tokens, caching and view counts require Redis.'
}

# ----------------------------------------------------- Decide how to start
$mvn = Resolve-CommandPath 'mvn'
$mvnAvailable = ($null -ne $mvn)
$jar = $null
if (-not $UseMaven) {
    $jar = Find-BackendJar -BackendDir $backendDir
}

if ($Build -and -not $mvnAvailable) {
    Write-Err 'Maven (mvn) was not found in PATH; cannot run "mvn -o -DskipTests clean package".'
    exit 1
}

if ($Build) {
    Write-Step 'Building backend offline: mvn -o -DskipTests clean package'
    Push-Location -LiteralPath $backendDir
    try {
        & $mvn '-o' '-DskipTests' 'clean' 'package'
        if ($LASTEXITCODE -ne 0) {
            Write-Err ("Maven build failed with exit code {0}." -f $LASTEXITCODE)
            exit 1
        }
    }
    finally {
        Pop-Location
    }
    Write-Ok 'Backend build finished.'
    if (-not $UseMaven) {
        $jar = Find-BackendJar -BackendDir $backendDir
        if ($null -eq $jar) {
            Write-Err 'The build succeeded but no runnable jar was found under backend\target.'
            exit 1
        }
    }
}

$mode = ''
if ($UseMaven) {
    if (-not $mvnAvailable) {
        Write-Err 'Maven (mvn) was not found in PATH; cannot run "mvn -o spring-boot:run".'
        exit 1
    }
    $mode = 'maven'
}
elseif ($null -ne $jar) {
    $mode = 'jar'
}
else {
    if (-not $mvnAvailable) {
        Write-Err 'No runnable jar found under backend\target and Maven (mvn) was not found in PATH.'
        Write-Err 'Build the backend on a machine with Maven: cd backend; mvn -o -DskipTests clean package'
        exit 1
    }
    $mode = 'maven'
}

$runDir = Ensure-Directory (Join-Path $PSScriptRoot '.run')
$logDir = Ensure-Directory (Join-Path $PSScriptRoot 'logs')
$pidFile = Join-Path $runDir 'backend.pid'
$outLog = Join-Path $logDir 'backend.out.log'
$errLog = Join-Path $logDir 'backend.err.log'
$proc = $null

if ($mode -eq 'jar') {
    Write-Step ("Using jar: {0}" -f $jar.FullName)
    if ($Background) {
        $argLine = '-jar "{0}" --server.port={1}' -f $jar.FullName, $Port
        $proc = Start-Process -FilePath $java -ArgumentList $argLine -WorkingDirectory $backendDir `
            -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
        Set-Content -LiteralPath $pidFile -Value $proc.Id -Encoding ASCII
        Write-Step ("Backend started in background (PID {0})." -f $proc.Id)
    }
    else {
        Write-Step ("Starting backend jar on port {0}. Press Ctrl+C to stop." -f $Port)
        Write-Host ("Backend URL: http://localhost:{0}" -f $Port) -ForegroundColor Green
        Push-Location -LiteralPath $backendDir
        try {
            & $java '-jar' $jar.FullName ("--server.port={0}" -f $Port)
        }
        finally {
            Pop-Location
        }
        exit $LASTEXITCODE
    }
}
else {
    Write-Step ("Starting backend with: mvn -o spring-boot:run (port {0})" -f $Port)
    if ($Background) {
        $cmdLine = '/c mvn -o spring-boot:run -Dspring-boot.run.arguments=--server.port={0}' -f $Port
        $proc = Start-Process -FilePath 'cmd.exe' -ArgumentList $cmdLine -WorkingDirectory $backendDir `
            -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
        Set-Content -LiteralPath $pidFile -Value $proc.Id -Encoding ASCII
        Write-Step ("Backend started in background via cmd.exe (PID {0})." -f $proc.Id)
    }
    else {
        Write-Host ("Backend URL: http://localhost:{0}" -f $Port) -ForegroundColor Green
        Push-Location -LiteralPath $backendDir
        try {
            & $mvn '-o' 'spring-boot:run' ("-Dspring-boot.run.arguments=--server.port={0}" -f $Port)
        }
        finally {
            Pop-Location
        }
        exit $LASTEXITCODE
    }
}

if ($Background) {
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
        Write-Ok ("Backend is listening: http://localhost:{0}" -f $Port)
        Write-Step ("API base: http://localhost:{0}/api" -f $Port)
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
        Write-Err ("Backend exited before opening port {0}{1}." -f $Port, $exitCodeText)
    }
    else {
        Write-Err ("Backend did not open port {0} within {1}s." -f $Port, $WaitSeconds)
    }
    Write-Step ("Check logs: {0} , {1}" -f $outLog, $errLog)
    exit 1
}
