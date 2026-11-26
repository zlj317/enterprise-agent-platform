[CmdletBinding()]
param([switch]$SkipBuild)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root '.runtime/monolith'
New-Item -ItemType Directory -Force -Path $Runtime | Out-Null

function Stop-TrackedProcess {
    param([string]$Name)
    $pidFile = Join-Path $Runtime "$Name.pid"
    if (Test-Path $pidFile) {
        $processId = Get-Content $pidFile -ErrorAction SilentlyContinue
        if ($processId) {
            Stop-Process -Id ([int]$processId) -Force -ErrorAction SilentlyContinue
        }
        Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
    }
}

function Start-LocalProcess {
    param(
        [string]$Name,
        [string]$FilePath,
        [string[]]$ProcessArguments,
        [string]$WorkDirectory,
        [string]$HealthUrl
    )
    Stop-TrackedProcess $Name
    $stdout = Join-Path $Runtime "$Name.out.log"
    $stderr = Join-Path $Runtime "$Name.err.log"
    $process = Start-Process -FilePath $FilePath -ArgumentList $ProcessArguments `
        -WorkingDirectory $WorkDirectory -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr -WindowStyle Hidden -PassThru
    Set-Content -Path (Join-Path $Runtime "$Name.pid") -Value $process.Id
    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        if ($process.HasExited) {
            throw "$Name exited during startup. Inspect $stderr"
        }
        try {
            $response = Invoke-WebRequest -Uri $HealthUrl -UseBasicParsing -TimeoutSec 2
            if ($response.StatusCode -eq 200) { return }
        } catch { }
        Start-Sleep -Milliseconds 500
    }
    throw "$Name did not become healthy. Inspect $stdout and $stderr"
}

# Windows 会锁定运行中的 JAR，重建前先停止本脚本跟踪的旧进程。
& (Join-Path $PSScriptRoot 'stop-local.ps1') -Edition monolith

if (-not $SkipBuild) {
    & mvn -f (Join-Path $Root 'platform-common/pom.xml') -q -DskipTests install
    if ($LASTEXITCODE -ne 0) { throw 'Shared module build failed' }
    & mvn -f (Join-Path $Root 'backend/pom.xml') -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Backend build failed' }
}
if (-not (Test-Path (Join-Path $Root 'frontend/node_modules'))) {
    & pnpm --dir (Join-Path $Root 'frontend') install --frozen-lockfile
    if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed' }
}

$python = Join-Path $Root '.venv-rag/Scripts/python.exe'
if (-not (Test-Path $python)) {
    & python -m venv (Join-Path $Root '.venv-rag')
    if ($LASTEXITCODE -ne 0) { throw 'Unable to create the RAG virtual environment' }
    & $python -m pip install -r (Join-Path $Root 'rag-service/requirements.txt')
    if ($LASTEXITCODE -ne 0) { throw 'RAG dependency installation failed' }
}

$env:APP_DEMO_MODE = 'true'
$env:SERVER_PORT = '8080'
$env:APP_UPLOAD_DIR = Join-Path $Root 'data/uploads'
$env:RAG_SIDECAR_URL = 'http://127.0.0.1:8000'
$env:RAG_SIDECAR_ENABLED = 'true'
$env:PREVIEW_SIGNING_SECRET = 'railway-demo-preview-secret'

Start-LocalProcess 'rag' $python @('-m', 'uvicorn', 'app:app', '--host', '127.0.0.1', '--port', '8000') `
    (Join-Path $Root 'rag-service') 'http://127.0.0.1:8000/health'
Start-LocalProcess 'backend' 'java' @('-jar', (Join-Path $Root 'backend/target/enterprise-agent-platform-1.0.0.jar')) `
    $Root 'http://127.0.0.1:8080/actuator/health'
# 单体版浏览器请求必须指向 8080，避免继承其他版本启动脚本留下的网关地址。
$env:BACKEND_URL = 'http://127.0.0.1:8080'
Start-LocalProcess 'frontend' 'pnpm.cmd' @('--dir', (Join-Path $Root 'frontend'), 'dev', '--port', '5173') `
    $Root 'http://127.0.0.1:5173/'

Write-Host 'Monolith edition started:'
Write-Host '  Frontend: http://127.0.0.1:5173'
Write-Host '  Backend:  http://127.0.0.1:8080'
Write-Host '  Logs:     .runtime/monolith'
