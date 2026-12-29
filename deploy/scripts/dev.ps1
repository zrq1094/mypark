[CmdletBinding()]
param(
    [ValidateSet('Init', 'Infra', 'Build', 'Server', 'Admin', 'Stack', 'Artifacts', 'Status')]
    [string]$Action = 'Status',
    [string]$WslDistro = 'Ubuntu'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path

function Invoke-Compose {
    param([string[]]$ComposeArguments)
    $arguments = @('compose', '--env-file', '.env', '-f', 'deploy/docker-compose.yml') + $ComposeArguments
    if (Get-Command docker -ErrorAction SilentlyContinue) {
        & docker @arguments
    } else {
        & wsl.exe -d $WslDistro -u root -- docker @arguments
    }
    if ($LASTEXITCODE) { throw "Docker Compose exited with code $LASTEXITCODE." }
}

function Select-Java21 {
    $localJdk = Get-ChildItem '.runtime/jdk' -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'bin/java.exe') } | Select-Object -First 1
    if ($localJdk) { $env:JAVA_HOME = $localJdk.FullName }
    if ($env:JAVA_HOME) { $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path" }
    if ((& java --version | Select-Object -First 1) -notmatch '\b21\.') {
        throw 'Set JAVA_HOME to a Java 21 installation.'
    }
}

Push-Location $root
try {
    if ($Action -eq 'Init') {
        New-Item -ItemType Directory './deploy/.runtime/mqtt' -Force | Out-Null
        & python deploy/scripts/init-dev.py
        if ($LASTEXITCODE) { throw 'Initialize credentials after installing the Python bcrypt package.' }
        return
    }
    if (-not (Test-Path '.env')) { throw 'Run dev.ps1 Init first.' }
    foreach ($line in Get-Content '.env') {
        if ($line -match '^([A-Z][A-Z0-9_]*)=(.*)$') {
            [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim("'"), 'Process')
        }
    }
    switch ($Action) {
        'Infra' { Invoke-Compose -ComposeArguments @('up', '-d', '--wait', 'mysql', 'redis', 'mosquitto') }
        'Stack' { Invoke-Compose -ComposeArguments @('--profile', 'app', 'up', '-d', '--build', '--wait') }
        'Artifacts' { Invoke-Compose -ComposeArguments @('-f', 'deploy/docker-compose.artifacts.yml', '--profile', 'app', 'up', '-d', '--build', '--wait') }
        'Status' { Invoke-Compose -ComposeArguments @('--profile', 'app', 'ps') }
        'Build' {
            Select-Java21
            & mvn -B -f parking-server/pom.xml -pl yudao-server -am -DskipTests package
            if ($LASTEXITCODE) { throw 'Maven build failed.' }
            Push-Location parking-admin
            try {
                $env:VITE_APP_CAPTCHA_ENABLE = $env:MR_CAPTCHA_ENABLED
                $env:VITE_BASE_URL = ''
                & corepack pnpm@10.28.0 install --frozen-lockfile
                if ($LASTEXITCODE) { throw 'pnpm install failed.' }
                & corepack pnpm@10.28.0 build:prod
                if ($LASTEXITCODE) { throw 'Frontend build failed.' }
            } finally { Pop-Location }
        }
        'Server' {
            Select-Java21
            $runDirectory = Join-Path '.runtime' "server-$PID"
            New-Item -ItemType Directory -Path $runDirectory -Force | Out-Null
            $jar = Join-Path $runDirectory 'yudao-server.jar'
            Copy-Item 'parking-server/yudao-server/target/yudao-server.jar' $jar
            & java '-Duser.timezone=UTC' -jar $jar
            if ($LASTEXITCODE) { throw 'Backend stopped with an error.' }
        }
        'Admin' {
            $env:VITE_PORT = $env:ADMIN_PORT
            $env:VITE_APP_CAPTCHA_ENABLE = $env:MR_CAPTCHA_ENABLED
            $env:VITE_BASE_URL = ''
            $env:MR_VITE_TARGET = "http://127.0.0.1:$env:BACKEND_PORT"
            Push-Location parking-admin
            try {
                & corepack pnpm@10.28.0 dev --host 127.0.0.1 --strictPort
                if ($LASTEXITCODE) { throw 'Vite stopped with an error.' }
            } finally { Pop-Location }
        }
    }
} finally {
    Pop-Location
}
