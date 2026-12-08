<#
.SYNOPSIS
  Enciende BotanicaBot: entra por el proxy de pruebas (solo local) y obedece las tareas de runtime\bot\inbox.
  Resultados en runtime\bot\outbox, estado en runtime\bot\status.json y registro en runtime\bot\bot.log.
  Para apagarlo cierra su ventana (o Ctrl+C).
#>
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root 'runtime'
$Config  = Get-Content (Join-Path $Root 'network.config.json') -Raw | ConvertFrom-Json
$node    = Join-Path $Runtime 'node\node.exe'
$botDir  = Join-Path $Root 'tools\bot'

if (-not (Test-Path $node) -or -not (Test-Path (Join-Path $botDir 'node_modules\mineflayer'))) {
    throw 'El bot no está instalado. Ejecuta primero scripts\setup.bat'
}
$port = [int]$Config.testProxy.port
$client = New-Object Net.Sockets.TcpClient
try { $client.Connect('127.0.0.1', $port) } catch { throw "El proxy de pruebas no responde en 127.0.0.1:$port. Ejecuta start-all.bat y espera a que cargue." } finally { $client.Close() }

$cmd = "title MCN-bot && `"$node`" bot.js"
Start-Process -FilePath 'cmd.exe' -ArgumentList "/k `"$cmd`"" -WorkingDirectory $botDir
Write-Host "BotanicaBot iniciado. Tareas: runtime\bot\inbox  |  Resultados: runtime\bot\outbox" -ForegroundColor Green
