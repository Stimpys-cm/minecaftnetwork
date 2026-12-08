<#
.SYNOPSIS
  Descarga e instala la network (Velocity + Lobby + Survival + SkyWars) en la carpeta runtime\.

.DESCRIPTION
  - Descarga Velocity y Paper (última build estable) desde la API oficial de PaperMC.
  - Descarga Geyser y Floodgate desde la API oficial de GeyserMC.
  - Descarga los plugins de Modrinth compatibles con la versión de Minecraft elegida.
  - Genera el secreto de reenvío de Velocity y lo pone en cada servidor Paper.
  - Instala MariaDB portátil (base de datos compartida para LuckPerms).
  - Compila los plugins propios (NetworkCore) con Gradle.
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
    $h = $Headers
    if ($url -like 'https://api.github.com/*') { $h = $Headers + @{ 'Accept' = 'application/vnd.github+json' } }
    Invoke-RestMethod -UseBasicParsing -Uri $url -Headers $h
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

# ---------- GitHub releases ----------
function Install-GitHubRelease($repo, $dir) {
    $release = Get-Json "https://api.github.com/repos/$repo/releases/latest"
    $asset = $release.assets | Where-Object { $_.name -like '*.jar' -and $_.name -notmatch 'sources|javadoc' } | Select-Object -First 1
    if (-not $asset) { Write-Warn2 "No se encontró un .jar en la última versión de $repo."; return }
    $prefix = 'github-' + ($repo -replace '[/\\]', '-') + '-'
    Save-Jar $asset.browser_download_url $dir "$prefix$($asset.name)" $prefix
}

function Copy-Template($src, $dest, [hashtable]$Replace = @{}) {
    if ((Test-Path $dest) -and -not $Force) { return }
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    $text = [IO.File]::ReadAllText($src)
    foreach ($k in $Replace.Keys) { $text = $text.Replace($k, [string]$Replace[$k]) }
    [IO.File]::WriteAllText($dest, $text, (New-Object Text.UTF8Encoding($false)))
    Write-Ok "Plantilla: $dest"
}

function New-Secret([int]$length = 24) {
    $bytes = New-Object byte[] ($length * 2)
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $s = ([Convert]::ToBase64String($bytes)) -replace '[+/=]', ''
    $s.Substring(0, [Math]::Min($length, $s.Length))
}

function Test-Port([int]$port) {
    $client = New-Object Net.Sockets.TcpClient
    try { $client.Connect('127.0.0.1', $port); return $true } catch { return $false } finally { $client.Close() }
}

