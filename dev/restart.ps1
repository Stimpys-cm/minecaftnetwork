<#
.SYNOPSIS
  Reinicia SOLO el servidor indicado: "stop" (o "end" en el proxy) por su consola, espera a que guarde
  y lo vuelve a abrir en su ventana MCN-<servicio> con la misma línea de comandos.
  Nunca mata el proceso: si no se apaga en el tiempo dado, se detiene y avisa.
.EXAMPLE
  dev\restart.ps1 survival
#>
param(
    [Parameter(Mandatory)][string]$Service,
    [int]$StopTimeout = 90,
    [int]$StartTimeout = 180,
    # Uso de deploy.ps1: jar que se copia a plugins\ mientras el servidor está apagado.
    [string]$CopyJar
)
. (Join-Path $PSScriptRoot 'lib.ps1')
Assert-Service $Service
$proc = Get-ServerProcess $Service
if (-not $proc -or -not $proc.Java) {
    throw "MCN-$Service no está encendido. Enciéndelo con scripts\start-all.bat."
}

# La misma línea con la que lo abrió start-all.ps1: todo lo que va después de "/k".
$line = $proc.Cmd.CommandLine
$k = $line.IndexOf('/k ', [StringComparison]::OrdinalIgnoreCase)
if ($k -lt 0) { throw "No entiendo la línea de comandos de MCN-${Service}: $line" }
$command = $line.Substring($k + 3).Trim().Trim('"')
$dir = Join-Path $Runtime $Service

Write-Host "Apagando MCN-$Service..."
Send-ConsoleLine $Service (Get-StopCommand $Service)
try {
    Wait-Process -Id $proc.Java.ProcessId -Timeout $StopTimeout -ErrorAction Stop
} catch {
    throw "MCN-$Service no se apagó en $StopTimeout s. No lo forcé: revisa su ventana."
}
# La ventana vieja (cmd /k) queda abierta sin servidor; se cierra para no duplicar ventanas.
Stop-Process -Id $proc.Cmd.ProcessId -ErrorAction SilentlyContinue

if ($CopyJar) {
    $dest = Join-Path $dir "plugins\$(Split-Path -Leaf $CopyJar)"
    if (Test-Path $dest) { Copy-Item -Force $dest "$dest.prev" }
    Copy-Item -Force $CopyJar $dest
    Write-Host "Copiado $dest" -ForegroundColor Green
}

Start-Process -FilePath 'cmd.exe' -ArgumentList "/k `"$command`"" -WorkingDirectory $dir
Write-Host "Encendiendo MCN-$Service..."
# El log viejo termina en "Stopping"; el nuevo está listo cuando tiene "Done (" sin un "Stopping" después.
$ready = $false
for ($i = 0; $i -lt $StartTimeout -and -not $ready; $i++) {
    Start-Sleep -Seconds 1
    $text = Read-LogFrom $Service 0
    $done = $text.LastIndexOf('Done (')
    $ready = $done -ge 0 -and $done -gt $text.LastIndexOf('Stopping')
}
if ($ready) {
    Write-Host "MCN-$Service listo." -ForegroundColor Green
} else {
    Write-Warning "MCN-$Service no terminó de arrancar en $StartTimeout s. Revisa: Get-Content runtime\$Service\logs\latest.log -Tail 40"
    exit 1
}
