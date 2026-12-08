$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$ConfigTemplate = Join-Path $ProjectRoot "dev\conf\metersphere.properties.example"
$RuntimeConfDir = Join-Path $ProjectRoot "local-runtime\conf"
$RuntimeLogDir = Join-Path $ProjectRoot "local-runtime\logs\metersphere"
$RuntimeJmeterDir = Join-Path $ProjectRoot "local-runtime\jmeter"

& (Join-Path $PSScriptRoot "initialize-dev-secrets.ps1") -WriteRedisConfig

New-Item -ItemType Directory -Force -Path $RuntimeConfDir, $RuntimeLogDir, $RuntimeJmeterDir | Out-Null

function Sync-BackendStaticAssets {
    $staticDir = Join-Path $ProjectRoot "backend\app\src\main\resources\static"
    $publicDir = Join-Path $ProjectRoot "frontend\public"
    if (-not (Test-Path $publicDir)) {
        Write-Warning "frontend/public not found, skip static asset sync."
        return
    }
    New-Item -ItemType Directory -Force -Path $staticDir | Out-Null
    Copy-Item -Recurse -Force (Join-Path $publicDir "*") $staticDir
    Write-Host "Synced frontend/public to backend static resources."
}

Sync-BackendStaticAssets

Copy-Item -Force $ConfigTemplate (Join-Path $RuntimeConfDir "metersphere.properties")

Write-Host "Local runtime directories initialized."
