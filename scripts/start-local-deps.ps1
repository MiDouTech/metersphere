param(
    [switch]$Stop
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$ComposeFile = Join-Path $ProjectRoot "dev\docker-compose.yml"
$SecretsFile = Join-Path $ProjectRoot "dev\.env"

& (Join-Path $PSScriptRoot "initialize-dev-secrets.ps1")

if ($Stop) {
    Write-Host "Stopping local dependencies..."
    docker compose --env-file $SecretsFile -f $ComposeFile down
    exit 0
}

Write-Host "Starting local dependencies (MySQL, Redis, Kafka, MinIO)..."
docker compose --env-file $SecretsFile -f $ComposeFile up -d

Write-Host "Waiting for services to become healthy..."
$deadline = (Get-Date).AddMinutes(3)
while ((Get-Date) -lt $deadline) {
    $ps = docker compose --env-file $SecretsFile -f $ComposeFile ps --format json | ConvertFrom-Json
    $unhealthy = @($ps | Where-Object { $_.Health -and $_.Health -ne "healthy" })
    if ($unhealthy.Count -eq 0) {
        Write-Host "All services are healthy."
        break
    }
    Start-Sleep -Seconds 5
}

Write-Host ""
Write-Host "Services:"
Write-Host "  MySQL  : localhost:3306 (root, db=metersphere)"
Write-Host "  Redis  : localhost:6379"
Write-Host "  Kafka  : localhost:9092"
Write-Host "  MinIO  : http://localhost:9000 (console :9001)"
Write-Host "  Credentials are stored privately in dev\.env."
