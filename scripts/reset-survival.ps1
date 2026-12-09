<#
.SYNOPSIS
  Regenera el mundo del Survival desde cero (mundo nuevo, pueblo nuevo).

.DESCRIPTION
  Con el servidor Survival APAGADO:
  - Mueve el mundo actual (world, world_nether, world_the_end) y los terrenos de GriefPrevention a
    runtime\backups\survival-mundo-FECHA\ (no se borra nada: se puede volver atrás copiándolos de nuevo).
  - Pone una semilla nueva (al azar, o la que indiques con -Semilla).
  - Deja una marca para que NetworkSurvival olvide el pueblo viejo al arrancar: busca sitio y construye el pueblo,
    la mina y el spawn en el mundo nuevo.
  El dinero, los rangos, las misiones, las subastas y las llaves se conservan.

.PARAMETER Semilla
  Semilla del mundo nuevo (vacío = al azar).

.PARAMETER Si
  No preguntar antes de empezar.
#>
param(
    [string]$Semilla = '',
    [switch]$Si
)
$ErrorActionPreference = 'Stop'
$Root     = Split-Path -Parent $PSScriptRoot
$Survival = Join-Path $Root 'runtime\survival'

if (-not (Test-Path (Join-Path $Survival 'server.properties'))) {
    throw 'No está instalado el Survival (runtime\survival). Ejecuta primero scripts\setup.bat'
}

# ¿Está encendido? Paper bloquea world\session.lock mientras corre.
$lock = Join-Path $Survival 'world\session.lock'
if (Test-Path $lock) {
    try {
        $f = [IO.File]::Open($lock, 'Open', 'ReadWrite', 'None')
        $f.Close()
    } catch {
        throw 'El Survival está encendido. Escribe "stop" en su ventana y vuelve a ejecutar este script.'
    }
}

if (-not $Si) {
    Write-Host 'Esto cambia el mundo del Survival por uno NUEVO (el viejo se guarda en runtime\backups).' -ForegroundColor Yellow
    $r = Read-Host 'Escribe SI para seguir'
    if ($r -ne 'SI' -and $r -ne 'si') { Write-Host 'Cancelado.'; exit 1 }
}

$stamp  = Get-Date -Format 'yyyy-MM-dd_HH-mm-ss'
$backup = Join-Path $Root "runtime\backups\survival-mundo-$stamp"
New-Item -ItemType Directory -Force -Path $backup | Out-Null

$moved = 0
foreach ($name in 'world', 'world_nether', 'world_the_end') {
    $dir = Join-Path $Survival $name
    if (Test-Path $dir) {
        Move-Item $dir (Join-Path $backup $name)
        $moved++
    }
}
# terrenos protegidos del mundo viejo
$gp = Join-Path $Survival 'plugins\GriefPreventionData\ClaimData'
if (Test-Path $gp) {
    Move-Item $gp (Join-Path $backup 'ClaimData')
}
# copias del terreno del pueblo viejo (ya no sirven en el mundo nuevo)
$vb = Join-Path $Survival 'plugins\NetworkSurvival\backups'
if (Test-Path $vb) {
    Move-Item $vb (Join-Path $backup 'pueblo-backups')
}
Write-Host "Mundo viejo guardado en $backup ($moved carpetas)." -ForegroundColor Green

# semilla nueva
$props = Join-Path $Survival 'server.properties'
$text = Get-Content $props -Raw
if ($text -match '(?m)^level-seed=') {
    $text = [regex]::Replace($text, '(?m)^level-seed=.*$', "level-seed=$Semilla")
} else {
    $text = $text.TrimEnd() + "`r`nlevel-seed=$Semilla`r`n"
}
[IO.File]::WriteAllText($props, $text)
Write-Host ('Semilla: ' + $(if ($Semilla) { $Semilla } else { 'al azar' })) -ForegroundColor Green

# marca para NetworkSurvival: olvidar el pueblo y el spawn del mundo viejo
$ns = Join-Path $Survival 'plugins\NetworkSurvival'
New-Item -ItemType Directory -Force -Path $ns | Out-Null
Set-Content -Path (Join-Path $ns 'reiniciar-pueblo') -Value "Mundo regenerado el $stamp" -Encoding UTF8

Write-Host ''
Write-Host 'Listo. Enciende la network (scripts\start-all.bat): el Survival genera el mundo nuevo y construye el pueblo solo.' -ForegroundColor Cyan
Write-Host 'Mira la consola del Survival: avisa del sitio elegido y del avance del pueblo.' -ForegroundColor Cyan
