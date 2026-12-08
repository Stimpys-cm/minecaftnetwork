<#
.SYNOPSIS
  Descarga e instala la network (Velocity + Lobby + Survival + SkyWars) en la carpeta runtime\.

.DESCRIPTION
  - Descarga Velocity y Paper (última build estable) desde la API oficial de PaperMC.
  - Descarga Geyser y Floodgate desde la API oficial de GeyserMC.
  - Descarga los plugins de Modrinth compatibles con la versión de Minecraft elegida.
  - Genera el secreto de reenvío de Velocity y lo pone en cada servidor Paper.
  - Copia las plantillas de configuración (solo la primera vez, o siempre con -Force).

  Se puede ejecutar de nuevo cuando quieras para actualizar jars y plugins.

.PARAMETER Force
  Vuelve a copiar las plantillas aunque ya existan (sobrescribe tus cambios en esos archivos).
#>
param(
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest es mucho más rápido sin barra de progreso
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root      = Split-Path -Parent $PSScriptRoot
$Runtime   = Join-Path $Root 'runtime'
$Templates = Join-Path $Root 'templates'
$Config    = Get-Content (Join-Path $Root 'network.config.json') -Raw | ConvertFrom-Json
$McVersion = $Config.minecraftVersion
$UserAgent = 'MinecaftNetworkSetup/1.0 (https://github.com/Stimpys-cm/minecaftnetwork)'
$Headers   = @{ 'User-Agent' = $UserAgent }

function Write-Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Write-Ok($msg)   { Write-Host "    OK  $msg" -ForegroundColor Green }
function Write-Warn2($msg){ Write-Host "    !!  $msg" -ForegroundColor Yellow }

function Get-Json($url) {
    Invoke-RestMethod -UseBasicParsing -Uri $url -Headers $Headers
}

function Save-File($url, $dest) {
    $tmp = "$dest.download"
    Invoke-WebRequest -UseBasicParsing -Uri $url -Headers $Headers -OutFile $tmp
    Move-Item -Force $tmp $dest
}

# Borra jars viejos del mismo plugin/proyecto antes de guardar el nuevo.
function Save-Jar($url, $dir, $fileName, $prefix) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $dest = Join-Path $dir $fileName
    if (Test-Path $dest) { Write-Ok "$fileName (ya estaba)"; return }
    Get-ChildItem $dir -Filter "$prefix*.jar" -ErrorAction SilentlyContinue | Remove-Item -Force
    Save-File $url $dest
    Write-Ok $fileName
}

# ---------- PaperMC (Paper y Velocity) ----------
function Get-PaperMcBuild($project, $version) {
    $raw    = Get-Json "https://fill.papermc.io/v3/projects/$project/versions/$version/builds"
    $builds = $raw | Sort-Object id -Descending
    $stable = $builds | Where-Object { $_.channel -eq 'STABLE' } | Select-Object -First 1
    if (-not $stable) {
        Write-Warn2 "$project $version no tiene builds estables; uso la más reciente."
        $stable = $builds | Select-Object -First 1
    }
    $stable.downloads.'server:default'
}

function Get-LatestVelocityVersion {
    $project = Get-Json 'https://fill.papermc.io/v3/projects/velocity'
    # 'versions' agrupa por familia, de la más nueva a la más vieja.
    foreach ($group in $project.versions.PSObject.Properties) {
        foreach ($v in $group.Value) {
            $builds = Get-Json "https://fill.papermc.io/v3/projects/velocity/versions/$v/builds"
            if ($builds | Where-Object { $_.channel -eq 'STABLE' }) { return $v }
        }
    }
    throw 'No se encontró ninguna versión estable de Velocity.'
}

# ---------- GeyserMC (Geyser y Floodgate) ----------
function Install-GeyserProject($project, $platform, $dir) {
    $build = Get-Json "https://download.geysermc.org/v2/projects/$project/versions/latest/builds/latest"
    $name  = "$project-$platform-$($build.version)-b$($build.build).jar"
    $url   = "https://download.geysermc.org/v2/projects/$project/versions/latest/builds/latest/downloads/$platform"
    Save-Jar $url $dir $name "$project-$platform"
}

# ---------- Modrinth ----------
function Install-ModrinthPlugin($slug, $loader, $dir) {
    $loaders = [uri]::EscapeDataString("[`"$loader`"]")
    $url     = "https://api.modrinth.com/v2/project/$slug/version?loaders=$loaders"
    # Los plugins de Paper deben ser compatibles con la versión de Minecraft; los del proxy no dependen de ella.
    if ($loader -eq 'paper') {
        $url += '&game_versions=' + [uri]::EscapeDataString("[`"$McVersion`"]")
    }
    try {
        $versions = Get-Json $url
    } catch {
        Write-Warn2 "No se encontró '$slug' en Modrinth. Revisa el nombre en network.config.json."
        return
    }
    $v = $versions | Where-Object { $_.version_type -eq 'release' } | Select-Object -First 1
    if (-not $v) { $v = $versions | Select-Object -First 1 }
    if (-not $v) {
        Write-Warn2 "'$slug' no tiene versión para $loader (Minecraft $McVersion). Se omite."
        return
    }
    $file = $v.files | Where-Object { $_.primary } | Select-Object -First 1
    if (-not $file) { $file = $v.files | Select-Object -First 1 }
    Save-Jar $file.url $dir "modrinth-$slug-$($file.filename)" "modrinth-$slug-"
}

