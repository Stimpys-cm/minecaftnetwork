<#
.SYNOPSIS
  Instala la network (MariaDB + Velocity + Lobby + Survival + SkyWars) en la carpeta runtime\.

.DESCRIPTION
  Las versiones exactas de Velocity, Paper y cada plugin están fijadas en versions.lock.json
  (con su hash). El instalador SOLO usa esas versiones, así una actualización externa no rompe la network.

  - Si versions.lock.json no existe, se resuelve una vez y se guarda.
  - Para actualizar a propósito: setup.bat -UpdateVersions (después hay que volver a probar).
  - Con -ResolveOnly solo se calcula versions.lock.json, sin instalar nada.

.PARAMETER Force
  Vuelve a copiar las plantillas aunque ya existan (sobrescribe tus cambios en esos archivos).
#>
param(
    [switch]$Force,
    [switch]$UpdateVersions,
    [switch]$ResolveOnly
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest es mucho más rápido sin barra de progreso
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root      = Split-Path -Parent $PSScriptRoot
$Runtime   = Join-Path $Root 'runtime'
$Templates = Join-Path $Root 'templates'
$Config    = Get-Content (Join-Path $Root 'network.config.json') -Raw | ConvertFrom-Json
$LockFile  = Join-Path $Root 'versions.lock.json'
$McVersion = $Config.minecraftVersion
$UserAgent = 'MinecaftNetworkSetup/1.1 (https://github.com/Stimpys-cm/minecaftnetwork)'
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

# ================================================================ versions.lock.json
$Lock = @{}
if ((Test-Path $LockFile) -and -not $UpdateVersions) {
    $raw = Get-Content $LockFile -Raw | ConvertFrom-Json
    foreach ($p in $raw.artifacts.PSObject.Properties) { $Lock[$p.Name] = $p.Value }
    if ($raw.minecraftVersion -ne $McVersion) {
        throw "versions.lock.json es para Minecraft $($raw.minecraftVersion) pero network.config.json pide $McVersion. Usa -UpdateVersions."
    }
}
$LockChanged = $false

# Devuelve el artefacto fijado; si no existe (o -UpdateVersions), lo resuelve y lo agrega al lock.
function Get-Pinned($key, [scriptblock]$resolver) {
    if ($Lock.ContainsKey($key)) { return $Lock[$key] }
    $entry = & $resolver
    if ($null -eq $entry) { return $null }
    $Lock[$key] = $entry
    $script:LockChanged = $true
    Write-Ok "Versión fijada: $key = $($entry.version)"
    return $entry
}

function Save-Lock {
    $ordered = [ordered]@{}
    foreach ($k in ($Lock.Keys | Sort-Object)) { $ordered[$k] = $Lock[$k] }
    $doc = [ordered]@{
        minecraftVersion = $McVersion
        generated        = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
        note             = 'Versiones exactas probadas. No editar a mano; usar setup.bat -UpdateVersions.'
        artifacts        = $ordered
    }
    $json = $doc | ConvertTo-Json -Depth 6
    [IO.File]::WriteAllText($LockFile, $json + "`n", (New-Object Text.UTF8Encoding($false)))
    Write-Ok 'versions.lock.json guardado'
}

# ---------- Resolución (solo cuando falta en el lock) ----------
function Resolve-PaperMc($project, $version) {
    $raw    = Get-Json "https://fill.papermc.io/v3/projects/$project/versions/$version/builds"
    $builds = $raw | Sort-Object id -Descending
    $build  = $builds | Where-Object { $_.channel -eq 'STABLE' } | Select-Object -First 1
    if (-not $build) { throw "$project $version no tiene builds estables." }
    $dl = $build.downloads.'server:default'
    [pscustomobject]@{ version = "$version-$($build.id)"; file = $dl.name; url = $dl.url; sha256 = $dl.checksums.sha256 }
}

function Resolve-VelocityVersion {
    if ($Config.velocityVersion -and $Config.velocityVersion -ne 'auto') { return $Config.velocityVersion }
    $project = Get-Json 'https://fill.papermc.io/v3/projects/velocity'
    $all = foreach ($group in $project.versions.PSObject.Properties) { $group.Value }
    foreach ($v in $all) {
        $builds = Get-Json "https://fill.papermc.io/v3/projects/velocity/versions/$v/builds"
        if ($builds | Where-Object { $_.channel -eq 'STABLE' }) { return $v }
    }
    throw 'No se encontró ninguna versión estable de Velocity.'
}

function Resolve-Geyser($project, $platform) {
    $b = Get-Json "https://download.geysermc.org/v2/projects/$project/versions/latest/builds/latest"
    $d = $b.downloads.$platform
    if (-not $d) { throw "GeyserMC no tiene descarga '$platform' para $project." }
    [pscustomobject]@{
        version = "$($b.version)-b$($b.build)"
        file    = $d.name
        url     = "https://download.geysermc.org/v2/projects/$project/versions/$($b.version)/builds/$($b.build)/downloads/$platform"
        sha256  = $d.sha256
    }
}

function Resolve-Modrinth($slug, $loader) {
    $url = "https://api.modrinth.com/v2/project/$slug/version?loaders=" + [uri]::EscapeDataString("[`"$loader`"]")
    if ($loader -eq 'paper') { $url += '&game_versions=' + [uri]::EscapeDataString("[`"$McVersion`"]") }
    $versions = Get-Json $url
    $v = $versions | Where-Object { $_.version_type -eq 'release' } | Select-Object -First 1
    if (-not $v) { $v = $versions | Select-Object -First 1 }
    if (-not $v) { Write-Warn2 "'$slug' no tiene versión para $loader (Minecraft $McVersion)."; return $null }
    $file = $v.files | Where-Object { $_.primary } | Select-Object -First 1
    if (-not $file) { $file = $v.files | Select-Object -First 1 }
    [pscustomobject]@{ version = $v.version_number; file = $file.filename; url = $file.url; sha512 = $file.hashes.sha512 }
}

function Resolve-GitHub($repo) {
    $r = Get-Json "https://api.github.com/repos/$repo/releases/latest"
    $a = $r.assets | Where-Object { $_.name -like '*.jar' -and $_.name -notmatch 'sources|javadoc' } | Select-Object -First 1
    if (-not $a) { Write-Warn2 "No hay .jar en la última versión de $repo."; return $null }
    $sha = $null
    if ($a.digest -and $a.digest -like 'sha256:*') { $sha = $a.digest.Substring(7) }
    [pscustomobject]@{ version = $r.tag_name; file = $a.name; url = $a.browser_download_url; sha256 = $sha }
}

# ---------- Descarga con verificación ----------
function Test-Hash($path, $entry) {
    if ($entry.sha256) { return (Get-FileHash $path -Algorithm SHA256).Hash -eq $entry.sha256.ToUpper() }
    if ($entry.sha512) { return (Get-FileHash $path -Algorithm SHA512).Hash -eq $entry.sha512.ToUpper() }
    return $true
}

# Guarda el jar como "<id>__<archivo>.jar" y borra otras versiones del mismo id.
function Install-Pinned($entry, $dir, $id) {
    if ($null -eq $entry) { return $null }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $name = "$id`__$($entry.file)"
    $dest = Join-Path $dir $name
    if ((Test-Path $dest) -and (Test-Hash $dest $entry)) { Write-Ok "$name"; return $name }
    Get-ChildItem $dir -Filter "$id`__*.jar" -ErrorAction SilentlyContinue | Remove-Item -Force
    Save-File $entry.url $dest
    if (-not (Test-Hash $dest $entry)) {
        Remove-Item -Force $dest
        throw "El hash de $($entry.file) no coincide. Descarga corrupta o alterada; no se instala."
    }
    Write-Ok "$name (descargado y verificado)"
    return $name
}

# Quita jars administrados que ya no están en la configuración (por ejemplo ViaVersion del proxy)
# y los nombres viejos de instalaciones anteriores.
function Remove-UnmanagedJars($dir, $keep) {
    if (-not (Test-Path $dir)) { return }
    foreach ($jar in Get-ChildItem $dir -Filter '*.jar') {
        $managed = $jar.Name -like '*__*' -or $jar.Name -like 'modrinth-*' -or $jar.Name -like 'github-*' `
            -or $jar.Name -like 'geyser-velocity-*' -or $jar.Name -like 'floodgate-velocity-*'
        if ($managed -and ($keep -notcontains $jar.Name)) {
            Remove-Item -Force $jar.FullName
            Write-Ok "Quitado: $($jar.Name)"
        }
    }
}

function Install-PluginSet($plugins, $loader, $geyserPlatform, $dir) {
    $kept = @()
    foreach ($slug in $plugins.modrinth) {
        $e = Get-Pinned "modrinth/$loader/$slug" { Resolve-Modrinth $slug $loader }
        if (-not $ResolveOnly) { $kept += Install-Pinned $e $dir "modrinth-$slug" }
    }
    foreach ($p in $plugins.geyser) {
        $e = Get-Pinned "geysermc/$geyserPlatform/$p" { Resolve-Geyser $p $geyserPlatform }
        if (-not $ResolveOnly) { $kept += Install-Pinned $e $dir "geysermc-$p" }
    }
    foreach ($repo in $plugins.github) {
        $e = Get-Pinned "github/$repo" { Resolve-GitHub $repo }
        $id = 'github-' + ($repo -replace '[/\\]', '-')
        if (-not $ResolveOnly) { $kept += Install-Pinned $e $dir $id }
    }
    return $kept
}

function Copy-Template($src, $dest, [hashtable]$Replace = @{}) {
    if ((Test-Path $dest) -and -not $Force) { return }
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    $text = [IO.File]::ReadAllText($src)
    foreach ($k in $Replace.Keys) { $text = $text.Replace($k, [string]$Replace[$k]) }
    [IO.File]::WriteAllText($dest, $text, (New-Object Text.UTF8Encoding($false)))
    Write-Ok "Plantilla: $dest"
}

# Como Copy-Template, pero reemplaza la copia si no tiene la marca de versión (guarda la anterior en .bak).
function Update-Template($src, $dest, [string]$marker) {
    if ((Test-Path $dest) -and -not $Force) {
        if ([IO.File]::ReadAllText($dest).Contains($marker)) { return }
        $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
        Copy-Item $dest "$dest.bak-$stamp"
        Write-Ok "Copia de seguridad: $dest.bak-$stamp"
    }
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    Copy-Item $src $dest -Force
    Write-Ok "Plantilla actualizada: $dest"
}

# Cambia el valor de una clave YAML que aparece una sola vez en el archivo (por su nombre, a cualquier nivel).
# Si el archivo no existe, no hace nada: el plugin lo crea al primer arranque y se ajusta en el siguiente setup.
function Set-YamlLeaf($file, [string]$key, [string]$value) {
    if (-not (Test-Path $file)) { return $false }
    $text = [IO.File]::ReadAllText($file)
    $pattern = '(?m)^(\s*' + [regex]::Escape($key) + ':[ \t]*)[^\r\n]*'
    if ([regex]::Matches($text, $pattern).Count -ne 1) { Write-Warn2 "No se pudo ajustar $key en $file"; return $false }
    $new = [regex]::Replace($text, $pattern, '${1}' + $value)
    if ($new -ne $text) { [IO.File]::WriteAllText($file, $new, (New-Object Text.UTF8Encoding($false))) }
    return $true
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

# ---------- Node.js portátil (para el bot de pruebas) ----------
function Resolve-Node {
    $idx = Get-Json 'https://nodejs.org/dist/index.json'
    $v = $idx | Where-Object { $_.lts -and $_.version -like "v$($Config.bot.node.Split('.')[0]).*" } | Select-Object -First 1
    if (-not $v) { throw 'No se encontró Node.js LTS.' }
    $file = "node-$($v.version)-win-x64.zip"
    $sums = (Invoke-WebRequest -UseBasicParsing -Uri "https://nodejs.org/dist/$($v.version)/SHASUMS256.txt" -Headers $Headers).Content
    $line = ($sums -split "`n") | Where-Object { $_ -like "*  $file" } | Select-Object -First 1
    [pscustomobject]@{ version = $v.version.TrimStart('v'); file = $file; url = "https://nodejs.org/dist/$($v.version)/$file"; sha256 = ($line -split '\s+')[0] }
}

function Install-Node {
    $entry = Get-Pinned 'nodejs/win-x64' { Resolve-Node }
    $nodeDir = Join-Path $Runtime 'node'
    $marker = Join-Path $nodeDir "VERSION-$($entry.version)"
    if (-not (Test-Path $marker)) {
        New-Item -ItemType Directory -Force -Path $Runtime | Out-Null
        $zip = Join-Path $Runtime $entry.file
        Write-Host "    Descargando Node.js $($entry.version) (unos 35 MB)..."
        Save-File $entry.url $zip
        if (-not (Test-Hash $zip $entry)) { Remove-Item -Force $zip; throw 'El hash de Node.js no coincide; no se instala.' }
        $extract = Join-Path $Runtime 'node-extract'
        if (Test-Path $extract) { Remove-Item -Recurse -Force $extract }
        Expand-Archive -Path $zip -DestinationPath $extract
        if (Test-Path $nodeDir) { Remove-Item -Recurse -Force $nodeDir }
        Move-Item (Get-ChildItem $extract -Directory | Select-Object -First 1).FullName $nodeDir
        Remove-Item -Recurse -Force $extract
        Remove-Item -Force $zip
        Set-Content $marker $entry.version
    }
    Write-Ok "Node.js $($entry.version) (runtime\node)"
    $env:Path = "$nodeDir;$env:Path"
    foreach ($sub in @('tools\bot')) {
        Push-Location (Join-Path $Root $sub)
        try {
            $ErrorActionPreference = 'Continue'
            & (Join-Path $nodeDir 'npm.cmd') ci --no-audit --no-fund --loglevel=error
            $code = $LASTEXITCODE
            $ErrorActionPreference = 'Stop'
            if ($code -ne 0) { throw "npm ci falló en $sub." }
        } finally { Pop-Location }
    }
    Write-Ok 'Dependencias del bot instaladas (versiones fijadas en package-lock.json)'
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
    Write-Ok 'NetworkCore, NetworkLobby y NetworkSurvival compilados'
    @{
        velocity = Join-Path $pluginsSrc 'networkcore-velocity\build\libs\NetworkCore-Velocity.jar'
        paper    = Join-Path $pluginsSrc 'networkcore-paper\build\libs\NetworkCore-Paper.jar'
        lobby    = Join-Path $pluginsSrc 'networklobby\build\libs\NetworkLobby.jar'
        survival = Join-Path $pluginsSrc 'networksurvival\build\libs\NetworkSurvival.jar'
    }
}

# ================================================================ Solo resolver versiones
if ($ResolveOnly) {
    Write-Step "Resolviendo versiones para Minecraft $McVersion"
    $null = Get-Pinned 'velocity' { Resolve-PaperMc 'velocity' (Resolve-VelocityVersion) }
    $null = Get-Pinned 'paper' { Resolve-PaperMc 'paper' $McVersion }
    $null = Install-PluginSet $Config.proxy.plugins 'velocity' 'velocity' $null
    foreach ($entry in $Config.servers.PSObject.Properties) {
        $null = Install-PluginSet $entry.Value.plugins 'paper' 'spigot' $null
    }
    Save-Lock
    return
}

# ================================================================ Instalación
Write-Step 'Revisando Java'
if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    throw 'No se encontró Java. Instala Java 25 (Eclipse Temurin JDK) desde https://adoptium.net y vuelve a correr este script.'
}
$ErrorActionPreference = 'Continue'
$javaOut = (& java -version 2>&1 | Out-String)
$ErrorActionPreference = 'Stop'
Write-Ok ($javaOut -split "`n")[0].Trim()

if ($Root -match 'OneDrive') {
    Write-Warn2 'La network está dentro de OneDrive. OneDrive puede bloquear archivos de mundos y de la base de datos.'
    Write-Warn2 'Recomendado: mover la carpeta fuera de OneDrive o pausar la sincronización mientras juegas.'
}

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
    $dbReplace = @{ '__DB_PORT__' = $Config.database.port; '__DB_PASSWORD__' = $secrets.dbPassword }

    # ---------- Plugins propios ----------
    Write-Step 'Compilando plugins propios (NetworkCore)'
    $own = Build-OwnPlugins

    # ---------- Proxy ----------
    Write-Step 'Proxy (Velocity)'
    $vel = Get-Pinned 'velocity' { Resolve-PaperMc 'velocity' (Resolve-VelocityVersion) }
    $null = Install-Pinned $vel $proxyDir 'velocity'
    Copy-Item -Force (Join-Path $proxyDir "velocity__$($vel.file)") (Join-Path $proxyDir 'server.jar')
    Write-Ok "Velocity $($vel.version)"

    Copy-Template (Join-Path $Templates 'proxy\velocity.toml') (Join-Path $proxyDir 'velocity.toml')
    # Cuentas de NetworkCore (/register, /login, /premium): el proxy deja entrar cuentas no premium y NetworkCore
    # las verifica (los premium siguen pasando por Mojang). Solo se cambia si las cuentas no están apagadas en config.json.
    $velToml = Join-Path $proxyDir 'velocity.toml'
    $ncCfgFile = Join-Path $proxyDir 'plugins\networkcore\config.json'
    $authOn = $true
    if (Test-Path $ncCfgFile) {
        try {
            $ncCfg = Get-Content $ncCfgFile -Raw -Encoding UTF8 | ConvertFrom-Json
            if ($ncCfg.auth -and $ncCfg.auth.enabled -eq $false) { $authOn = $false }
        } catch { Write-Warn2 "No se pudo leer $ncCfgFile; se asume que las cuentas están activas." }
    }
    if ($authOn) {
        $t = [IO.File]::ReadAllText($velToml)
        $t2 = [regex]::Replace($t, '(?m)^online-mode\s*=\s*true', 'online-mode = false')
        $t2 = [regex]::Replace($t2, '(?m)^force-key-authentication\s*=\s*true', 'force-key-authentication = false')
        if ($t2 -ne $t) {
            Copy-Item $velToml "$velToml.bak-$(Get-Date -Format 'yyyyMMdd-HHmmss')"
            [IO.File]::WriteAllText($velToml, $t2, (New-Object Text.UTF8Encoding($false)))
            Write-Ok 'velocity.toml: online-mode = false (las cuentas no premium las verifica NetworkCore con /login)'
        }
    } else {
        Write-Warn2 'Cuentas de NetworkCore apagadas (auth.enabled = false): revisa que velocity.toml tenga online-mode = true.'
    }
    $icon = Join-Path $Root 'branding\server-icon.png'
    if ((Test-Path $icon) -and -not (Test-Path (Join-Path $proxyDir 'server-icon.png'))) {
        Copy-Item $icon (Join-Path $proxyDir 'server-icon.png')
    }
    Copy-Template (Join-Path $Templates 'shared\luckperms.yml') (Join-Path $proxyDir 'plugins\luckperms\config.yml') ($dbReplace + @{ '__SERVER__' = 'proxy' })
    # TAB: tabulador, scoreboard y bossbar. Se actualiza (con copia de seguridad) si la copia no es la versión actual.
    # TAB reescribe config.yml sin comentarios, así que ahí la marca es un texto que solo tiene la versión 3 (tabulador en columnas).
    $tabMarks = @{ 'config.yml' = '%mcn_tps_colored%'; 'groups.yml' = 'mcn-template-version: 2'; 'animations.yml' = 'mcn-template-version: 2' }
    foreach ($f in $tabMarks.Keys) {
        Update-Template (Join-Path $Templates "proxy\tab\$f") (Join-Path $proxyDir "plugins\tab\$f") $tabMarks[$f]
    }
    # Credenciales de MariaDB para la moderación de NetworkCore (se reescribe siempre; JSON sin BOM).
    $ncDir = Join-Path $proxyDir 'plugins\networkcore'
    New-Item -ItemType Directory -Force -Path $ncDir | Out-Null
    $ncDb = [ordered]@{ host = '127.0.0.1'; port = [int]$Config.database.port; database = 'minecaft_network'; user = 'mcn'; password = $secrets.dbPassword }
    [IO.File]::WriteAllText((Join-Path $ncDir 'database.json'), ($ncDb | ConvertTo-Json), (New-Object Text.UTF8Encoding($false)))
    $proxyPlugins = Join-Path $proxyDir 'plugins'
    $kept = Install-PluginSet $Config.proxy.plugins 'velocity' 'velocity' $proxyPlugins
    Remove-UnmanagedJars $proxyPlugins $kept
    Copy-Item -Force $own.velocity (Join-Path $proxyPlugins 'NetworkCore-Velocity.jar')
    Write-Ok 'NetworkCore-Velocity.jar'

    # ---------- Proxy de pruebas (solo local, para el bot) ----------
    if ($Config.testProxy -and $Config.testProxy.enabled) {
        Write-Step 'Proxy de pruebas para el bot (solo 127.0.0.1, sin cuenta)'
        $testDir = Join-Path $Runtime 'proxy-test'
        New-Item -ItemType Directory -Force -Path (Join-Path $testDir 'plugins') | Out-Null
        Copy-Item -Force (Join-Path $proxyDir 'server.jar') (Join-Path $testDir 'server.jar')
        Copy-Item -Force $secretFile (Join-Path $testDir 'forwarding.secret')
        # Se reescribe siempre: este proxy nunca debe escuchar fuera de la PC.
        $toml = [IO.File]::ReadAllText((Join-Path $Templates 'proxy\velocity.toml'))
        $toml = $toml.Replace('bind = "0.0.0.0:25565"', "bind = `"127.0.0.1:$($Config.testProxy.port)`"")
        $toml = $toml.Replace('online-mode = true', 'online-mode = false')
        $toml = $toml.Replace('force-key-authentication = true', 'force-key-authentication = false')
        $toml = [regex]::Replace($toml, '(?m)^motd = .*$', 'motd = "<gray>Botanic Network - proxy de pruebas (solo local)"')
        [IO.File]::WriteAllText((Join-Path $testDir 'velocity.toml'), $toml, (New-Object Text.UTF8Encoding($false)))
        # Solo LuckPerms y NetworkCore (sin Geyser, para no chocar con el puerto de Bedrock).
        Get-ChildItem (Join-Path $testDir 'plugins') -Filter '*.jar' | Remove-Item -Force
        Get-ChildItem $proxyPlugins -Filter 'modrinth-luckperms__*.jar' | Copy-Item -Destination (Join-Path $testDir 'plugins') -Force
        Copy-Item -Force $own.velocity (Join-Path $testDir 'plugins\NetworkCore-Velocity.jar')
        Copy-Template (Join-Path $Templates 'shared\luckperms.yml') (Join-Path $testDir 'plugins\luckperms\config.yml') ($dbReplace + @{ '__SERVER__' = 'proxy' })
        $ncTest = Join-Path $testDir 'plugins\networkcore'
        New-Item -ItemType Directory -Force -Path $ncTest | Out-Null
        Copy-Item -Force (Join-Path $ncDir 'database.json') (Join-Path $ncTest 'database.json')
        # Sin /login en el proxy de pruebas (solo escucha en 127.0.0.1): el bot entra directo.
        $ncTestCfg = Join-Path $ncTest 'config.json'
        $testCfg = [pscustomobject]@{}
        if (Test-Path $ncTestCfg) { $testCfg = Get-Content $ncTestCfg -Raw -Encoding UTF8 | ConvertFrom-Json }
        $testCfg | Add-Member -NotePropertyName auth -NotePropertyValue ([pscustomobject]@{ enabled = $false }) -Force
        [IO.File]::WriteAllText($ncTestCfg, ($testCfg | ConvertTo-Json -Depth 32), (New-Object Text.UTF8Encoding($false)))
        Write-Ok "Proxy de pruebas en 127.0.0.1:$($Config.testProxy.port)"

        Write-Step 'Bot de pruebas (Node.js portátil + Mineflayer)'
        Install-Node
    }

    # ---------- Servidores Paper ----------
    $paper = Get-Pinned 'paper' { Resolve-PaperMc 'paper' $McVersion }
    foreach ($entry in $Config.servers.PSObject.Properties) {
        $name = $entry.Name
        $srv  = $entry.Value
        Write-Step "Servidor $name (Paper $($paper.version))"
        $dir = Join-Path $Runtime $name
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        Get-ChildItem $dir -Filter 'paper-*.jar' -ErrorAction SilentlyContinue | Remove-Item -Force   # nombres viejos
        $null = Install-Pinned $paper $dir 'paper'
        Copy-Item -Force (Join-Path $dir "paper__$($paper.file)") (Join-Path $dir 'server.jar')

        Set-Content (Join-Path $dir 'eula.txt') 'eula=true'
        Copy-Template (Join-Path $Templates "$name\server.properties") (Join-Path $dir 'server.properties')
        Copy-Template (Join-Path $Templates 'shared\luckperms.yml') (Join-Path $dir 'plugins\LuckPerms\config.yml') ($dbReplace + @{ '__SERVER__' = $name })

        # Reenvío de Velocity con el secreto compartido (config\paper-global.yml).
        # Paper no crea este archivo con --initSettings: si no existe, escribimos solo la sección de proxies
        # y Paper completa el resto de opciones con sus valores por defecto al primer arranque.
        $paperGlobal = Join-Path $dir 'config\paper-global.yml'
        if (-not (Test-Path $paperGlobal)) {
            New-Item -ItemType Directory -Force -Path (Split-Path $paperGlobal) | Out-Null
            $yml = "proxies:`n  velocity:`n    enabled: true`n    online-mode: true`n    secret: '$secret'`n"
        } else {
            $yml = Get-Content $paperGlobal -Raw
            $yml = [regex]::Replace($yml, '(?ms)(^\s*velocity:\s*\r?\n\s*enabled:\s*)\S+', '${1}true')
            $yml = [regex]::Replace($yml, '(?ms)(^\s*velocity:.*?^\s*online-mode:\s*)\S+', '${1}true')
            $yml = [regex]::Replace($yml, "(?ms)(^\s*velocity:.*?^\s*secret:\s*)\S*", "`${1}'$secret'")
        }
        [IO.File]::WriteAllText($paperGlobal, $yml, (New-Object Text.UTF8Encoding($false)))
        Write-Ok 'Reenvío de Velocity activado'

        # Sin OP: la administración se hace con rangos de LuckPerms.
        Set-Content (Join-Path $dir 'ops.json') '[]'

        $pluginDir = Join-Path $dir 'plugins'
        $kept = Install-PluginSet $srv.plugins 'paper' 'spigot' $pluginDir
        Remove-UnmanagedJars $pluginDir $kept
        Copy-Item -Force $own.paper (Join-Path $pluginDir 'NetworkCore-Paper.jar')
        Write-Ok 'NetworkCore-Paper.jar'
        if ($name -eq 'lobby') {
            Copy-Item -Force $own.lobby (Join-Path $pluginDir 'NetworkLobby.jar')
            Write-Ok 'NetworkLobby.jar'
        }
        if ($name -eq 'survival') {
            Copy-Item -Force $own.survival (Join-Path $pluginDir 'NetworkSurvival.jar')
            Write-Ok 'NetworkSurvival.jar'
            # Botanic Core: credenciales de MariaDB para el Survival (se reescribe siempre; JSON sin BOM).
            $nsDir = Join-Path $pluginDir 'NetworkSurvival'
            New-Item -ItemType Directory -Force -Path $nsDir | Out-Null
            [IO.File]::WriteAllText((Join-Path $nsDir 'database.json'), ($ncDb | ConvertTo-Json), (New-Object Text.UTF8Encoding($false)))
            Write-Ok 'NetworkSurvival: MariaDB configurada'
            # EssentialsX: casas por rango, dinero, kits, español. Se actualiza (con copia de seguridad) si no es la versión actual.
            # config.yml va en la versión 6 (sin mensaje del día ni avisos de vuelo y correo al entrar; /list sin DEFAULT); kits.yml sigue en la 2.
            foreach ($t in @(@('config.yml', 'mcn-template-version: 6'), @('kits.yml', 'mcn-template-version: 2'))) {
                Update-Template (Join-Path $Templates "survival\essentials\$($t[0])") (Join-Path $pluginDir "Essentials\$($t[0])") $t[1]
            }
            # GriefPrevention reescribe su config al arrancar: si no existe, se crea con lo nuestro y él completa el resto;
            # si existe, solo se cambian estos valores.
            $gp = Join-Path $pluginDir 'GriefPreventionData\config.yml'
            if (-not (Test-Path $gp)) {
                Copy-Template (Join-Path $Templates 'survival\griefprevention.yml') $gp
            } else {
                $null = Set-YamlLeaf $gp 'InitialBlocks' '250'
                # Esta clave vive como "Claim Blocks Accrued Per Hour:" con "Default:" debajo.
                $gpText = [IO.File]::ReadAllText($gp)
                $gpNew = [regex]::Replace($gpText, '(?m)(^\s*Claim Blocks Accrued Per Hour:\s*\r?\n\s*Default:[ \t]*)\d+', '${1}150')
                if ($gpNew -ne $gpText) { [IO.File]::WriteAllText($gp, $gpNew, (New-Object Text.UTF8Encoding($false))) }
                Write-Ok 'GriefPrevention: bloques de terreno ajustados'
            }
            # Mensajes de GriefPrevention en español (tools/estilo/gp_mensajes.py). Una sola vez: GriefPrevention reescribe su
            # messages.yml al arrancar, así que se deja una marca al lado; con copia de seguridad del archivo anterior.
            $gpMsg = Join-Path $pluginDir 'GriefPreventionData\messages.yml'
            $gpMark = "$gpMsg.mcn-estilo-1"
            if (-not (Test-Path $gpMark)) {
                New-Item -ItemType Directory -Force -Path (Split-Path $gpMsg) | Out-Null
                if (Test-Path $gpMsg) { Copy-Item $gpMsg "$gpMsg.bak-estilo" -Force }
                Copy-Item (Join-Path $Templates 'survival\griefprevention-messages.yml') $gpMsg -Force
                [IO.File]::WriteAllText($gpMark, '1')
                Write-Ok 'GriefPrevention: mensajes en español (reiniciar el Survival para que los lea)'
            }
            # CoreProtect en español (tools/estilo/cp_mensajes.py). Una sola vez, con copia del archivo anterior.
            $cpLang = Join-Path $pluginDir 'CoreProtect\language.yml'
            $cpMark = "$cpLang.mcn-estilo-1"
            if (-not (Test-Path $cpMark)) {
                New-Item -ItemType Directory -Force -Path (Split-Path $cpLang) | Out-Null
                if (Test-Path $cpLang) { Copy-Item $cpLang "$cpLang.bak-estilo" -Force }
                Copy-Item (Join-Path $Templates 'survival\coreprotect-language.yml') $cpLang -Force
                [IO.File]::WriteAllText($cpMark, '1')
                Write-Ok 'CoreProtect: mensajes en español'
            }
            # QuickShop-Hikari: sus textos en español (los del propio jar) con los colores de la marca, como override de es_es.
            # Una sola vez y solo si el override está vacío (si ya lo editaste a mano, no se toca).
            $qsJar = Get-ChildItem $pluginDir -Filter '*quickshop-hikari*.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
            $qsOver = Join-Path $pluginDir 'QuickShop-Hikari\overrides\es_es\messages.yml'
            $qsMark = "$qsOver.mcn-estilo-1"
            if ($qsJar -and -not (Test-Path $qsMark)) {
                if ((Test-Path $qsOver) -and (Get-Item $qsOver).Length -gt 0) {
                    Write-Warn2 'QuickShop: overrides\es_es\messages.yml ya tiene texto; no se cambia.'
                } else {
                    Add-Type -AssemblyName System.IO.Compression.FileSystem
                    $zip = [IO.Compression.ZipFile]::OpenRead($qsJar.FullName)
                    try {
                        $entry = $zip.GetEntry('lang/es-ES/messages.yml')
                        if ($entry) {
                            $rd = New-Object IO.StreamReader($entry.Open(), (New-Object Text.UTF8Encoding($false)))
                            $txt = $rd.ReadToEnd(); $rd.Close()
                            $map = [ordered]@{ 'dark_green' = '#2E5E3A'; 'green' = '#4A8B5C'; 'gray' = '#9CB89A'; 'grey' = '#9CB89A'; 'white' = '#F5F0E6'
                                'yellow' = '#F4C430'; 'gold' = '#F4C430'; 'dark_aqua' = '#7EB8D4'; 'aqua' = '#7EB8D4'; 'light_purple' = '#7B5EA7'; 'dark_purple' = '#7B5EA7' }
                            foreach ($k in $map.Keys) {
                                $txt = $txt.Replace("<$k>", "<color:$($map[$k])>").Replace("</$k>", '</color>')
                            }
                            New-Item -ItemType Directory -Force -Path (Split-Path $qsOver) | Out-Null
                            [IO.File]::WriteAllText($qsOver, $txt, (New-Object Text.UTF8Encoding($false)))
                            [IO.File]::WriteAllText($qsMark, '1')
                            Write-Ok 'QuickShop: mensajes con los colores de la marca (/quickshop reload o reiniciar el Survival)'
                        } else { Write-Warn2 'QuickShop: el jar no trae lang/es-ES/messages.yml.' }
                    } finally { $zip.Dispose() }
                }
            }
            # QuickShop-Hikari: todos los jugadores ven es_es (si no, cada uno lo ve en el idioma de su juego). Una sola vez;
            # copia en config.yml.bak-estilo. Si no existe config.yml (primer arranque), se hará en la siguiente ejecución.
            $qsCfg = Join-Path $pluginDir 'QuickShop-Hikari\config.yml'
            $qsLangMark = "$qsCfg.mcn-estilo-1"
            if ((Test-Path $qsCfg) -and -not (Test-Path $qsLangMark)) {
                $qsTxt = [IO.File]::ReadAllText($qsCfg, (New-Object Text.UTF8Encoding($false)))
                $qsNew = [regex]::Replace($qsTxt, '(?m)^game-language:.*$', 'game-language: es_es')
                $qsNew = [regex]::Replace($qsNew, "(?m)^enabled-languages:\s*\r?\n(?:- .*\r?\n)+", "enabled-languages:`n- es_es`n")
                if ($qsNew -ne $qsTxt) {
                    Copy-Item -Force $qsCfg "$qsCfg.bak-estilo"
                    [IO.File]::WriteAllText($qsCfg, $qsNew, (New-Object Text.UTF8Encoding($false)))
                    Write-Ok 'QuickShop: idioma es_es para todos (reiniciar el Survival)'
                }
                [IO.File]::WriteAllText($qsLangMark, '1')
            }
            # EssentialsX: sus mensajes en español (los del propio jar) con los colores y el prefijo de la marca. <primary> y
            # <secondary> ya toman los colores de message-colors (plantilla v6); aquí se cambian los colores fijos que traen
            # algunos mensajes y se pone "[❀ Botanic]" delante de los mensajes de respuesta (no de listas ni de formatos de chat).
            # Versión 3 del estilo: se regenera el archivo si lo generamos nosotros (marcador .mcn-estilo-1, copia .bak-estilo3);
            # si hay un messages_es.properties propio, no se toca.
            $esJar = Get-ChildItem $pluginDir -Filter '*essentialsx*.jar' -ErrorAction SilentlyContinue | Where-Object { $_.Name -notmatch 'spawn|chat|protect|antibuild|geoip|discord|xmpp' } | Select-Object -First 1
            $esOver = Join-Path $pluginDir 'Essentials\messages\messages_es.properties'
            $esMark1 = "$esOver.mcn-estilo-1"
            $esMark2 = "$esOver.mcn-estilo-3"
            if ($esJar -and -not (Test-Path $esMark2)) {
                if ((Test-Path $esOver) -and -not (Test-Path $esMark1)) {
                    Write-Warn2 'EssentialsX: ya hay un messages_es.properties propio; no se cambia.'
                } else {
                    Add-Type -AssemblyName System.IO.Compression.FileSystem
                    $zip = [IO.Compression.ZipFile]::OpenRead($esJar.FullName)
                    try {
                        $entry = $zip.GetEntry('messages_es.properties')
                        if ($entry) {
                            $rd = New-Object IO.StreamReader($entry.Open(), (New-Object Text.UTF8Encoding($false)))
                            $txt = $rd.ReadToEnd(); $rd.Close()
                            $map = [ordered]@{ 'dark_green' = '#2E5E3A'; 'green' = '#4A8B5C'; 'gray' = '#9CB89A'; 'grey' = '#9CB89A'; 'white' = '#F5F0E6'
                                'yellow' = '#F4C430'; 'gold' = '#F4C430'; 'dark_aqua' = '#7EB8D4'; 'aqua' = '#7EB8D4'; 'light_purple' = '#7B5EA7'; 'dark_purple' = '#7B5EA7' }
                            foreach ($k in $map.Keys) {
                                $txt = $txt.Replace("<$k>", "<color:$($map[$k])>").Replace("</$k>", '</color>')
                            }
                            $txt = $txt.Replace('en linea', 'en línea').Replace('=<color:#7B5EA7>ebes especificar', '=<color:#7B5EA7>Debes especificar').Replace('<light_purple>ebes especificar', 'Debes especificar')
                            $pre = '<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Botanic</color>]</dark_gray> '
                            $lines = $txt -split "`r?`n"
                            $outLines = foreach ($ln in $lines) {
                                if ($ln -match '^([A-Za-z0-9_.]+)=(<(?:primary|secondary|dark_red|red|gray|color:#[0-9A-Fa-f]{6})>.*)$') {
                                    $key = $Matches[1]; $val = $Matches[2]
                                    if ($key -notmatch 'Format|Tag|Usage|Description|^whois|^tps$|^warpList$|^mailMessage$|^errorWithMessage$|^errorBefore' -and $val -notmatch '^<[^>]+>\s*-\s' -and -not $val.EndsWith('\')) {
                                        $ln = "$key=$pre$val"
                                    }
                                }
                                $ln
                            }
                            New-Item -ItemType Directory -Force -Path (Split-Path $esOver) | Out-Null
                            if (Test-Path $esOver) { Copy-Item -Force $esOver "$esOver.bak-estilo3" }
                            [IO.File]::WriteAllText($esOver, (($outLines -join "`n") + "`n"), (New-Object Text.UTF8Encoding($false)))
                            [IO.File]::WriteAllText($esMark1, '1')
                            [IO.File]::WriteAllText($esMark2, '3')
                            Write-Ok 'EssentialsX: mensajes con los colores y el prefijo de la marca (reiniciar el Survival)'
                        } else { Write-Warn2 'EssentialsX: el jar no trae messages_es.properties.' }
                    } finally { $zip.Dispose() }
                }
            }
            # Misma estética en los avisos del anticheat (solo el prefijo, solo si el archivo ya existe: Grim lo crea al arrancar).
            $grimMsg = Join-Path $pluginDir 'GrimAC\messages.yml'
            if (Test-Path $grimMsg) {
                if (Set-YamlLeaf $grimMsg 'prefix' '"&8[&a❀ &bGrim&8] &7»"') { Write-Ok 'Grim: prefijo con el estilo de la marca' }
            }
        }
    }

    # Botanic Network: el nombre visible cambió de "Botánica" a "Botanic". Las configuraciones ya instaladas no se
    # reemplazan, así que aquí solo se cambia ese texto (con copia de seguridad .bak-botanic la primera vez).
    # El usuario del bot (BotanicaBot) no lleva tilde y no se toca. También cambia el dominio de ejemplo por el real.
    if (-not $ResolveOnly) {
        Write-Step 'Nombre visible: Botanic Network'
        $brandFiles = @(
            (Join-Path $Runtime 'proxy\velocity.toml'),
            (Join-Path $Runtime 'proxy\plugins\tab\config.yml'),
            (Join-Path $Runtime 'proxy\plugins\tab\groups.yml'),
            (Join-Path $Runtime 'proxy\plugins\tab\animations.yml'),
            (Join-Path $Runtime 'proxy\plugins\networkcore\config.json'),
            (Join-Path $Runtime 'lobby\plugins\NetworkLobby\config.yml'),
            (Join-Path $Runtime 'survival\plugins\NetworkSurvival\config.yml'),
            (Join-Path $Runtime 'survival\plugins\Essentials\config.yml'),
            (Join-Path $Runtime 'survival\plugins\Essentials\kits.yml')
        )
        $renamed = 0
        foreach ($f in $brandFiles) {
            if (-not (Test-Path $f)) { continue }
            $text = [IO.File]::ReadAllText($f)
            $oldPrompt = 'Insignias de rango en el chat. Es opcional y pesa unos 10 KB.'
            if (-not ($text.Contains('Botánica') -or $text.Contains('BOTÁNICA') -or $text.Contains('botanicanetwork.com') -or $text.Contains($oldPrompt))) { continue }
            if (-not (Test-Path "$f.bak-botanic")) { Copy-Item $f "$f.bak-botanic" }
            $new = $text.Replace('¡Bienvenido al Survival de Botánica!', '¡Bienvenido a Botanic Survival!')
            $new = $new.Replace('BOTÁNICA', 'BOTANIC').Replace('Botánica', 'Botanic')
            # Dominio real del servidor (antes había uno de ejemplo).
            $new = $new.Replace('botanicanetwork.com', 'botanicanetwork.online')
            # El paquete de recursos ahora también trae las texturas de los objetos del Survival.
            $new = $new.Replace($oldPrompt, 'Insignias de rango y texturas de las herramientas, esencias y accesorios. Es opcional y pesa unos 30 KB.')
            [IO.File]::WriteAllText($f, $new, (New-Object Text.UTF8Encoding($false)))
            $renamed++
        }
        Write-Ok "Archivos con el nombre nuevo: $renamed"
    }

    if ($LockChanged) { Save-Lock }

    Write-Step 'Listo'
    Write-Host '    1. Ejecuta scripts\start-all.bat para encender la network.' -ForegroundColor Green
    Write-Host '    2. La primera vez, en la ventana MCN-proxy escribe:  networkcore setupranks' -ForegroundColor Green
    Write-Host '    3. Date OWNER:  lpv user TuNombre parent set owner' -ForegroundColor Green
    Write-Host '    4. Bot de pruebas: scripts\start-bot.bat (después de start-all.bat).' -ForegroundColor Green
}
finally {
    Pop-Location
}