# ---------- MariaDB portátil ----------
function Install-MariaDB($secrets) {
    $dbDir   = Join-Path $Runtime 'mariadb'
    $appDir  = Join-Path $dbDir 'app'
    $dataDir = Join-Path $dbDir 'data'
    $port    = [int]$Config.database.port
    New-Item -ItemType Directory -Force -Path $dbDir | Out-Null

    if (-not (Test-Path (Join-Path $appDir 'bin\mariadbd.exe'))) {
        $series = $Config.database.mariadbSeries
        $latest = Get-Json "https://downloads.mariadb.org/rest-api/mariadb/$series/latest/"
        $files = foreach ($rel in $latest.releases.PSObject.Properties) { $rel.Value.files }
        $zip = $files | Where-Object { $_.file_name -like '*winx64.zip' -and $_.file_name -notlike '*debugsymbols*' } | Select-Object -First 1
        if (-not $zip) { throw "No se encontró el ZIP de MariaDB $series para Windows." }
        Write-Host "    Descargando $($zip.file_name) (unos 80 MB)..."
        $zipPath = Join-Path $dbDir $zip.file_name
        Save-File $zip.file_download_url $zipPath
        $extract = Join-Path $dbDir 'extract'
        if (Test-Path $extract) { Remove-Item -Recurse -Force $extract }
        Expand-Archive -Path $zipPath -DestinationPath $extract
        $inner = Get-ChildItem $extract -Directory | Select-Object -First 1
        if (Test-Path $appDir) { Remove-Item -Recurse -Force $appDir }
        Move-Item $inner.FullName $appDir
        Remove-Item -Recurse -Force $extract
        Remove-Item -Force $zipPath
        Write-Ok "MariaDB instalado en runtime\mariadb\app"
    } else {
        Write-Ok 'MariaDB ya estaba instalado'
    }

    $bin = Join-Path $appDir 'bin'
    if (-not (Test-Path $dataDir)) {
        Write-Host '    Creando la base de datos...'
        & (Join-Path $bin 'mariadb-install-db.exe') "--datadir=$dataDir" "--password=$($secrets.dbRootPassword)" "--port=$port" | Out-Null
        if (-not (Test-Path $dataDir)) { throw 'mariadb-install-db no pudo crear la carpeta de datos.' }
    }

    # Arranca MariaDB un momento para crear la base de datos y el usuario de la network.
    $startedHere = $false
    if (-not (Test-Port $port)) {
        $proc = Start-Process -FilePath (Join-Path $bin 'mariadbd.exe') -ArgumentList "--datadir=`"$dataDir`"", "--port=$port", '--bind-address=127.0.0.1' -WindowStyle Hidden -PassThru
        $startedHere = $true
        for ($i = 0; $i -lt 60 -and -not (Test-Port $port); $i++) { Start-Sleep -Milliseconds 500 }
        if (-not (Test-Port $port)) { throw "MariaDB no arrancó en el puerto $port. ¿Hay otro MySQL/MariaDB usando ese puerto?" }
    }
    $sql = "CREATE DATABASE IF NOT EXISTS minecaft_network CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; " +
           "CREATE USER IF NOT EXISTS 'mcn'@'localhost' IDENTIFIED BY '$($secrets.dbPassword)'; " +
           "CREATE USER IF NOT EXISTS 'mcn'@'127.0.0.1' IDENTIFIED BY '$($secrets.dbPassword)'; " +
           "ALTER USER 'mcn'@'localhost' IDENTIFIED BY '$($secrets.dbPassword)'; " +
           "ALTER USER 'mcn'@'127.0.0.1' IDENTIFIED BY '$($secrets.dbPassword)'; " +
           "GRANT ALL PRIVILEGES ON minecaft_network.* TO 'mcn'@'localhost'; " +
           "GRANT ALL PRIVILEGES ON minecaft_network.* TO 'mcn'@'127.0.0.1'; FLUSH PRIVILEGES;"
    & (Join-Path $bin 'mariadb.exe') -h 127.0.0.1 "--port=$port" -u root "--password=$($secrets.dbRootPassword)" -e $sql
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo crear la base de datos minecaft_network.' }
    Write-Ok 'Base de datos minecaft_network lista (usuario mcn)'
    if ($startedHere) {
        & (Join-Path $bin 'mariadb-admin.exe') -h 127.0.0.1 "--port=$port" -u root "--password=$($secrets.dbRootPassword)" shutdown | Out-Null
    }
}

# ---------- Plugins propios ----------
function Build-OwnPlugins {
    $pluginsSrc = Join-Path $Root 'plugins'
    Push-Location $pluginsSrc
    try {
        $ErrorActionPreference = 'Continue'
        & .\gradlew.bat build --no-daemon -q
        $code = $LASTEXITCODE
        $ErrorActionPreference = 'Stop'
        if ($code -ne 0) { throw 'No se pudieron compilar los plugins propios (plugins\). Revisa el error de arriba.' }
    } finally { Pop-Location }
    Write-Ok 'NetworkCore compilado'
    @{
        velocity = Join-Path $pluginsSrc 'networkcore-velocity\build\libs\NetworkCore-Velocity.jar'
        paper    = Join-Path $pluginsSrc 'networkcore-paper\build\libs\NetworkCore-Paper.jar'
    }
}

# ================================================================
Write-Step 'Revisando Java'
if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    throw 'No se encontró Java. Instala Java 25 (Eclipse Temurin JDK) desde https://adoptium.net y vuelve a correr este script.'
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

    # ---------- Secretos (no se suben a GitHub) ----------
    Write-Step 'Secretos'
    $secretsFile = Join-Path $Runtime 'secrets.json'
    if (Test-Path $secretsFile) {
        $secrets = Get-Content $secretsFile -Raw | ConvertFrom-Json
        Write-Ok 'Secretos existentes'
    } else {
        $secrets = [pscustomobject]@{ dbRootPassword = (New-Secret 24); dbPassword = (New-Secret 24) }
        $secrets | ConvertTo-Json | Set-Content $secretsFile
        Write-Ok 'Secretos nuevos en runtime\secrets.json'
    }
    $proxyDir   = Join-Path $Runtime 'proxy'
    New-Item -ItemType Directory -Force -Path $proxyDir | Out-Null
    $secretFile = Join-Path $proxyDir 'forwarding.secret'
    if (-not (Test-Path $secretFile)) {
        [IO.File]::WriteAllText($secretFile, (New-Secret 32))
        Write-Ok 'Secreto de reenvío de Velocity generado'
    }
    $secret = (Get-Content $secretFile -Raw).Trim()

    # ---------- Base de datos ----------
    Write-Step 'Base de datos (MariaDB)'
    Install-MariaDB $secrets
    $lpReplace = @{ '__DB_PORT__' = $Config.database.port; '__DB_PASSWORD__' = $secrets.dbPassword }

    # ---------- Plugins propios ----------
    Write-Step 'Compilando plugins propios (NetworkCore)'
    $own = Build-OwnPlugins

    # ---------- Proxy ----------
    Write-Step 'Proxy (Velocity)'
    $velocityVersion = Get-LatestVelocityVersion
    $dl = Get-PaperMcBuild 'velocity' $velocityVersion
    Save-Jar $dl.url $proxyDir $dl.name 'velocity-'
    Copy-Item -Force (Join-Path $proxyDir $dl.name) (Join-Path $proxyDir 'server.jar')
    Write-Ok "Velocity $velocityVersion ($($dl.name))"

    Copy-Template (Join-Path $Templates 'proxy\velocity.toml') (Join-Path $proxyDir 'velocity.toml')
    Copy-Template (Join-Path $Templates 'shared\luckperms.yml') (Join-Path $proxyDir 'plugins\luckperms\config.yml') ($lpReplace + @{ '__SERVER__' = 'proxy' })
    Copy-Template (Join-Path $Templates 'proxy\tab\config.yml') (Join-Path $proxyDir 'plugins\tab\config.yml')
    Copy-Template (Join-Path $Templates 'proxy\tab\groups.yml') (Join-Path $proxyDir 'plugins\tab\groups.yml')
    $proxyPlugins = Join-Path $proxyDir 'plugins'
    foreach ($p in $Config.proxy.plugins.geyser)   { Install-GeyserProject $p 'velocity' $proxyPlugins }
    foreach ($p in $Config.proxy.plugins.modrinth) { Install-ModrinthPlugin $p 'velocity' $proxyPlugins }
    foreach ($p in $Config.proxy.plugins.github)   { Install-GitHubRelease $p $proxyPlugins }
    Copy-Item -Force $own.velocity (Join-Path $proxyPlugins 'NetworkCore-Velocity.jar')
    Write-Ok 'NetworkCore-Velocity.jar'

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
        Copy-Template (Join-Path $Templates 'shared\luckperms.yml') (Join-Path $dir 'plugins\LuckPerms\config.yml') ($lpReplace + @{ '__SERVER__' = $name })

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

        # Sin OP: la administración se hace con rangos de LuckPerms.
        Set-Content (Join-Path $dir 'ops.json') '[]'

        $pluginDir = Join-Path $dir 'plugins'
        foreach ($p in $srv.plugins.modrinth) { Install-ModrinthPlugin $p 'paper' $pluginDir }
        Copy-Item -Force $own.paper (Join-Path $pluginDir 'NetworkCore-Paper.jar')
        Write-Ok 'NetworkCore-Paper.jar'
    }

    Write-Step 'Listo'
    Write-Host '    1. Ejecuta scripts\start-all.bat para encender la network.' -ForegroundColor Green
    Write-Host '    2. La primera vez, en la ventana MCN-proxy escribe:  networkcore setupranks' -ForegroundColor Green
    Write-Host '    3. Date OWNER:  lpv user TuNombre parent set owner' -ForegroundColor Green
}
finally {
    Pop-Location
}
