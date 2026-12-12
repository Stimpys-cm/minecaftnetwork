<#
  Funciones compartidas por dev\restart.ps1, dev\console.ps1 y dev\deploy.ps1.
  Solo toca el servidor que se nombra: nunca Velocity, MariaDB ni el Lobby si no se piden.
  No usa RCON: escribe en la consola de la ventana MCN-<servicio> que abre scripts\start-all.ps1.
#>
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root 'runtime'
$Services = @('survival', 'lobby', 'skywars', 'proxy', 'proxy-test')

function Assert-Service([string]$name) {
    if ($Services -notcontains $name) {
        throw "Servicio desconocido '$name'. Usa uno de: $($Services -join ', ') (MariaDB no se reinicia desde aquí)."
    }
}

# La ventana de consola del servicio (cmd.exe con "title MCN-<servicio>") y su proceso java.
function Get-ServerProcess([string]$name) {
    $title = "title MCN-$name "
    $cmd = Get-CimInstance Win32_Process -Filter "Name = 'cmd.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($title) } | Select-Object -First 1
    if (-not $cmd) { return $null }
    $java = Get-CimInstance Win32_Process -Filter "Name = 'java.exe' AND ParentProcessId = $($cmd.ProcessId)" |
        Select-Object -First 1
    [pscustomobject]@{ Cmd = $cmd; Java = $java }
}

function Get-StopCommand([string]$name) {
    if ($name -like 'proxy*') { 'end' } else { 'stop' }
}

function Get-LogPath([string]$name) {
    Join-Path $Runtime "$name\logs\latest.log"
}

# Escribe una línea en la consola del servidor desde otro powershell (AttachConsole cambia la consola de quien lo llama).
function Send-ConsoleLine([string]$name, [string]$line) {
    $proc = Get-ServerProcess $name
    if (-not $proc -or -not $proc.Java) { throw "MCN-$name no está encendido." }
    $helper = Join-Path $PSScriptRoot 'console-inject.ps1'
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $helper -TargetPid $proc.Cmd.ProcessId -Line $line
    if ($LASTEXITCODE -ne 0) { throw "No se pudo escribir en la consola de MCN-$name (código $LASTEXITCODE)." }
}

function Get-LogSize([string]$name) {
    $log = Get-LogPath $name
    if (Test-Path $log) { (Get-Item $log).Length } else { 0 }
}

# Lo que se agregó a latest.log desde $fromBytes (si el log rotó, lo lee completo).
function Read-LogFrom([string]$name, [long]$fromBytes) {
    $log = Get-LogPath $name
    if (-not (Test-Path $log)) { return '' }
    $fs = [IO.File]::Open($log, 'Open', 'Read', 'ReadWrite')
    try {
        if ($fs.Length -lt $fromBytes) { $fromBytes = 0 }
        $fs.Seek($fromBytes, 'Begin') | Out-Null
        (New-Object IO.StreamReader($fs, [Text.Encoding]::UTF8)).ReadToEnd()
    } finally { $fs.Close() }
}
