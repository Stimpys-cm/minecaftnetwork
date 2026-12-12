/*
 * BotanicaBot — Auditoría (fase 1, NIVEL 1: solo lectura).
 *
 * Revisa la network sin modificar nada y deja un informe con historial en runtime/audit/:
 *   reports/<fecha>.json   datos completos (hallazgos, pruebas, rendimiento)
 *   reports/<fecha>.md     el mismo informe para leerlo
 *   latest.json / latest.md
 *
 * Uso:   node tools/audit/audit.js            (independiente: sin consola de los servidores)
 *        desde el panel: botón "Auditar"      (además pide TPS/MSPT a cada servidor por su consola)
 *
 * Reglas: nunca escribe fuera de runtime/audit, nunca ejecuta comandos de juego que cambien algo,
 * no muestra secretos (solo comprueba si existen) y marca "no verificable" lo que no pudo comprobar.
 */
'use strict'

const fs = require('fs')
const path = require('path')
const net = require('net')
const os = require('os')
const { execFile } = require('child_process')

const SEV = ['CRÍTICO', 'ALTO', 'MEDIO', 'BAJO', 'MEJORA']

function readText (f) {
  try { return fs.readFileSync(f, 'utf8').replace(/^\uFEFF/, '') } catch { return null }
}
function readJson (f) {
  const t = readText(f)
  if (t == null) return null
  try { return JSON.parse(t) } catch { return undefined }
}
function props (text) {
  const o = {}
  for (const l of (text || '').split(/\r?\n/)) {
    const m = l.match(/^\s*([^#=\s][^=]*)=(.*)$/)
    if (m) o[m[1].trim()] = m[2].trim()
  }
  return o
}
// Lector mínimo de TOML/YAML de una sola clave: suficiente para leer valores sueltos sin dependencias.
function tomlValue (text, key) {
  const m = (text || '').match(new RegExp(`^\\s*${key.replace(/[.-]/g, '\\$&')}\\s*=\\s*(.+)$`, 'm'))
  return m ? m[1].trim().replace(/^"(.*)"$/, '$1') : null
}
function yamlBlock (text, pathKeys) {
  // Devuelve el valor de a.b.c en YAML con sangría simple.
  const lines = (text || '').split(/\r?\n/)
  let depth = 0; let indent = -1
  for (const l of lines) {
    if (/^\s*(#|$)/.test(l)) continue
    const ind = l.match(/^\s*/)[0].length
    const m = l.match(/^\s*([\w.-]+):\s*(.*)$/)
    if (!m) continue
    if (ind <= indent && depth > 0) {
      // salió del bloque
      return null
    }
    if (m[1] === pathKeys[depth] && ind > indent) {
      if (depth === pathKeys.length - 1) return m[2].replace(/^['"](.*)['"]$/, '$1')
      depth++; indent = ind
    }
  }
  return null
}
function dirSize (dir, limit = 200000) {
  let total = 0; let n = 0
  const stack = [dir]
  while (stack.length && n < limit) {
    const d = stack.pop()
    let ents
    try { ents = fs.readdirSync(d, { withFileTypes: true }) } catch { continue }
    for (const e of ents) {
      const p = path.join(d, e.name)
      n++
      if (e.isDirectory()) stack.push(p)
      else { try { total += fs.statSync(p).size } catch {} }
    }
  }
  return total
}
const mb = (b) => `${(b / 1048576).toFixed(0)} MB`
function portOpen (port, host = '127.0.0.1', ms = 800) {
  return new Promise((resolve) => {
    const s = net.connect({ port, host })
    const done = (v) => { s.destroy(); resolve(v) }
    s.setTimeout(ms, () => done(false))
    s.on('connect', () => done(true))
    s.on('error', () => done(false))
  })
}
function run (file, args, ms = 8000) {
  return new Promise((resolve) => {
    execFile(file, args, { timeout: ms, windowsHide: true, maxBuffer: 4e6 }, (err, out) => resolve(err ? null : String(out)))
  })
}
const memToBytes = (m) => {
  const x = String(m || '').match(/^(\d+)([GMK])?$/i)
  if (!x) return 0
  return Number(x[1]) * ({ G: 1073741824, M: 1048576, K: 1024 }[(x[2] || 'M').toUpperCase()])
}

// ------------------------------------------------------------------ clasificación de líneas de log

// Avisos conocidos: se explican en vez de contarse como errores. Cada uno dice por qué está bien o qué hacer.
const KNOWN = [
  { re: /RUNNING IN OFFLINE\/INSECURE MODE|make no attempt to authenticate|online-mode" to "true"|possible to use Velocity|docs\.papermc\.io\/velocity\/security/,
    key: 'paper-offline', note: 'Normal detrás de Velocity con reenvío moderno: la autenticación la hace el proxy. Se comprueba aparte que el reenvío esté activo y que el servidor escuche solo en 127.0.0.1.' },
  { re: /proxy is running in offline mode|running in offline mode.*(security|risk)/i,
    key: 'velocity-offline', note: 'Normal con las cuentas de NetworkCore: el proxy deja entrar no premium y NetworkCore les pide /register y /login; los premium se siguen verificando con Mojang. Se comprueba aparte que las cuentas estén activas.' },
  { re: /release\(s\) behind the latest stable|running the latest build for your Minecraft version|update as soon as possible|papermc\.io\/downloads\/paper|^\*{20,}$/,
    key: 'paper-outdated', note: 'Paper avisa que hay versiones de Minecraft más nuevas. La versión base está fijada a propósito; no se actualiza sin probar.' },
  { re: /\[TAB\]: \[config\.yml\] .*Missing configuration section/, key: 'tab-missing', note: 'TAB usa valores por defecto para secciones que faltan en config.yml.' },
  { re: /\[TAB\]: Found a total of \d+ issues/, key: 'tab-missing', note: 'Resumen de TAB de los avisos de config.yml de arriba.' },
  { re: /exception encountered in .*ClientPlaySessionHandler|SocketException: Connection reset/, key: 'client-reset', note: 'Un cliente cerró la conexión de golpe (por ejemplo, el bot al reiniciarse). Solo importa si se repite mucho.' },
  { re: /\[TAB\]: \[config\.yml\] playerlist-objective/, key: 'tab-objective', note: 'TAB: el valor del objetivo de la lista está vacío y usa 0.' },
  { re: /channel initializer has been replaced/, key: 'velocity-initializer', note: 'Velocity avisa que un plugin (Geyser/Floodgate) se engancha a la conexión. Esperado con Geyser.' },
  { re: /proxy is running in offline mode/, key: 'proxytest-offline', note: 'Esperado solo en el proxy de pruebas (127.0.0.1) para que entre el bot.' }
]

const BAD = [
  { re: /Could not load '.*' in folder|Error occurred while enabling|Could not load plugin|UnknownDependencyException|InvalidPluginException/i, sev: 'CRÍTICO', what: 'Un plugin no cargó' },
  { re: /Failed to bind to port|Address already in use|BindException/i, sev: 'CRÍTICO', what: 'No pudo abrir su puerto' },
  { re: /OutOfMemoryError/i, sev: 'CRÍTICO', what: 'Se quedó sin memoria' },
  { re: /Communications link failure|Access denied for user|Unable to connect to the database|HikariPool.*Exception/i, sev: 'CRÍTICO', what: 'Fallo de base de datos' },
  { re: /Can't keep up! Is the server overloaded/i, sev: 'MEDIO', what: 'El servidor va retrasado (lag)' },
  { re: /Unable to connect to (the )?server|Unable to connect you to/i, sev: 'ALTO', what: 'El proxy no pudo conectar a un servidor' },
  { re: /Exception|Error:|\/ERROR\]/, sev: 'MEDIO', what: 'Error o excepción' }
]

function analyzeLog (name, file) {
  const text = readText(file)
  if (text == null) return { name, missing: true }
  const lines = text.split(/\r?\n/)
  const known = {}; const bad = {}
  let warn = 0; let err = 0
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i].replace(/^\[[\d:]+\]\s*/, '')
    const isWarn = /\/WARN\]/.test(l); const isErr = /\/ERROR\]/.test(l) || /^\s*[\w.$]+(Exception|Error)\b/.test(l)
    if (!isWarn && !isErr && !/Exception|Can't keep up/.test(l)) continue
    if (isWarn) warn++
    if (isErr) err++
    const msg = l.replace(/^\[[^\]]*\]\s*(\[[^\]]*\]:?\s*)?:?\s*/, '')
    const k = KNOWN.find((x) => x.re.test(msg) || x.re.test(l))
    if (k) { known[k.key] = known[k.key] || { note: k.note, count: 0 }; known[k.key].count++; continue }
    if (/^\s*Caused by: java\.net\.SocketException: Connection reset/.test(l)) continue
    if (/^\s+at |^\s*\.\.\. \d+ more/.test(l)) continue
    const b = BAD.find((x) => x.re.test(l))
    if (!b && isWarn) {
      const key = msg.slice(0, 140)
      bad[key] = bad[key] || { sev: 'BAJO', what: 'Aviso sin clasificar', sample: msg.slice(0, 300), count: 0, line: i + 1 }
      bad[key].count++
      continue
    }
    if (!b) continue
    const key = `${b.what}|${msg.replace(/@[0-9a-f]+|\d+/g, '#').slice(0, 120)}`
    if (!bad[key]) {
      // contexto: la línea siguiente suele ser la causa en las excepciones
      const next = (lines[i + 1] || '').trim()
      bad[key] = { sev: b.sev, what: b.what, sample: msg.slice(0, 300), next: /^(at |Caused by|[\w.$]+(Exception|Error))/.test(next) ? next.slice(0, 200) : '', count: 0, line: i + 1 }
    }
    bad[key].count++
  }
  const startedOk = /Done \([\d.,]+s\)!|Done \(\d/.test(text) || /Listening on \/|Done \(/.test(text)
  return { name, lines: lines.length, warn, err, known, bad, startedOk, file }
}

// ------------------------------------------------------------------ auditoría

async function runAudit (opts = {}) {
  const ROOT = opts.root || path.resolve(__dirname, '..', '..')
  const RT = path.join(ROOT, 'runtime')
  const live = opts.live || null // { send(id, cmd, waitMs) -> líneas, managed(id) -> bool, procMem(id) -> bytes|null }
  const started = new Date()
  const findings = []; const tests = []; const perf = {}; const inventory = {}
  const add = (sev, area, title, detail, extra = {}) => findings.push(Object.assign({ id: `${area}:${title}`.toLowerCase().replace(/\s+/g, '-').slice(0, 120), sev, area, title, detail }, extra))
  const test = (name, objective, expected, obtained, state, evidence = '') => tests.push({ name, objective, expected, obtained, state, evidence })

  const cfg = readJson(path.join(ROOT, 'network.config.json'))
  if (!cfg) {
    add('CRÍTICO', 'config', 'network.config.json ilegible', 'No se pudo leer la configuración principal; la auditoría no puede seguir.', { file: 'network.config.json' })
    return finish()
  }
  const lock = readJson(path.join(ROOT, 'versions.lock.json'))
  const servers = Object.keys(cfg.servers || {})
  const svcs = [
    { id: 'mariadb', label: 'Base de datos', port: cfg.database && cfg.database.port, dir: path.join(RT, 'mariadb') },
    ...servers.map((s) => ({ id: s, label: s, port: cfg.servers[s].port, dir: path.join(RT, s), kind: 'paper', memory: cfg.servers[s].memory })),
    { id: 'proxy', label: 'proxy', port: cfg.proxy.port, dir: path.join(RT, 'proxy'), kind: 'velocity', memory: cfg.proxy.memory }
  ]
  if (cfg.testProxy && cfg.testProxy.enabled) svcs.push({ id: 'proxy-test', label: 'proxy de pruebas', port: cfg.testProxy.port, dir: path.join(RT, 'proxy-test'), kind: 'velocity', memory: cfg.testProxy.memory })

  // ---- 1. estado de servicios
  const up = {}
  for (const s of svcs) {
    const installed = fs.existsSync(s.dir)
    up[s.id] = installed && s.port ? await portOpen(Number(s.port)) : false
  }
  const anyUp = Object.values(up).some(Boolean)
  for (const s of svcs) {
    const installed = fs.existsSync(s.dir)
    test(`Servicio ${s.label} responde`, `Comprobar que ${s.label} acepta conexiones en 127.0.0.1:${s.port}`, 'puerto abierto',
      !installed ? 'no instalado' : (up[s.id] ? 'puerto abierto' : (anyUp ? 'puerto cerrado' : 'network apagada')),
      !installed || !anyUp ? 'no verificable' : (up[s.id] ? 'aprobado' : 'fallido'))
  }
  if (!anyUp) add('MEDIO', 'servicios', 'La network está apagada', 'Ningún servicio respondió. Las pruebas en vivo (rendimiento, conexiones) quedan como no verificables. Enciende todo desde el panel y repite la auditoría.')
  else {
    const down = svcs.filter((s) => fs.existsSync(s.dir) && !up[s.id])
    for (const s of down) add(s.id === 'proxy' || s.id === 'mariadb' ? 'ALTO' : 'MEDIO', 'servicios', `${s.label} apagado`, `Otros servicios están encendidos pero ${s.label} no responde en el puerto ${s.port}.`)
  }
  if (up.proxy && servers.some((s) => !up[s])) add('ALTO', 'conexiones', 'El proxy está encendido con servidores apagados', 'Los jugadores que elijan ese modo recibirán un error de conexión.')

  // ---- 2. logs
  const logs = {}
  for (const s of svcs.filter((x) => x.kind)) {
    const a = analyzeLog(s.id, path.join(s.dir, 'logs', 'latest.log'))
    logs[s.id] = a
    if (a.missing) { test(`Log de ${s.label}`, 'Leer logs/latest.log', 'existe', 'no existe', 'no verificable'); continue }
    let badCount = 0
    for (const b of Object.values(a.bad)) {
      badCount += b.sev === 'BAJO' ? 0 : 1
      add(b.sev, `log-${s.id}`, b.what, `${b.sample}${b.next ? '\n  → ' + b.next : ''}`,
        { evidence: `runtime/${path.relative(RT, a.file).replace(/\\/g, '/')} línea ${b.line} (×${b.count})`, count: b.count })
    }
    test(`Log de ${s.label} sin errores graves`, 'Buscar errores, excepciones y fallos de carga en el último arranque', '0 errores sin explicar',
      `${a.err} errores, ${a.warn} avisos (${Object.values(a.known).reduce((n, k) => n + k.count, 0)} explicados)`, badCount ? 'fallido' : 'aprobado',
      Object.entries(a.known).map(([k, v]) => `${k} ×${v.count}: ${v.note}`).join('\n'))
  }
  // TAB: secciones que faltan → mejora concreta
  if (logs.proxy && logs.proxy.known && logs.proxy.known['tab-missing']) {
    add('BAJO', 'config', 'config.yml de TAB incompleto', `TAB avisó ${logs.proxy.known['tab-missing'].count} secciones que faltan y usa valores por defecto. No rompe nada, pero ensucia la consola y oculta avisos reales.`,
      { file: 'runtime/proxy/plugins/tab/config.yml', fix: 'Añadir las secciones que faltan con los valores por defecto que TAB indica en el log (nivel 2: requiere tu aprobación).' })
  }

  // ---- 3. plugins instalados vs configuración y versiones fijadas
  const lockFiles = new Set(Object.values((lock && lock.artifacts) || {}).map((a) => a.file))
  const ownJars = new Set(['NetworkCore-Paper.jar', 'NetworkCore-Velocity.jar', 'NetworkLobby.jar', 'NetworkSkyWars.jar', 'NetworkSurvival.jar'])
  for (const s of svcs.filter((x) => x.kind)) {
    const pdir = path.join(s.dir, 'plugins')
    let jars = []
    try { jars = fs.readdirSync(pdir).filter((f) => f.endsWith('.jar')) } catch {}
    inventory[s.id] = jars
    const want = s.id === 'proxy' ? cfg.proxy.plugins : s.id === 'proxy-test' ? null : (cfg.servers[s.id] || {}).plugins
    if (want) {
      for (const [src, list] of Object.entries(want)) {
        for (const slug of list) {
          // setup.ps1 nombra los jars <origen>-<slug>__<archivo>.jar (geyser → "geysermc-", github → "github-dueño-repo__")
          const tag = src === 'github' ? `-${slug.replace('/', '-')}__` : `-${slug}__`
          if (!jars.some((j) => j.toLowerCase().includes(tag.toLowerCase()))) add('ALTO', 'plugins', `Falta ${slug} en ${s.label}`, `network.config.json pide ${src}:${slug} pero no hay jar en runtime/${s.id}/plugins.`, { fix: 'Ejecutar setup.bat (nivel 2).' })
        }
      }
    }
    for (const j of jars) {
      const base = j.replace(/^[a-z]+-[^_]+__/, '')
      if (ownJars.has(j)) continue
      if (!lockFiles.has(base)) add('MEDIO', 'versiones', `${j} no está en versions.lock.json`, `En runtime/${s.id}/plugins hay un jar cuya versión no está fijada ni probada. Puede ser un resto de una versión anterior.`, { file: `runtime/${s.id}/plugins/${j}` })
    }
    // mismo plugin en dos versiones
    const bySlug = {}
    for (const j of jars) { const m = j.match(/^([a-z]+-[^_]+)__/); if (m) (bySlug[m[1]] = bySlug[m[1]] || []).push(j) }
    for (const [slug, list] of Object.entries(bySlug)) if (list.length > 1) add('ALTO', 'plugins', `${slug} duplicado en ${s.label}`, `Hay ${list.length} versiones: ${list.join(', ')}. Paper cargará solo una y el resultado es impredecible.`)
  }
  test('Plugins coinciden con la configuración', 'Comparar jars instalados con network.config.json y versions.lock.json', 'todo instalado y fijado',
    `${findings.filter((f) => f.area === 'plugins' || f.area === 'versiones').length} diferencias`, findings.some((f) => f.area === 'plugins' || f.area === 'versiones') ? 'fallido' : 'aprobado')
  if (lock) {
    const paper = Object.entries(lock.artifacts).find(([k]) => k === 'paper')
    inventory.versions = { minecraft: lock.minecraftVersion, paper: paper && paper[1].version, velocity: (lock.artifacts.velocity || {}).version, locked: lock.generated }
  }

  // ---- 4. configuración de servidores y proxy (seguridad del reenvío)
  const fwdSecret = readText(path.join(RT, 'proxy', 'forwarding.secret'))
  for (const s of svcs.filter((x) => x.kind === 'paper')) {
    const p = props(readText(path.join(s.dir, 'server.properties')))
    if (!Object.keys(p).length) continue
    const pg = readText(path.join(s.dir, 'config', 'paper-global.yml'))
    const velEnabled = yamlBlock(pg, ['proxies', 'velocity', 'enabled'])
    const velSecret = yamlBlock(pg, ['proxies', 'velocity', 'secret'])
    const okFwd = velEnabled === 'true' && fwdSecret && velSecret === fwdSecret.trim()
    test(`Reenvío Velocity en ${s.label}`, 'El servidor solo acepta jugadores que vienen del proxy', 'velocity.enabled=true y secreto igual al del proxy',
      velEnabled !== 'true' ? 'reenvío desactivado' : (okFwd ? 'activo y secreto coincide' : 'secreto distinto'), okFwd ? 'aprobado' : 'fallido')
    if (!okFwd) add('CRÍTICO', 'seguridad', `Reenvío Velocity mal configurado en ${s.label}`, 'Con online-mode=false y sin reenvío correcto, cualquiera que llegue al puerto podría entrar con cualquier nombre (incluido el de un admin).', { file: `runtime/${s.id}/config/paper-global.yml` })
    if ((p['server-ip'] || '') !== '127.0.0.1') add('ALTO', 'seguridad', `${s.label} escucha fuera de 127.0.0.1`, `server-ip="${p['server-ip'] || ''}". Los servidores internos deben escuchar solo en 127.0.0.1 para que nadie se salte el proxy.`, { file: `runtime/${s.id}/server.properties` })
    if (p['enable-rcon'] === 'true') add('ALTO', 'seguridad', `RCON activo en ${s.label}`, 'RCON permite ejecutar comandos de consola por red. Si no se usa, debe estar apagado.', { file: `runtime/${s.id}/server.properties` })
    const ops = readJson(path.join(s.dir, 'ops.json'))
    if (Array.isArray(ops) && ops.length) add('MEDIO', 'permisos', `${ops.length} OP en ${s.label}`, `OP: ${ops.map((o) => o.name).join(', ')}. Con LuckPerms es mejor no usar OP: salta todos los permisos.`, { file: `runtime/${s.id}/ops.json` })
    inventory[`${s.id}-props`] = { 'view-distance': p['view-distance'], 'simulation-distance': p['simulation-distance'], 'max-players': p['max-players'] }
  }
  const vt = readText(path.join(RT, 'proxy', 'velocity.toml'))
  if (vt) {
    const online = tomlValue(vt, 'online-mode'); const mode = tomlValue(vt, 'player-info-forwarding-mode')
    // Con las cuentas de NetworkCore (/register, /login, /premium) el proxy va en online-mode=false a propósito.
    const ncCfg = readJson(path.join(RT, 'proxy', 'plugins', 'networkcore', 'config.json'))
    const ncAuth = !ncCfg || !ncCfg.auth || ncCfg.auth.enabled !== false
    const authOk = online === 'true' || (online === 'false' && ncAuth)
    test('Proxy principal con autenticación', 'Velocity comprueba las cuentas (Mojang, o /login de NetworkCore para no premium)',
      'online-mode=true, o false con las cuentas de NetworkCore activas; reenvío modern',
      `online-mode=${online}, cuentas NetworkCore=${ncAuth ? 'activas' : 'apagadas'}, reenvío=${mode}`,
      authOk && mode === 'modern' ? 'aprobado' : 'fallido')
    if (!authOk) add('CRÍTICO', 'seguridad', 'El proxy principal no autentica cuentas', 'online-mode=false y las cuentas de NetworkCore apagadas (auth.enabled=false): cualquiera puede entrar con cualquier nombre. Activa las cuentas o pon online-mode=true.', { file: 'runtime/proxy/velocity.toml' })
  }
  const vtt = readText(path.join(RT, 'proxy-test', 'velocity.toml'))
  if (vtt) {
    const bind = tomlValue(vtt, 'bind')
    const local = /^127\.0\.0\.1:/.test(bind || '')
    test('Proxy de pruebas solo local', 'El proxy sin autenticación solo acepta conexiones desde esta PC', 'bind=127.0.0.1:*', `bind=${bind}`, local ? 'aprobado' : 'fallido')
    if (!local) add('CRÍTICO', 'seguridad', 'El proxy de pruebas está expuesto', `bind=${bind} con online-mode=false: cualquiera en la red podría entrar con cualquier nombre.`, { file: 'runtime/proxy-test/velocity.toml' })
  }

  // ---- 5. permisos (ranks.txt que aplica NetworkCore)
  const ranks = readText(path.join(RT, 'proxy', 'plugins', 'networkcore', 'ranks.txt'))
  if (ranks) {
    const perms = []
    for (const l of ranks.split(/\r?\n/)) {
      const m = l.match(/^lpv group (\S+) permission set (\S+) (true|false)(.*)$/)
      if (m) perms.push({ group: m[1], perm: m[2], value: m[3] === 'true', ctx: m[4].trim() })
    }
    const risky = /^(\*|luckperms\.\*|minecraft\.command\.(op|deop|stop|execute)|bukkit\.command\.(op|stop|reload)|velocity\.command\.(shutdown|reload)|worldedit\.\*)$/
    for (const p of perms.filter((x) => x.value && risky.test(x.perm))) {
      const group = p.group
      const sev = ['default', 'vip', 'mvp'].includes(group) ? 'CRÍTICO' : (['owner', 'admin'].includes(group) ? null : (p.ctx.includes('server=lobby') ? 'BAJO' : 'ALTO'))
      if (sev) add(sev, 'permisos', `Permiso sensible ${p.perm} en ${group}`, `${group} tiene ${p.perm}${p.ctx ? ' (' + p.ctx + ')' : ' en todos los servidores'}.` +
        (group === 'bot' ? ' El bot solo entra por el proxy de pruebas local; el permiso está limitado al lobby.' : ''))
    }
    const botNoCtx = perms.filter((p) => p.group === 'bot' && p.value && !p.ctx && p.perm !== 'velocity.command.server')
    test('Bot con privilegios mínimos', 'Los permisos del grupo bot están limitados al lobby', 'todos con server=lobby (salvo /server)',
      botNoCtx.length ? botNoCtx.map((p) => p.perm).join(', ') : 'todos limitados', botNoCtx.length ? 'fallido' : 'aprobado')
    inventory.groups = [...new Set(perms.map((p) => p.group))]
  }

  // ---- 6. seguridad de archivos y puertos
  const gi = readText(path.join(ROOT, '.gitignore')) || ''
  for (const must of ['runtime/', 'forwarding.secret']) {
    if (!gi.split(/\r?\n/).includes(must)) add('ALTO', 'seguridad', `.gitignore no excluye ${must}`, 'Secretos o mundos podrían subirse al repositorio.', { file: '.gitignore' })
  }
  test('Secretos fuera del repositorio', 'secrets.json y forwarding.secret quedan en runtime/ (ignorado por git)', 'ignorados', gi.includes('runtime/') ? 'ignorados' : 'no ignorados', gi.includes('runtime/') ? 'aprobado' : 'fallido')
  if (process.platform === 'win32') {
    const ns = await run('netstat', ['-ano', '-p', 'TCP'])
    if (ns) {
      const listening = ns.split(/\r?\n/).filter((l) => /LISTENING/.test(l)).map((l) => l.trim().split(/\s+/)[1])
      const ourPorts = svcs.map((s) => Number(s.port)).filter(Boolean)
      const exposed = []
      for (const a of listening) {
        const m = a.match(/^(.*):(\d+)$/); if (!m) continue
        const port = Number(m[2]); if (!ourPorts.includes(port)) continue
        const local = /^(127\.0\.0\.1|\[::1\])$/.test(m[1])
        if (!local && port !== Number(cfg.proxy.port)) exposed.push(a)
      }
      test('Solo el proxy escucha hacia fuera', 'Puertos internos (MariaDB, servidores, proxy de pruebas) solo en 127.0.0.1', `solo ${cfg.proxy.port} público`,
        exposed.length ? `expuestos: ${exposed.join(', ')}` : 'correcto', exposed.length ? 'fallido' : (anyUp ? 'aprobado' : 'no verificable'))
      for (const a of exposed) add('CRÍTICO', 'seguridad', `Puerto interno expuesto ${a}`, 'Un servicio interno acepta conexiones desde otras máquinas. Revísalo y ciérralo (nivel 3: no se toca solo).')
    } else test('Solo el proxy escucha hacia fuera', 'Leer puertos con netstat', '—', 'netstat no respondió', 'no verificable')
  } else {
    test('Solo el proxy escucha hacia fuera', 'Leer puertos con netstat', '—', 'solo se comprueba en Windows', 'no verificable')
  }

  // ---- 7. rendimiento
  perf.system = { cpus: os.cpus().length, ramTotal: mb(os.totalmem()), ramFree: mb(os.freemem()) }
  const planned = svcs.reduce((n, s) => n + memToBytes(s.memory), 0)
  perf.system.ramPlanned = mb(planned)
  if (planned > os.totalmem() * 0.75) add('ALTO', 'rendimiento', 'La memoria asignada supera el 75 % de la RAM', `Servidores y proxys piden ${mb(planned)} de ${mb(os.totalmem())}. Windows y MariaDB necesitan el resto; puede haber tirones.`, { fix: 'Bajar la memoria de Survival o SkyWars en network.config.json (nivel 2).' })
  perf.disk = {}
  for (const s of svcs) if (fs.existsSync(s.dir)) perf.disk[s.id] = mb(dirSize(s.dir))
  const backups = path.join(RT, 'backups')
  perf.disk.backups = fs.existsSync(backups) ? mb(dirSize(backups)) : '0 MB'
  perf.servers = {}
  for (const s of svcs.filter((x) => x.kind === 'paper')) {
    const r = { up: up[s.id] }
    if (!up[s.id]) { r.note = 'apagado'; perf.servers[s.id] = r; continue }
    if (!live || !live.managed(s.id)) {
      r.note = 'encendido fuera del panel: no se puede leer su consola'
      test(`TPS de ${s.id}`, 'Medir ticks por segundo (20 = perfecto)', '≥ 19.5', 'sin acceso a la consola', 'no verificable')
      perf.servers[s.id] = r; continue
    }
    const tl = await live.send(s.id, 'tps', 1500)
    const tm = tl.join('\n').match(/TPS from last 1m, 5m, 15m:\s*\*?([\d.]+),\s*\*?([\d.]+),\s*\*?([\d.]+)/)
    const ml = await live.send(s.id, 'mspt', 1500)
    const mm = ml.join('\n').match(/([\d.]+)\/([\d.]+)\/([\d.]+),\s*([\d.]+)\/([\d.]+)\/([\d.]+),\s*([\d.]+)\/([\d.]+)\/([\d.]+)/)
    if (tm) r.tps = { m1: +tm[1], m5: +tm[2], m15: +tm[3] }
    if (mm) r.mspt = { avg1m: +mm[7], max1m: +mm[9] }
    const mem = live.procMem ? await live.procMem(s.id) : null
    if (mem) r.ram = mb(mem)
    test(`TPS de ${s.id}`, 'Medir ticks por segundo (20 = perfecto)', '≥ 19.5', tm ? `${r.tps.m1} (1 min)` : 'no se pudo leer', tm ? (r.tps.m1 >= 19.5 ? 'aprobado' : 'fallido') : 'no verificable', tl.join(' / ').slice(0, 200))
    test(`MSPT de ${s.id}`, 'Milisegundos por tick (menos de 50 = sin lag)', '< 40 de media', mm ? `${r.mspt.avg1m} ms de media, máx ${r.mspt.max1m}` : 'no se pudo leer', mm ? (r.mspt.avg1m < 40 ? 'aprobado' : 'fallido') : 'no verificable', ml.join(' / ').slice(0, 200))
    if (tm && r.tps.m1 < 18) add('ALTO', 'rendimiento', `${s.id} con TPS bajo`, `TPS ${r.tps.m1}. Los jugadores notan lag.`)
    if (mm && r.mspt.max1m > 100) add('MEDIO', 'rendimiento', `${s.id} con picos de lag`, `Tick más lento del último minuto: ${r.mspt.max1m} ms (más de 2 ticks).`)
    perf.servers[s.id] = r
  }

  // ---- 8. resultados del bot (pruebas en el juego) y compatibilidad
  const outbox = path.join(RT, 'bot', 'outbox')
  let lastTest = null
  try {
    const f = fs.readdirSync(outbox).filter((x) => x.endsWith('.json')).sort().reverse()
    for (const x of f) { const j = readJson(path.join(outbox, x)); if (j && j.action === 'test') { lastTest = j; break } }
  } catch {}
  if (lastTest && lastTest.result && lastTest.result.steps) {
    const st = lastTest.result.steps
    const fails = st.filter((s) => !s.ok)
    test('Pruebas del bot en el lobby (Java)', 'Última batería de pruebas en el juego', 'todas aprobadas', `${st.length - fails.length}/${st.length} (${lastTest.finished})`, fails.length ? 'fallido' : 'aprobado',
      fails.map((s) => `${s.name}: ${s.detail}`).join('\n'))
    for (const s of fails) add('MEDIO', 'juego', s.name, `El bot lo marcó como fallido: ${s.detail}`, { evidence: `runtime/bot/outbox/${lastTest.id}.json` })
  } else test('Pruebas del bot en el lobby (Java)', 'Última batería de pruebas en el juego', 'existe un resultado', 'sin resultados', 'no verificable')
  test('Compatibilidad Bedrock', 'Probar menús, scoreboard, ítems y comandos desde un cliente Bedrock', 'probado desde Bedrock', 'el bot solo es Java; aún no hay prueba Bedrock automática', 'no verificable')

  return finish()

  function finish () {
    const order = (f) => SEV.indexOf(f.sev)
    findings.sort((a, b) => order(a) - order(b))
    const count = {}; for (const s of SEV) count[s] = findings.filter((f) => f.sev === s).length
    const tcount = { aprobado: 0, fallido: 0, 'no verificable': 0 }; for (const t of tests) tcount[t.state]++
    const overall = count['CRÍTICO'] ? 'CRÍTICO' : count.ALTO ? 'CON PROBLEMAS' : (tcount['no verificable'] > tests.length / 2 ? 'INCOMPLETO' : 'ESTABLE')
    return { version: 1, started: started.toISOString(), finished: new Date().toISOString(), live: !!live, overall, count, tcount, findings, tests, perf, inventory }
  }
}

// ------------------------------------------------------------------ informe e historial

function compare (prev, cur) {
  if (!prev) return null
  const a = new Set(prev.findings.map((f) => f.id)); const b = new Set(cur.findings.map((f) => f.id))
  return {
    since: prev.started,
    nuevos: cur.findings.filter((f) => !a.has(f.id)).map((f) => `${f.sev} ${f.title}`),
    resueltos: prev.findings.filter((f) => !b.has(f.id)).map((f) => `${f.sev} ${f.title}`)
  }
}

function toMarkdown (r) {
  const L = []
  L.push(`# Informe de auditoría — ${r.started.slice(0, 19).replace('T', ' ')} UTC`, '')
  L.push(`**Estado general: ${r.overall}**  ·  Hallazgos: ${SEV.map((s) => `${s} ${r.count[s]}`).join(', ')}  ·  Pruebas: ${r.tcount.aprobado} aprobadas, ${r.tcount.fallido} fallidas, ${r.tcount['no verificable']} no verificables`, '')
  if (!r.live) L.push('_Auditoría sin acceso a las consolas (ejecutada fuera del panel): el rendimiento en vivo no se midió._', '')
  if (r.diff) {
    L.push('## Cambios desde la auditoría anterior', '')
    L.push(`- Nuevos: ${r.diff.nuevos.length ? r.diff.nuevos.join('; ') : 'ninguno'}`)
    L.push(`- Resueltos: ${r.diff.resueltos.length ? r.diff.resueltos.join('; ') : 'ninguno'}`, '')
  }
  L.push('## Hallazgos', '')
  if (!r.findings.length) L.push('Sin hallazgos. (Eso no prueba que todo funcione: revisa las pruebas no verificables.)', '')
  for (const f of r.findings) {
    L.push(`### [${f.sev}] ${f.title}`, '', f.detail)
    if (f.evidence) L.push('', `Evidencia: \`${f.evidence}\``)
    if (f.file) L.push('', `Archivo: \`${f.file}\``)
    if (f.fix) L.push('', `Propuesta: ${f.fix}`)
    L.push('')
  }
  L.push('## Pruebas', '', '| Estado | Prueba | Esperado | Obtenido |', '|---|---|---|---|')
  const icon = { aprobado: '✅', fallido: '❌', 'no verificable': '⚪' }
  for (const t of r.tests) L.push(`| ${icon[t.state]} ${t.state} | ${t.name} | ${t.expected} | ${String(t.obtained).replace(/\|/g, '/')} |`)
  L.push('')
  const ev = r.tests.filter((t) => t.evidence)
  if (ev.length) {
    L.push('<details><summary>Evidencia de las pruebas</summary>', '')
    for (const t of ev) L.push(`**${t.name}**`, '```', t.evidence, '```')
    L.push('</details>', '')
  }
  L.push('## Rendimiento', '')
  L.push(`PC: ${r.perf.system.cpus} núcleos, RAM ${r.perf.system.ramTotal} (libre ${r.perf.system.ramFree}), asignada a servidores ${r.perf.system.ramPlanned}.`, '')
  for (const [id, s] of Object.entries(r.perf.servers || {})) {
    L.push(`- **${id}**: ${s.tps ? `TPS ${s.tps.m1}/${s.tps.m5}/${s.tps.m15}` : ''}${s.mspt ? `, MSPT ${s.mspt.avg1m} (máx ${s.mspt.max1m})` : ''}${s.ram ? `, RAM ${s.ram}` : ''}${s.note ? s.note : ''}`)
  }
  L.push('', `Disco: ${Object.entries(r.perf.disk || {}).map(([k, v]) => `${k} ${v}`).join(', ')}`, '')
  if (r.inventory.versions) L.push('## Versiones fijadas', '', `Minecraft ${r.inventory.versions.minecraft}, Paper ${r.inventory.versions.paper}, Velocity ${r.inventory.versions.velocity} (lock ${r.inventory.versions.locked}).`, '')
  L.push('## Plugins instalados', '')
  for (const [id, jars] of Object.entries(r.inventory)) if (Array.isArray(jars) && id !== 'groups') L.push(`- **${id}**: ${jars.map((j) => j.replace(/^[a-z]+-[^_]+__/, '').replace(/\.jar$/, '')).join(', ') || '—'}`)
  L.push('', '---', 'Auditoría de solo lectura (nivel 1). No se modificó ningún archivo ni se ejecutó ningún comando que cambie el servidor.')
  return L.join('\n')
}

function save (root, r) {
  const dir = path.join(root, 'runtime', 'audit', 'reports')
  fs.mkdirSync(dir, { recursive: true })
  const prevFile = fs.readdirSync(dir).filter((f) => f.endsWith('.json')).sort().pop()
  const prev = prevFile ? readJson(path.join(dir, prevFile)) : null
  r.diff = compare(prev, r)
  const id = r.started.replace(/[-:]/g, '').replace('T', '-').slice(0, 15)
  const md = toMarkdown(r)
  fs.writeFileSync(path.join(dir, `${id}.json`), JSON.stringify(r, null, 2))
  fs.writeFileSync(path.join(dir, `${id}.md`), md)
  fs.writeFileSync(path.join(root, 'runtime', 'audit', 'latest.json'), JSON.stringify(r, null, 2))
  fs.writeFileSync(path.join(root, 'runtime', 'audit', 'latest.md'), md)
  return { id, md }
}

module.exports = { runAudit, save, toMarkdown, analyzeLog }

if (require.main === module) {
  const root = process.argv[2] ? path.resolve(process.argv[2]) : path.resolve(__dirname, '..', '..')
  runAudit({ root }).then((r) => {
    const { id } = save(root, r)
    console.log(`Auditoría ${id}: ${r.overall}. Hallazgos ${SEV.map((s) => `${s} ${r.count[s]}`).join(', ')}. Pruebas ${r.tcount.aprobado}/${r.tests.length} aprobadas, ${r.tcount['no verificable']} no verificables.`)
    console.log(`Informe: runtime/audit/reports/${id}.md`)
  }).catch((e) => { console.error(e); process.exit(1) })
}
