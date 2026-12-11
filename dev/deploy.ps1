<#
.SYNOPSIS
  Compila NetworkSurvival.jar, lo copia a runtime\survival\plugins\ y reinicia SOLO el Survival.
  Guarda el jar anterior como NetworkSurvival.jar.prev. Si el Survival está apagado, solo copia el jar.
#>
param([switch]$NoRestart)
. (Join-Path $PSScriptRoot 'lib.ps1')
$plugins = Join-Path $Root 'plugins'
Push-Location $plugins
try {
    & (Join-Path $plugins 'gradlew.bat') ':networksurvival:shadowJar' -q
    if ($LASTEXITCODE -ne 0) { throw 'La compilación falló; no se copió nada.' }
} finally { Pop-Location }

$jar = Join-Path $plugins 'networksurvival\build\libs\NetworkSurvival.jar'
$dest = Join-Path $Runtime 'survival\plugins\NetworkSurvival.jar'
$running = Get-ServerProcess 'survival'

function Copy-Jar {
    if (Test-Path $dest) { Copy-Item -Force $dest "$dest.prev" }
    Copy-Item -Force $jar $dest
    Write-Host "Copiado $dest" -ForegroundColor Green
}

if (-not $running -or -not $running.Java) {
    Copy-Jar
    Write-Host 'El Survival está apagado: cargará el jar nuevo al encenderlo.'
} elseif ($NoRestart) {
    Write-Warning 'El Survival está encendido y pediste -NoRestart: no se copió el jar.'
} else {
    # Copiar con el servidor encendido rompe el jar abierto: restart.ps1 lo apaga, copia y enciende.
    & (Join-Path $PSScriptRoot 'restart.ps1') -Service survival -CopyJar $jar
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