function Copy-Template($src, $dest) {
    if ((Test-Path $dest) -and -not $Force) { return }
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    Copy-Item -Force $src $dest
    Write-Ok "Plantilla: $(Resolve-Path -Relative $dest)"
}

# ================================================================
Write-Step 'Revisando Java'
if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    throw 'No se encontró Java. Instala Java 25 (Eclipse Temurin) desde https://adoptium.net y vuelve a correr este script.'
}
$ErrorActionPreference = 'Continue'
$javaOut = (& java -version 2>&1 | Out-String)
$ErrorActionPreference = 'Stop'
Write-Ok ($javaOut -split "`n")[0].Trim()

New-Item -ItemType Directory -Force -Path $Runtime | Out-Null
Push-Location $Root
try {
    # ---------- EULA ----------
    $eulaFile = Join-Path $Runtime 'eula-accepted.txt'
    if (-not (Test-Path $eulaFile)) {
        Write-Step 'EULA de Minecraft'
        Write-Host '    Para correr servidores debes aceptar el EULA de Mojang: https://aka.ms/MinecraftEULA'
        $answer = Read-Host '    ¿Aceptas el EULA? (s/n)'
        if ($answer -notmatch '^[sSyY]') { throw 'Sin aceptar el EULA no se pueden iniciar los servidores.' }
        Set-Content $eulaFile (Get-Date -Format o)
    }

    # ---------- Secreto de reenvío ----------
    Write-Step 'Secreto de reenvío de Velocity'
    $proxyDir   = Join-Path $Runtime 'proxy'
    New-Item -ItemType Directory -Force -Path $proxyDir | Out-Null
    $secretFile = Join-Path $proxyDir 'forwarding.secret'
    if (-not (Test-Path $secretFile)) {
        $bytes = New-Object byte[] 24
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $secret = ([Convert]::ToBase64String($bytes)) -replace '[+/=]', ''
        [IO.File]::WriteAllText($secretFile, $secret)
        Write-Ok 'Secreto nuevo generado'
    } else {
        Write-Ok 'Secreto existente'
    }
    $secret = (Get-Content $secretFile -Raw).Trim()

    # ---------- Proxy ----------
    Write-Step 'Proxy (Velocity)'
    $velocityVersion = Get-LatestVelocityVersion
    $dl = Get-PaperMcBuild 'velocity' $velocityVersion
    Save-Jar $dl.url $proxyDir $dl.name 'velocity-'
    $velName = $dl.name
    Copy-Item -Force (Join-Path $proxyDir $velName) (Join-Path $proxyDir 'server.jar')
    Write-Ok "Velocity $velocityVersion ($velName)"

    Copy-Template (Join-Path $Templates 'proxy\velocity.toml') (Join-Path $proxyDir 'velocity.toml')
    $proxyPlugins = Join-Path $proxyDir 'plugins'
    foreach ($p in $Config.proxy.plugins.geyser)   { Install-GeyserProject $p 'velocity' $proxyPlugins }
    foreach ($p in $Config.proxy.plugins.modrinth) { Install-ModrinthPlugin $p 'velocity' $proxyPlugins }

    # ---------- Servidores Paper ----------
    $paper = Get-PaperMcBuild 'paper' $McVersion
    foreach ($entry in $Config.servers.PSObject.Properties) {
        $name = $entry.Name
        $srv  = $entry.Value
        Write-Step "Servidor $name (Paper $McVersion)"
        $dir = Join-Path $Runtime $name
        New-Item -ItemType Directory -Force -Path $dir | Out-Null

        Save-Jar $paper.url $dir $paper.name 'paper-'
        Copy-Item -Force (Join-Path $dir $paper.name) (Join-Path $dir 'server.jar')

        Set-Content (Join-Path $dir 'eula.txt') 'eula=true'
        Copy-Template (Join-Path $Templates "$name\server.properties") (Join-Path $dir 'server.properties')

        # Primera vez: Paper genera sus archivos de configuración y se cierra.
        $paperGlobal = Join-Path $dir 'config\paper-global.yml'
        if (-not (Test-Path $paperGlobal)) {
            Write-Host '    Generando configuración inicial de Paper (tarda un poco la primera vez)...'
            Push-Location $dir
            try { & java -jar server.jar --initSettings --nogui | Out-Null } finally { Pop-Location }
        }
        if (-not (Test-Path $paperGlobal)) { throw "Paper no generó $paperGlobal. Revisa la versión de Java." }

        # Activa el reenvío de Velocity con el secreto compartido.
        $yml = Get-Content $paperGlobal -Raw
        $yml = [regex]::Replace($yml, '(?ms)(^\s*velocity:\s*\r?\n\s*enabled:\s*)\S+', '${1}true')
        $yml = [regex]::Replace($yml, '(?ms)(^\s*velocity:.*?^\s*online-mode:\s*)\S+', '${1}true')
        $yml = [regex]::Replace($yml, "(?ms)(^\s*velocity:.*?^\s*secret:\s*)\S*", "`${1}'$secret'")
        [IO.File]::WriteAllText($paperGlobal, $yml)
        Write-Ok 'Reenvío de Velocity activado'

        $pluginDir = Join-Path $dir 'plugins'
        foreach ($p in $srv.plugins.modrinth) { Install-ModrinthPlugin $p 'paper' $pluginDir }
    }

    Write-Step 'Listo'
    Write-Host '    Ahora ejecuta scripts\start-all.bat para encender la network.' -ForegroundColor Green
}
finally {
    Pop-Location
}
