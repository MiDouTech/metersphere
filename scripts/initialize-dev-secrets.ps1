param(
    [switch]$WriteRedisConfig
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$SecretsFile = Join-Path $ProjectRoot "dev\.env"

$RequiredKeys = @(
    "MS_DEV_MYSQL_ROOT_PASSWORD",
    "MS_DEV_REDIS_PASSWORD",
    "MS_DEV_MINIO_ROOT_USER",
    "MS_DEV_MINIO_ROOT_PASSWORD"
)

function New-DevSecret([int]$ByteCount = 32) {
    $bytes = New-Object byte[] $ByteCount
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
    } finally {
        $generator.Dispose()
    }
    return [Convert]::ToBase64String($bytes).TrimEnd("=").Replace("+", "-").Replace("/", "_")
}

function Protect-PrivateFile([string]$Path) {
    if ($env:OS -eq "Windows_NT") {
        $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
        $acl = New-Object System.Security.AccessControl.FileSecurity
        $acl.SetOwner($identity)
        $acl.SetAccessRuleProtection($true, $false)
        $rule = [System.Security.AccessControl.FileSystemAccessRule]::new(
            $identity,
            [System.Security.AccessControl.FileSystemRights]::FullControl,
            [System.Security.AccessControl.AccessControlType]::Allow
        )
        $acl.AddAccessRule($rule)
        Set-Acl -LiteralPath $Path -AclObject $acl
        return
    }

    $chmod = Get-Command chmod -ErrorAction Stop
    & $chmod.Source 600 $Path
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to restrict permissions on private local development file $Path."
    }
}

if (-not (Test-Path -LiteralPath $SecretsFile)) {
    $encoding = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($SecretsFile, "", $encoding)
    Protect-PrivateFile $SecretsFile

    $lines = @(
        "MS_DEV_MYSQL_ROOT_PASSWORD=$(New-DevSecret)",
        "MS_DEV_REDIS_PASSWORD=$(New-DevSecret)",
        "MS_DEV_MINIO_ROOT_USER=msdev_$(New-DevSecret 9)",
        "MS_DEV_MINIO_ROOT_PASSWORD=$(New-DevSecret)"
    )
    [System.IO.File]::WriteAllLines($SecretsFile, [string[]]$lines, $encoding)
}

Protect-PrivateFile $SecretsFile

$values = @{}
foreach ($line in Get-Content -LiteralPath $SecretsFile) {
    if ($line -match '^\s*([A-Z0-9_]+)=(.*)$') {
        $values[$Matches[1]] = $Matches[2]
    }
}

foreach ($key in $RequiredKeys) {
    if (-not $values.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($values[$key])) {
        throw "dev/.env is missing required value $key."
    }
    if ($key -eq "MS_DEV_MINIO_ROOT_USER") {
        if ($values[$key] -notmatch '^[A-Za-z0-9_-]{12,64}$') {
            throw "dev/.env value $key does not meet the generated credential format. Remove the file to regenerate it."
        }
    } elseif ($values[$key] -notmatch '^[A-Za-z0-9_-]{32,}$') {
        throw "dev/.env value $key does not meet the generated credential format. Remove the file to regenerate it."
    }
    Set-Item -Path "Env:$key" -Value $values[$key]
}

if ($WriteRedisConfig) {
    $runtimeConfDir = Join-Path $ProjectRoot "local-runtime\conf"
    $redissonFile = Join-Path $runtimeConfDir "redisson.yml"
    New-Item -ItemType Directory -Force -Path $runtimeConfDir | Out-Null
    $encoding = New-Object System.Text.UTF8Encoding($false)
    if (-not (Test-Path -LiteralPath $redissonFile)) {
        [System.IO.File]::WriteAllText($redissonFile, "", $encoding)
    }
    Protect-PrivateFile $redissonFile
    $redissonConfig = @"
singleServerConfig:
  address: "redis://127.0.0.1:6379"
  password: "$env:MS_DEV_REDIS_PASSWORD"
  database: 1
"@
    [System.IO.File]::WriteAllText($redissonFile, $redissonConfig, $encoding)
    Protect-PrivateFile $redissonFile
}

Write-Host "Local development credentials are ready in the ignored dev\.env file."
