[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$SkipFrontend
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root '.runtime/microservices'
$DatabaseDirectory = Join-Path $Runtime 'h2'
New-Item -ItemType Directory -Force -Path $DatabaseDirectory | Out-Null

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
& (Join-Path $PSScriptRoot 'stop-local.ps1') -Edition microservices

if (-not $SkipBuild) {
    & mvn -f (Join-Path $Root 'platform-common/pom.xml') -q -DskipTests install
    if ($LASTEXITCODE -ne 0) { throw 'Shared module build failed' }
    & mvn -f (Join-Path $Root 'microservices/pom.xml') -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Microservice reactor build failed' }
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

$databasePath = (Join-Path $DatabaseDirectory 'agent_platform').Replace('\', '/')
$env:APP_DEMO_MODE = 'true'
$env:DB_URL = "jdbc:h2:file:$databasePath;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE;DB_CLOSE_DELAY=-1"
$env:DB_USERNAME = 'sa'
$env:DB_PASSWORD = ''
$env:DB_DRIVER = 'org.h2.Driver'
$env:INTERNAL_SIGNING_SECRET = 'microservice-local-demo-secret-change-me-0123456789'
$env:PREVIEW_SIGNING_SECRET = 'railway-demo-preview-secret'
$env:APP_UPLOAD_DIR = Join-Path $Root 'data/uploads'
$env:UPLOAD_DIR = Join-Path $Root 'data/uploads'
$env:RAG_SIDECAR_URL = 'http://127.0.0.1:8010'
$env:RAG_SIDECAR_ENABLED = 'true'
# 5174 用于与单体版前端并行验证微服务版，生产环境应仅保留实际域名。
$env:CORS_ALLOWED_ORIGINS = 'http://localhost:5173,http://127.0.0.1:5173,http://localhost:5174,http://127.0.0.1:5174'
$env:IAM_SERVICE_URL = 'http://127.0.0.1:9011'
$env:AGENT_CORE_URL = 'http://127.0.0.1:9012'
$env:MCP_BUS_URL = 'http://127.0.0.1:9013'
$env:RAG_SERVICE_URL = 'http://127.0.0.1:9014'
$env:MODEL_GATEWAY_URL = 'http://127.0.0.1:9015'
$env:AUDIT_SECURITY_URL = 'http://127.0.0.1:9016'
$env:RESOURCE_QUOTA_URL = 'http://127.0.0.1:9017'
$env:JOB_SCHEDULER_URL = 'http://127.0.0.1:9018'

$services = @(
    @{ Name = 'iam-service'; Port = 9011 },
    @{ Name = 'agent-core'; Port = 9012 },
    @{ Name = 'mcp-bus'; Port = 9013 },
    @{ Name = 'model-gateway'; Port = 9015 },
    @{ Name = 'audit-security'; Port = 9016 },
    @{ Name = 'resource-quota'; Port = 9017 },
    @{ Name = 'rag-service'; Port = 9014 },
    @{ Name = 'job-scheduler'; Port = 9018 },
    @{ Name = 'openapi-gateway'; Port = 9000 }
)

Start-LocalProcess 'rag-sidecar' $python @('-m', 'uvicorn', 'app:app', '--host', '127.0.0.1', '--port', '8010') `
    (Join-Path $Root 'rag-service') 'http://127.0.0.1:8010/health'
foreach ($service in $services) {
    $env:SERVER_PORT = [string]$service.Port
    # 审计服务始终写本地哈希链，其他领域服务通过 outbox 投递审计事件。
    $env:APP_AUDIT_REMOTE_ENABLED = if ($service.Name -eq 'audit-security') { 'false' } else { 'true' }
    $jar = Join-Path $Root "microservices/$($service.Name)/target/$($service.Name)-1.0.0.jar"
    Start-LocalProcess $service.Name 'java' @('-jar', $jar) (Join-Path $Root "microservices/$($service.Name)") `
        "http://127.0.0.1:$($service.Port)/actuator/health"
}
# 可复用已运行的前端实例；仅后端联调时跳过前端，避免与单体版 Vite 端口冲突。
if (-not $SkipFrontend) {
    # 微服务版浏览器请求必须经过 9000 网关，而不是 Vite 默认的单体版 8080 端口。
    $env:BACKEND_URL = 'http://127.0.0.1:9000'
    Start-LocalProcess 'frontend' 'pnpm.cmd' @('--dir', (Join-Path $Root 'frontend'), 'dev', '--port', '5173') `
        $Root 'http://127.0.0.1:5173/'
}

Write-Host 'Microservice edition started:'
Write-Host '  Frontend: http://127.0.0.1:5173'
Write-Host '  Gateway:  http://127.0.0.1:9000'
Write-Host '  Logs:     .runtime/microservices'
