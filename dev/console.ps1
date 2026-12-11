<#
.SYNOPSIS
  Manda un comando a la consola de un servidor y muestra lo que respondió en latest.log.
.EXAMPLE
  dev\console.ps1 survival "ns reload economia"
#>
param(
    [Parameter(Mandatory)][string]$Service,
    [Parameter(Mandatory)][string]$Command,
    [int]$WaitSeconds = 3
)
. (Join-Path $PSScriptRoot 'lib.ps1')
Assert-Service $Service
$before = Get-LogSize $Service
Send-ConsoleLine $Service $Command
Start-Sleep -Seconds $WaitSeconds
$out = Read-LogFrom $Service $before
if ($out) { ($out -split "`r?`n" | Select-Object -Last 40) -join "`n" } else { Write-Host '(sin respuesta en el log)' }
