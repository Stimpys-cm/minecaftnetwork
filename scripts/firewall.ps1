<#
.SYNOPSIS
  Reglas de Windows Firewall para la network. Ejecutar como administrador.
  Abre SOLO: 25565/TCP (Java) y 19132/UDP (Bedrock).
  Bloquea desde fuera: servidores Paper (25566-25568) y MariaDB (3306).
  Uso: scripts\firewall.bat          (crear o actualizar)
       scripts\firewall.bat -Remove  (quitar las reglas)
#>
param([switch]$Remove)
$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Abre la terminal como administrador para cambiar el firewall.'
}
$group  = 'Minecaft Network'
$Config = Get-Content (Join-Path (Split-Path -Parent $PSScriptRoot) 'network.config.json') -Raw | ConvertFrom-Json

Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue | Remove-NetFirewallRule
if ($Remove) { Write-Host 'Reglas quitadas.' -ForegroundColor Green; return }

$javaPort = [int]$Config.proxy.port
$backendPorts = @($Config.servers.PSObject.Properties | ForEach-Object { [string]$_.Value.port })
New-NetFirewallRule -Group $group -DisplayName 'MCN Java (TCP)'    -Direction Inbound -Protocol TCP -LocalPort $javaPort -Action Allow | Out-Null
New-NetFirewallRule -Group $group -DisplayName 'MCN Bedrock (UDP)' -Direction Inbound -Protocol UDP -LocalPort 19132 -Action Allow | Out-Null
New-NetFirewallRule -Group $group -DisplayName 'MCN bloquear backends' -Direction Inbound -Protocol TCP -LocalPort $backendPorts -Action Block | Out-Null
New-NetFirewallRule -Group $group -DisplayName 'MCN bloquear MariaDB'  -Direction Inbound -Protocol TCP -LocalPort ([int]$Config.database.port) -Action Block | Out-Null
Write-Host "Abierto: $javaPort/TCP y 19132/UDP. Bloqueado: $($backendPorts -join ', ') y $($Config.database.port)." -ForegroundColor Green
Write-Host 'Para jugar desde Internet también hay que abrir esos dos puertos en el router (port forwarding).' -ForegroundColor Yellow
