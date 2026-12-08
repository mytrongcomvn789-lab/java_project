# Chuẩn bị chạy SmartDrone bằng Docker trên máy này.
#   1. Chưa có .env thì tạo từ .env.example.
#   2. Cổng nào trong .env đang bị chương trình khác chiếm (vd SQL Server cài sẵn ở 1433) thì đổi sang cổng trống gần nhất.
# Chạy lại bao nhiêu lần cũng được. Sau đó: docker compose up -d --build
# Nếu PowerShell chặn script: powershell -ExecutionPolicy Bypass -File .\setup.ps1

$ErrorActionPreference = 'Stop'
Set-Location -Path $PSScriptRoot
$envFile = Join-Path $PSScriptRoot '.env'
$example = Join-Path $PSScriptRoot '.env.example'

if (-not (Test-Path $envFile)) {
    Copy-Item $example $envFile
    Write-Host 'Da tao .env tu .env.example. Nho doi mat khau mau trong .env.' -ForegroundColor Yellow
}

$lines = [System.Collections.Generic.List[string]](Get-Content $envFile -Encoding UTF8)

function Get-EnvValue([string]$key) {
    foreach ($l in $lines) { if ($l -match "^\s*$key\s*=\s*(.*)$") { return $Matches[1].Trim() } }
    return $null
}

function Set-EnvValue([string]$key, [string]$value) {
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match "^\s*$key\s*=") { $lines[$i] = "$key=$value"; return }
    }
    $lines.Add("$key=$value")
}

# Chương trình đang nghe cổng; cổng do Docker giữ (container của mình đang chạy) coi như trống.
function Get-PortOwner([int]$port) {
    $c = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $c) { return $null }
    $name = (Get-Process -Id $c.OwningProcess -ErrorAction SilentlyContinue).ProcessName
    if ($name -match '^(com\.docker\.backend|com\.docker\.proxy|wslrelay|vpnkit)') { return $null }
    if (-not $name) { $name = "PID $($c.OwningProcess)" }
    return $name
}

$ports = [ordered]@{ DB_PORT = 1433; MINIO_PORT = 9000; MINIO_CONSOLE_PORT = 9001; BACKEND_PORT = 5000; WEB_PORT = 5173 }
$taken = @{}
foreach ($key in $ports.Keys) {
    $value = Get-EnvValue $key
    $port = if ($value) { [int]$value } else { $ports[$key] }
    $owner = Get-PortOwner $port
    $original = $port
    while ($owner -or $taken.ContainsKey($port)) {
        $port++
        $owner = Get-PortOwner $port
    }
    if ($port -ne $original) {
        Write-Host ("{0}: cong {1} dang bi chiem, doi sang {2}" -f $key, $original, $port) -ForegroundColor Yellow
    }
    $taken[$port] = $true
    Set-EnvValue $key $port
}

# Ghi UTF-8 không BOM để Docker Compose và Spring đọc đúng.
[System.IO.File]::WriteAllLines($envFile, $lines, (New-Object System.Text.UTF8Encoding($false)))

$web = Get-EnvValue 'WEB_PORT'
Write-Host ''
Write-Host 'San sang. Chay: docker compose up -d --build' -ForegroundColor Green
Write-Host ("  Web:     http://localhost:{0}" -f $web)
Write-Host ("  Swagger: http://localhost:{0}/swagger" -f $web)
Write-Host ("  MinIO:   http://localhost:{0}" -f (Get-EnvValue 'MINIO_CONSOLE_PORT'))
