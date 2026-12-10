<#
.SYNOPSIS
  Copia de seguridad de la network: base de datos (MariaDB), mundos y configuraciones.

.DESCRIPTION
  Guarda en backups\AAAA-MM-DD_HHmm\ :
    - database.sql        (volcado de minecaft_network; requiere MariaDB encendido)
    - files.zip           (mundos, configuraciones y datos de plugins; sin jars ni logs)
  Borra copias con más días que backups.keepDays (network.config.json).

  Para una copia 100% consistente de los mundos, ejecútalo con los servidores apagados
  o después de "save-all" en cada consola.
#>
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$Root     = Split-Path -Parent $PSScriptRoot
$Runtime  = Join-Path $Root 'runtime'
$Config   = Get-Content (Join-Path $Root 'network.config.json') -Raw | ConvertFrom-Json
$keepDays = if ($Config.backups.keepDays) { [int]$Config.backups.keepDays } else { 7 }
$BackupRoot = Join-Path $Root 'backups'
$stamp    = Get-Date -Format 'yyyy-MM-dd_HHmm'
$target   = Join-Path $BackupRoot $stamp
New-Item -ItemType Directory -Force -Path $target | Out-Null

function Test-Port([int]$port) {
    $client = New-Object Net.Sockets.TcpClient
    try { $client.Connect('127.0.0.1', $port); return $true } catch { return $false } finally { $client.Close() }
}

# 1) Base de datos
$secrets = Get-Content (Join-Path $Runtime 'secrets.json') -Raw | ConvertFrom-Json
$port = [int]$Config.database.port
$dump = Join-Path $Runtime 'mariadb\app\bin\mariadb-dump.exe'
if (Test-Port $port) {
    $sqlFile = Join-Path $target 'database.sql'
    & $dump -h 127.0.0.1 "--port=$port" -u root "--password=$($secrets.dbRootPassword)" `
        --single-transaction --routines --databases minecaft_network "--result-file=$sqlFile"
    if ($LASTEXITCODE -ne 0) { throw 'Falló el volcado de MariaDB.' }
    Write-Host "Base de datos: $sqlFile" -ForegroundColor Green
} else {
    Write-Host 'MariaDB está apagado: se copia la carpeta de datos dentro de files.zip.' -ForegroundColor Yellow
}

# 2) Archivos (a una carpeta temporal y luego ZIP; robocopy tolera archivos en uso)
$staging = Join-Path $target 'staging'
$excludeDirs  = @('logs', 'cache', 'libraries', 'versions', '.paper-remapped', 'crash-reports', 'app', 'bundler', 'recursos-viejos')
$excludeFiles = @('*.jar', 'session.lock', '*.download')
foreach ($dir in Get-ChildItem $Runtime -Directory) {
    if ($dir.Name -eq 'mariadb' -and (Test-Port $port)) { continue }   # ya está en database.sql
    $null = robocopy $dir.FullName (Join-Path $staging $dir.Name) /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP `
        /XD $excludeDirs /XF $excludeFiles
}
Copy-Item (Join-Path $Runtime 'secrets.json') $staging -ErrorAction SilentlyContinue
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath (Join-Path $target 'files.zip') -CompressionLevel Optimal
Remove-Item -Recurse -Force $staging
Write-Host "Archivos: $(Join-Path $target 'files.zip')" -ForegroundColor Green

# 3) Retención
Get-ChildItem $BackupRoot -Directory |
    Where-Object { $_.CreationTime -lt (Get-Date).AddDays(-$keepDays) } |
    ForEach-Object { Remove-Item -Recurse -Force $_.FullName; Write-Host "Copia vieja borrada: $($_.Name)" }

Write-Host "Copia de seguridad lista en $target" -ForegroundColor Green
Write-Host 'Importante: guarda también una copia fuera de esta PC (disco externo o nube).' -ForegroundColor Yellow
