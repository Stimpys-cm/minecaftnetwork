<#
.SYNOPSIS
  Enciende la network: cada servidor abre su propia ventana de consola.
  Para apagar un servidor escribe "stop" (Paper) o "end" (Velocity) en su ventana.
  MariaDB se apaga cerrando su ventana (o con Ctrl+C) después de apagar los servidores.

.PARAMETER PrepareOnly
  Solo ajusta Geyser/Floodgate y copia la clave; no enciende nada (lo usa el panel de control).
#>
param([switch]$PrepareOnly)
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root 'runtime'
$Config  = Get-Content (Join-Path $Root 'network.config.json') -Raw | ConvertFrom-Json

if (-not (Test-Path (Join-Path $Runtime 'proxy\server.jar'))) {
    throw 'La network no está instalada. Ejecuta primero scripts\setup.bat'
}

# Geyser debe usar Floodgate para que Bedrock entre sin cuenta de Java.
# Su config.yml aparece después del primer arranque del proxy, así que lo revisamos en cada inicio.
$geyserConfig = Join-Path $Runtime 'proxy\plugins\Geyser-Velocity\config.yml'
if (Test-Path $geyserConfig) {
    $yml = Get-Content $geyserConfig -Raw
    $new = [regex]::Replace($yml, '(?m)^(\s*)auth-type:\s*\S+', '${1}auth-type: floodgate')
    if ($new -ne $yml) {
        [IO.File]::WriteAllText($geyserConfig, $new)
        Write-Host 'Geyser configurado para usar Floodgate.' -ForegroundColor Green
    }
}

# Floodgate: el proxy manda los datos de Bedrock a los servidores y todos usan la misma clave.
# key.pem y config.yml aparecen después del primer arranque del proxy; por eso se revisa en cada inicio.
$floodgateProxy = Join-Path $Runtime 'proxy\plugins\floodgate'
$floodgateConfig = Join-Path $floodgateProxy 'config.yml'
if (Test-Path $floodgateConfig) {
    $yml = Get-Content $floodgateConfig -Raw
    $new = [regex]::Replace($yml, '(?m)^(\s*)send-floodgate-data:\s*\S+', '${1}send-floodgate-data: true')
    if ($new -ne $yml) {
        [IO.File]::WriteAllText($floodgateConfig, $new)
        Write-Host 'Floodgate del proxy: send-floodgate-data activado.' -ForegroundColor Green
    }
}
$floodgateKey = Join-Path $floodgateProxy 'key.pem'
$firstRun = -not (Test-Path $floodgateKey)
if (-not $firstRun) {
    foreach ($entry in $Config.servers.PSObject.Properties) {
        $dest = Join-Path $Runtime "$($entry.Name)\plugins\floodgate"
        New-Item -ItemType Directory -Force -Path $dest | Out-Null
        Copy-Item -Force $floodgateKey (Join-Path $dest 'key.pem')
    }
}

if ($PrepareOnly) {
    if ($firstRun) { Write-Host 'PRIMER-ARRANQUE' }
    exit 0
}

# Banderas recomendadas por PaperMC (Aikar's flags).
$aikar = '-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions ' +
         '-XX:+DisableExplicitGC -XX:+AlwaysPreTouch -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 ' +
         '-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 ' +
         '-XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 ' +
         '-XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1'

function Start-Server($title, $dir, $memory, $extraArgs, $serverArgs = '--nogui') {
    $cmd = "title $title && java -Xms$memory -Xmx$memory $extraArgs -jar server.jar $serverArgs"
    Start-Process -FilePath 'cmd.exe' -ArgumentList '/k', $cmd -WorkingDirectory $dir
    Write-Host "Iniciando $title ($memory de RAM)"
}

# 1) Base de datos compartida (LuckPerms). Los servidores no arrancan bien sin ella.
$dbPort = [int]$Config.database.port
function Test-Port([int]$port) {
    $client = New-Object Net.Sockets.TcpClient
    try { $client.Connect('127.0.0.1', $port); return $true } catch { return $false } finally { $client.Close() }
}
if (-not (Test-Port $dbPort)) {
    $dbBin  = Join-Path $Runtime 'mariadb\app\bin'
    $dbData = Join-Path $Runtime 'mariadb\data'
    $cmd = "title MCN-mariadb && mariadbd.exe --datadir=`"$dbData`" --port=$dbPort --bind-address=127.0.0.1 --console"
    # Un solo string: la ruta puede tener espacios (por ejemplo "Minecaft Network").
    Start-Process -FilePath 'cmd.exe' -ArgumentList "/k `"$cmd`"" -WorkingDirectory $dbBin
    Write-Host 'Iniciando MariaDB...'
    for ($i = 0; $i -lt 60 -and -not (Test-Port $dbPort); $i++) { Start-Sleep -Milliseconds 500 }
    if (-not (Test-Port $dbPort)) { throw "MariaDB no respondió en el puerto $dbPort. Revisa la ventana MCN-mariadb." }
}
Write-Host 'MariaDB listo.' -ForegroundColor Green

# 2) Servidores Paper y 3) proxy.
foreach ($entry in $Config.servers.PSObject.Properties) {
    Start-Server "MCN-$($entry.Name)" (Join-Path $Runtime $entry.Name) $entry.Value.memory $aikar
}
Start-Sleep -Seconds 5
Start-Server 'MCN-proxy' (Join-Path $Runtime 'proxy') $Config.proxy.memory '-XX:+UseG1GC -XX:G1HeapRegionSize=4M -XX:+UnlockExperimentalVMOptions -XX:+ParallelRefProcEnabled -XX:+AlwaysPreTouch' ''

# 4) Proxy de pruebas del bot (solo escucha en 127.0.0.1, nadie de fuera puede entrar por aquí).
$testDir = Join-Path $Runtime 'proxy-test'
if ($Config.testProxy -and $Config.testProxy.enabled -and (Test-Path (Join-Path $testDir 'server.jar'))) {
    Start-Server 'MCN-proxy-test' $testDir $Config.testProxy.memory '-XX:+UseG1GC' ''
    Write-Host "Bot:     scripts\start-bot.bat (entra por 127.0.0.1:$($Config.testProxy.port))" -ForegroundColor Green
}

Write-Host ''
Write-Host "Java:    conéctate a localhost:$($Config.proxy.port)" -ForegroundColor Green
Write-Host 'Bedrock: conéctate a la IP de tu PC, puerto 19132' -ForegroundColor Green

if ($firstRun) {
    Write-Host ''
    Write-Host 'PRIMER ARRANQUE: cuando todo termine de cargar, apaga todos los servidores y vuelve a ejecutar start-all.bat.' -ForegroundColor Yellow
    Write-Host 'Así Geyser y Floodgate quedan configurados y los servidores comparten la clave de Floodgate.' -ForegroundColor Yellow
}
