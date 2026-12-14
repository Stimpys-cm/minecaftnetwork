/*
 * Panel de control de Botanic Network.
 *
 * Una sola ventana: este proceso enciende y apaga MariaDB, los servidores Paper, el proxy, el proxy de pruebas y el bot,
 * guarda sus consolas y las muestra en el navegador (http://127.0.0.1:<puerto>/?k=<clave>).
 * Solo escucha en 127.0.0.1 y cada petición necesita la clave que se genera al arrancar.
 * Sin dependencias: solo Node.js (el portátil que instala setup.bat).
 */
'use strict'

const http = require('http')
const fs = require('fs')
const path = require('path')
const net = require('net')
const crypto = require('crypto')
const { spawn, exec } = require('child_process')

const ROOT = path.resolve(__dirname, '..', '..')
const RUNTIME = path.join(ROOT, 'runtime')
const CONFIG = JSON.parse(fs.readFileSync(path.join(ROOT, 'network.config.json'), 'utf8').replace(/^﻿/, ''))
const PORT = Number(process.env.PANEL_PORT || (CONFIG.panel && CONFIG.panel.port) || 8090)
const TOKEN = crypto.randomBytes(16).toString('hex')
const IS_WIN = process.platform === 'win32'
const NODE = IS_WIN ? path.join(RUNTIME, 'node', 'node.exe') : process.execPath

// Banderas recomendadas por PaperMC (Aikar). Las mismas que scripts/start-all.ps1.
const AIKAR = ('-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions ' +
  '-XX:+DisableExplicitGC -XX:+AlwaysPreTouch -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 ' +
  '-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 ' +
  '-XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 ' +
  '-XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1').split(' ')
const PROXY_FLAGS = '-XX:+UseG1GC -XX:G1HeapRegionSize=4M -XX:+UnlockExperimentalVMOptions -XX:+ParallelRefProcEnabled -XX:+AlwaysPreTouch'.split(' ')

// ------------------------------------------------------------------ servicios

function secrets () {
  try { return JSON.parse(fs.readFileSync(path.join(RUNTIME, 'secrets.json'), 'utf8').replace(/^﻿/, '')) } catch { return {} }
}

const services = {}
const order = []

function def (id, s) {
  services[id] = Object.assign({ id, proc: null, log: [], state: 'apagado', startedAt: null }, s)
  order.push(id)
}

const dbPort = Number(CONFIG.database.port || 3306)
def('mariadb', {
  name: 'Base de datos', kind: 'db', port: dbPort,
  cwd: path.join(RUNTIME, 'mariadb', 'app', 'bin'),
  cmd: () => [path.join(RUNTIME, 'mariadb', 'app', 'bin', IS_WIN ? 'mariadbd.exe' : 'mariadbd'),
    [`--datadir=${path.join(RUNTIME, 'mariadb', 'data')}`, `--port=${dbPort}`, '--bind-address=127.0.0.1', '--console']]
})
for (const [name, srv] of Object.entries(CONFIG.servers)) {
  def(name, {
    name: name.charAt(0).toUpperCase() + name.slice(1), kind: 'paper', port: Number(srv.port),
    cwd: path.join(RUNTIME, name),
    cmd: () => ['java', [`-Xms${srv.memory}`, `-Xmx${srv.memory}`, ...AIKAR, '-jar', 'server.jar', '--nogui']]
  })
}
def('proxy', {
  name: 'Proxy', kind: 'velocity', port: Number(CONFIG.proxy.port),
  cwd: path.join(RUNTIME, 'proxy'),
  cmd: () => ['java', [`-Xms${CONFIG.proxy.memory}`, `-Xmx${CONFIG.proxy.memory}`, ...PROXY_FLAGS, '-jar', 'server.jar']]
})
if (CONFIG.testProxy && CONFIG.testProxy.enabled) {
  def('proxy-test', {
    name: 'Proxy de pruebas', kind: 'velocity', port: Number(CONFIG.testProxy.port),
    cwd: path.join(RUNTIME, 'proxy-test'),
    cmd: () => ['java', [`-Xms${CONFIG.testProxy.memory}`, `-Xmx${CONFIG.testProxy.memory}`, '-XX:+UseG1GC', '-jar', 'server.jar']]
  })
  def('bot', {
    name: 'BotanicaBot', kind: 'bot', port: null,
    cwd: path.join(ROOT, 'tools', 'bot'),
    cmd: () => [NODE, ['bot.js']]
  })
}
def('tarea', { name: 'Tareas', kind: 'task', port: null, cwd: ROOT, cmd: null })

function installed (s) {
  if (s.kind === 'task') return true
  if (s.kind === 'db') return fs.existsSync(s.cmd()[0])
  if (s.kind === 'bot') return fs.existsSync(path.join(s.cwd, 'node_modules', 'mineflayer'))
  return fs.existsSync(path.join(s.cwd, 'server.jar'))
}

// ------------------------------------------------------------------ registros (SSE)

const clients = new Set()
const ANSI = /\x1b\[[0-9;?]*[A-Za-z]|\x1b\][^\x07]*\x07/g

function push (s, text) {
  const lines = text.replace(ANSI, '').split(/\r?\n/)
  for (const line of lines) {
    if (!line.trim()) continue
    const entry = { t: Date.now(), line }
    s.log.push(entry)
    if (s.log.length > 3000) s.log.shift()
    if (/Done \(|Velocity .* started|ready for connections|Apareció en|Sesión iniciada/.test(line) && s.state === 'iniciando') setState(s, 'encendido')
    broadcast({ type: 'log', id: s.id, ...entry })
  }
}

function setState (s, state) {
  s.state = state
  broadcast({ type: 'state', id: s.id, state })
}

function broadcast (msg) {
  const data = `data: ${JSON.stringify(msg)}\n\n`
  for (const res of clients) res.write(data)
}

// ------------------------------------------------------------------ procesos

function portOpen (port) {
  return new Promise((resolve) => {
    if (!port) return resolve(false)
    const sock = net.connect({ host: '127.0.0.1', port })
    sock.setTimeout(700)
    sock.once('connect', () => { sock.destroy(); resolve(true) })
    sock.once('error', () => resolve(false))
    sock.once('timeout', () => { sock.destroy(); resolve(false) })
  })
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function waitPort (port, ms) {
  const end = Date.now() + ms
  while (Date.now() < end) {
    if (await portOpen(port)) return true
    await sleep(1000)
  }
  return false
}

function runProcess (s, file, args, opts = {}) {
  push(s, `> ${path.basename(file)} ${args.join(' ')}`)
  const p = spawn(file, args, { cwd: opts.cwd || s.cwd, windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'], env: opts.env || process.env })
  p.stdout.on('data', (d) => push(s, d.toString()))
  p.stderr.on('data', (d) => push(s, d.toString()))
  p.on('error', (e) => push(s, `[panel] No se pudo iniciar: ${e.message}`))
  return p
}

async function start (id) {
  const s = services[id]
  if (!s || s.kind === 'task') throw new Error('servicio desconocido')
  if (s.proc) return
  if (!installed(s)) throw new Error(`${s.name} no está instalado. Usa "Instalar / actualizar (setup)".`)
  if (s.port && await portOpen(s.port)) {
    setState(s, 'externo')
    throw new Error(`${s.name} ya está encendido fuera del panel (puerto ${s.port}). Apágalo en su ventana primero.`)
  }
  if (s.kind === 'paper' || s.kind === 'velocity') await prepare()
  const [file, args] = s.cmd()
  s.log.push({ t: Date.now(), line: '' })
  setState(s, 'iniciando')
  s.startedAt = Date.now()
  const env = s.kind === 'bot' ? Object.assign({}, process.env, { PATH: path.dirname(NODE) + path.delimiter + process.env.PATH }) : process.env
  const p = runProcess(s, file, args, { env })
  s.proc = p
  s.wanted = true
  p.on('exit', (code) => {
    push(s, `[panel] Proceso terminado (código ${code}).`)
    s.proc = null
    setState(s, 'apagado')
    watchdog(s)
  })
  if (s.kind === 'db') {
    if (await waitPort(s.port, 30000)) setState(s, 'encendido')
  }
  if (s.kind === 'bot') setTimeout(() => s.proc && s.state === 'iniciando' && setState(s, 'encendido'), 8000)
}

let prepared = 0
function prepare () {
  // Ajustes de Geyser/Floodgate que hace start-all.ps1 (una vez cada 2 minutos como mucho).
  if (!IS_WIN || Date.now() - prepared < 120000) return Promise.resolve()
  prepared = Date.now()
  return new Promise((resolve) => {
    exec(`powershell -NoProfile -ExecutionPolicy Bypass -File "${path.join(ROOT, 'scripts', 'start-all.ps1')}" -PrepareOnly`,
      { cwd: ROOT, windowsHide: true }, (err, out) => {
        if (out && out.includes('PRIMER-ARRANQUE')) push(services.tarea, '[panel] Primer arranque del proxy: cuando cargue todo, apaga y vuelve a encender todo.')
        if (err) push(services.tarea, `[panel] Aviso al preparar Geyser/Floodgate: ${err.message}`)
        resolve()
      })
  })
}

function send (id, command) {
  const s = services[id]
  if (!s || !s.proc) throw new Error('ese servidor no está encendido desde el panel')
  push(s, `> ${command}`)
  s.proc.stdin.write(command + '\n')
}

// Siempre encendido: si un servidor que encendió el panel se cae solo (no lo apagaste tú), se vuelve a encender a
// los 10 s. Si se cae 3 veces en 10 minutos, se deja apagado y se avisa (algo está mal y hay que mirarlo).
function watchdog (s) {
  if (!s.wanted || s.kind === 'task' || s.kind === 'bot') return
  const now = Date.now()
  s.crashes = (s.crashes || []).filter((t) => now - t < 600000)
  s.crashes.push(now)
  if (s.crashes.length > 3) {
    s.wanted = false
    push(services.tarea, `[panel] ${s.name} se cayó 3 veces en 10 minutos: lo dejo apagado. Mira su consola.`)
    return
  }
  push(services.tarea, `[panel] ${s.name} se apagó solo: lo vuelvo a encender en 10 s.`)
  setTimeout(() => { if (s.wanted && !s.proc) start(s.id).catch((e) => push(services.tarea, `[panel] ${e.message}`)) }, 10000)
}

async function stop (id) {
  const s = services[id]
  if (s) s.wanted = false
  if (!s || !s.proc) return
  setState(s, 'apagando')
  const p = s.proc
  if (s.kind === 'paper') send(id, 'stop')
  else if (s.kind === 'velocity') send(id, 'end')
  else if (s.kind === 'db') {
    const admin = path.join(s.cwd, IS_WIN ? 'mariadb-admin.exe' : 'mariadb-admin')
    const sec = secrets()
    runProcess(s, admin, ['-h', '127.0.0.1', `--port=${s.port}`, '-u', 'root', `--password=${sec.dbRootPassword || ''}`, 'shutdown'])
  } else {
    p.kill()
  }
  const end = Date.now() + 60000
  while (s.proc === p && Date.now() < end) await sleep(500)
  if (s.proc === p) {
    push(s, '[panel] No se apagó en 60 s: se fuerza el cierre.')
    p.kill('SIGKILL')
  }
}

let busyAll = false
async function startAll () {
  if (busyAll) throw new Error('ya hay una operación en curso')
  busyAll = true
  try {
    await start('mariadb').catch((e) => push(services.tarea, `[panel] ${e.message}`))
    if (!(await waitPort(dbPort, 30000))) throw new Error('MariaDB no respondió')
    for (const name of Object.keys(CONFIG.servers)) await start(name).catch((e) => push(services.tarea, `[panel] ${e.message}`))
    await sleep(5000)
    await start('proxy').catch((e) => push(services.tarea, `[panel] ${e.message}`))
    if (services['proxy-test']) await start('proxy-test').catch((e) => push(services.tarea, `[panel] ${e.message}`))
  } finally { busyAll = false }
}

async function stopAll () {
  if (busyAll) throw new Error('ya hay una operación en curso')
  busyAll = true
  try {
    if (services.bot) await stop('bot')
    await Promise.all(['proxy', 'proxy-test'].filter((i) => services[i]).map(stop))
    await Promise.all(Object.keys(CONFIG.servers).map(stop))
    await stop('mariadb')
  } finally { busyAll = false }
}

function runTask (label, script, args = []) {
  const s = services.tarea
  if (s.proc) throw new Error('ya hay una tarea corriendo')
  setState(s, 'iniciando')
  push(s, `[panel] ${label}`)
  const p = runProcess(s, 'powershell', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', path.join(ROOT, 'scripts', script), ...args], { cwd: ROOT })
  s.proc = p
  p.on('exit', (code) => {
    push(s, `[panel] ${label}: ${code === 0 ? 'terminado' : 'terminó con error (' + code + ')'}`)
    s.proc = null
    setState(s, 'apagado')
  })
}

// ------------------------------------------------------------------ bot

const BOT_DIR = path.join(RUNTIME, 'bot')
function botTask (task) {
  fs.mkdirSync(path.join(BOT_DIR, 'inbox'), { recursive: true })
  const id = `${new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14)}-${task.action}`
  fs.writeFileSync(path.join(BOT_DIR, 'inbox', `${id}.json`), JSON.stringify(Object.assign({ id }, task)))
  return id
}
function botResults () {
  const dir = path.join(BOT_DIR, 'outbox')
  if (!fs.existsSync(dir)) return []
  return fs.readdirSync(dir).filter((f) => f.endsWith('.json')).sort().reverse().slice(0, 10).map((f) => {
    try { return JSON.parse(fs.readFileSync(path.join(dir, f), 'utf8')) } catch { return null }
  }).filter(Boolean)
}

// ------------------------------------------------------------------ auditoría (BotanicaBot, nivel 1: solo lectura)

const audit = require(path.join(ROOT, 'tools', 'audit', 'audit.js'))
let auditing = false
// Comandos de consola que la auditoría puede usar: solo lectura. Cualquier otro se rechaza.
const AUDIT_COMMANDS = new Set(['tps', 'mspt', 'list', 'plugins', 'version'])
const auditLive = {
  managed: (id) => !!(services[id] && services[id].proc),
  async send (id, cmd, waitMs) {
    if (!AUDIT_COMMANDS.has(cmd)) throw new Error(`comando no permitido para la auditoría: ${cmd}`)
    const s = services[id]
    const t = Date.now()
    send(id, cmd)
    await sleep(waitMs || 1500)
    return s.log.filter((l) => l.t >= t && !l.line.startsWith('> ')).map((l) => l.line)
  },
  procMem (id) {
    const s = services[id]
    if (!IS_WIN || !s || !s.proc) return Promise.resolve(null)
    return new Promise((resolve) => {
      exec(`tasklist /FI "PID eq ${s.proc.pid}" /FO CSV /NH`, { windowsHide: true }, (err, out) => {
        const m = !err && String(out).match(/"([\d.,\s]+) K"/)
        resolve(m ? Number(m[1].replace(/[^\d]/g, '')) * 1024 : null)
      })
    })
  }
}
async function runAudit () {
  if (auditing) throw new Error('ya hay una auditoría en curso')
  auditing = true
  push(services.tarea, '[panel] Auditoría (solo lectura) en curso...')
  try {
    const r = await audit.runAudit({ root: ROOT, live: auditLive })
    const { id } = audit.save(ROOT, r)
    push(services.tarea, `[panel] Auditoría ${id}: ${r.overall}. CRÍTICO ${r.count['CRÍTICO']}, ALTO ${r.count.ALTO}, MEDIO ${r.count.MEDIO}, BAJO ${r.count.BAJO}. ` +
      `Pruebas: ${r.tcount.aprobado} aprobadas, ${r.tcount.fallido} fallidas, ${r.tcount['no verificable']} no verificables. Informe: runtime/audit/reports/${id}.md`)
    broadcast({ type: 'audit' })
  } finally { auditing = false }
}

// ------------------------------------------------------------------ BotanicaBot: analista y constructor (sin IA)

const Builder = require(path.join(ROOT, 'tools', 'bot', 'lib', 'builder.js'))
const Offline = require(path.join(ROOT, 'tools', 'bot', 'lib', 'offline.js'))
const ANALYSIS_DIR = path.join(BOT_DIR, 'analysis')
const safeId = (id) => String(id || '').replace(/[^\w.-]/g, '')

/** Solo estas tareas llegan al bot desde el panel; los valores se comprueban aquí. */
function botTaskFromPanel (b) {
  switch (b.action) {
    case 'analyze': return botTask({ action: 'analyze' })
    case 'hud': return botTask({ action: 'hud' })
    case 'undo': return botTask(b.build ? { action: 'undo', build: safeId(b.build) } : { action: 'undo' })
    case 'construct': {
      if (!Builder.TEMPLATES[b.template]) throw new Error('plantilla desconocida')
      const n = ['x', 'y', 'z'].map((k) => Number(b[k]))
      if (!n.every((v) => Number.isInteger(v) && Math.abs(v) < 30000000)) throw new Error('coordenadas no válidas')
      if (n[1] < -64 || n[1] > 319) throw new Error('la altura y tiene que estar entre -64 y 319')
      const facing = Builder.FACINGS.includes(b.facing) ? b.facing : 'north'
      return botTask({ action: 'construct', template: b.template, x: n[0], y: n[1], z: n[2], facing, dryRun: !!b.dryRun })
    }
    default: throw new Error('tarea no permitida')
  }
}

function latestAnalysis () {
  try {
    const { id } = JSON.parse(fs.readFileSync(path.join(ANALYSIS_DIR, 'latest.json'), 'utf8'))
    const r = JSON.parse(fs.readFileSync(path.join(ANALYSIS_DIR, safeId(id), 'report.json'), 'utf8'))
    return { id: r.id, time: r.time, summary: r.summary, loadedPct: r.loadedPct, stats: r.stats, findings: r.findings, suggestions: r.suggestions }
  } catch { return null }
}

// ------------------------------------------------------------------ acciones rápidas

const ACTIONS = {
  'start-all': () => startAll(),
  'stop-all': () => stopAll(),
  'lobby-saveall': () => send('lobby', 'save-all'),
  'lobby-save': () => send('lobby', 'lobby save'),
  'lobby-build': () => send('lobby', 'lobby build confirm'),
  'parkour-new': () => send('lobby', 'lobby parkour regenerate'),
  'ranks': () => send('proxy', 'networkcore setupranks'),
  'bot-perms': () => send('proxy', `lpv user ${(CONFIG.bot && CONFIG.bot.username) || 'BotanicaBot'} parent set bot`),
  'bot-test': () => botTask({ action: 'test' }),
  'bot-analyze': () => botTask({ action: 'analyze' }),
  'analyze-saved': () => {
    const r = Offline.analyzeSaved(ROOT)
    push(services.tarea, `[panel] Análisis del lobby guardado: ${r.summary}`)
    return r.id
  },
  'audit': () => runAudit(),
  'setup': () => runTask('Instalar / actualizar (setup)', 'setup.ps1'),
  'backup': () => runTask('Copia de seguridad', 'backup.ps1'),
  'restart-survival': () => restartSurvival(),
  'autostart-on': () => autostart(true),
  'autostart-off': () => autostart(false)
}

// Reiniciar solo el Survival: aviso, 10 s y "stop". Al cerrarse, el proxy manda a los jugadores al lobby (no los saca
// de la network) y el panel lo vuelve a encender.
async function restartSurvival () {
  const s = services.survival
  if (!s || !s.proc) throw new Error('el Survival no está encendido desde el panel')
  send('survival', 'say El Survival se reinicia en 10 segundos. Te llevamos al lobby un momento.')
  await sleep(10000)
  await stop('survival')
  await start('survival')
}

// Encender la network sola al prender la PC: un acceso directo en la carpeta Inicio de Windows que abre el panel con
// --auto (enciende todo al abrirse). Sin permisos de administrador; se quita con el otro botón.
function autostart (on) {
  if (!IS_WIN) throw new Error('solo en Windows')
  const lnk = path.join(process.env.APPDATA, 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'Startup', 'Botanic Network.lnk')
  if (!on) {
    fs.rmSync(lnk, { force: true })
    push(services.tarea, '[panel] Ya no se enciende sola al prender la PC.')
    return 'off'
  }
  const bat = path.join(ROOT, 'scripts', 'panel.bat')
  const ps = `$s=(New-Object -ComObject WScript.Shell).CreateShortcut('${lnk.replace(/'/g, "''")}');` +
    `$s.TargetPath='${bat.replace(/'/g, "''")}';$s.Arguments='--auto';$s.WorkingDirectory='${ROOT.replace(/'/g, "''")}';` +
    `$s.WindowStyle=7;$s.Save()`
  exec(`powershell -NoProfile -Command "${ps}"`, { windowsHide: true }, (err) => {
    push(services.tarea, err ? `[panel] No se pudo crear el acceso directo: ${err.message}` : '[panel] Listo: al prender la PC se abre el panel y enciende toda la network.')
  })
  return 'on'
}

// ------------------------------------------------------------------ HTTP

async function status () {
  const out = []
  for (const id of order) {
    const s = services[id]
    let state = s.state
    if (!s.proc && s.port && await portOpen(s.port)) state = 'externo'
    if (!s.proc && state === 'externo' && !(s.port && await portOpen(s.port))) state = 'apagado'
    s.state = state
    out.push({ id, name: s.name, kind: s.kind, port: s.port, state, installed: installed(s), managed: !!s.proc, since: s.startedAt })
  }
  return out
}

function body (req) {
  return new Promise((resolve) => {
    let d = ''
    req.on('data', (c) => { d += c; if (d.length > 1e5) req.destroy() })
    req.on('end', () => { try { resolve(JSON.parse(d || '{}')) } catch { resolve({}) } })
  })
}

// ------------------------------------------------------------------ Botanic Analytics (estadísticas del Survival)
// Lee las tablas que escribe NetworkSurvival (botanic_stats, botanic_transactions…) con el cliente de MariaDB
// que trae la instalación (sin dependencias). La contraseña va por variable de entorno, no en la línea de comandos.
function dbQuery (sql) {
  return new Promise((resolve) => {
    const bin = path.join(RUNTIME, 'mariadb', 'app', 'bin')
    const exe = [IS_WIN ? 'mariadb.exe' : 'mariadb', IS_WIN ? 'mysql.exe' : 'mysql'].map((f) => path.join(bin, f)).find((f) => fs.existsSync(f))
    if (!exe) return resolve({ error: 'No se encontró el cliente de MariaDB en runtime/mariadb' })
    const sec = secrets()
    const args = ['-h', '127.0.0.1', `--port=${dbPort}`, '-u', 'mcn', '--batch', '--default-character-set=utf8mb4', 'minecaft_network', '-e', sql]
    require('child_process').execFile(exe, args, { env: Object.assign({}, process.env, { MYSQL_PWD: sec.dbPassword || '' }), timeout: 15000, windowsHide: true },
      (err, out, errOut) => {
        if (err) return resolve({ error: String(errOut || err.message).trim().split('\n')[0] })
        const lines = out.replace(/\r/g, '').split('\n').filter((l) => l.length)
        if (!lines.length) return resolve({ rows: [] })
        const head = lines[0].split('\t')
        resolve({ rows: lines.slice(1).map((l) => Object.fromEntries(l.split('\t').map((v, i) => [head[i], v === 'NULL' ? null : v]))) })
      })
  })
}

async function survivalStats () {
  const day = Date.now() - 86400000
  const q = {
    // TPS y jugadores de las últimas 24 h, agrupados cada 30 min
    series: `SELECT FLOOR(at/1800000)*1800000 AS t, ROUND(AVG(tps),2) AS tps, MAX(players) AS players FROM botanic_stats WHERE at >= ${day} GROUP BY t ORDER BY t`,
    now: 'SELECT at, tps, mspt, players, memory_mb, chunks, entities FROM botanic_stats ORDER BY at DESC LIMIT 1',
    money: `SELECT ROUND(SUM(CASE WHEN amount > 0 THEN amount ELSE 0 END)) AS entra, ROUND(-SUM(CASE WHEN amount < 0 THEN amount ELSE 0 END)) AS sale, COUNT(*) AS n FROM botanic_transactions WHERE at >= ${day}`,
    types: `SELECT type, COUNT(*) AS n, ROUND(SUM(amount)) AS total FROM botanic_transactions WHERE at >= ${day} GROUP BY type ORDER BY ABS(SUM(amount)) DESC LIMIT 8`,
    top: `SELECT name, ROUND(SUM(amount)) AS total FROM botanic_transactions WHERE at >= ${day} AND amount > 0 GROUP BY uuid, name ORDER BY SUM(amount) DESC LIMIT 5`,
    players: 'SELECT COUNT(*) AS n FROM botanic_players',
    bank: 'SELECT COUNT(*) AS n, ROUND(SUM(balance)) AS total FROM botanic_bank',
    cities: 'SELECT COUNT(*) AS n FROM botanic_cities',
    clans: 'SELECT COUNT(*) AS n FROM botanic_clans'
  }
  const out = {}
  for (const [k, sql] of Object.entries(q)) out[k] = await dbQuery(sql)
  return out
}

function json (res, code, obj) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(JSON.stringify(obj))
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://127.0.0.1:${PORT}`)
  // Protección: solo localhost y con la clave (evita que una página web cualquiera mande órdenes).
  const host = (req.headers.host || '').split(':')[0]
  if (host !== '127.0.0.1' && host !== 'localhost') { res.writeHead(403); return res.end() }
  const key = url.searchParams.get('k') || req.headers['x-panel-key']
  if (key !== TOKEN) { res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' }); return res.end('Clave incorrecta: abre el panel con panel.bat') }

  try {
    if (req.method === 'GET' && url.pathname === '/') {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' })
      return res.end(fs.readFileSync(path.join(__dirname, 'panel.html')))
    }
    if (req.method === 'GET' && url.pathname === '/api/status') return json(res, 200, { services: await status(), busy: busyAll })
    if (req.method === 'GET' && url.pathname === '/api/log') {
      const s = services[url.searchParams.get('id')]
      return json(res, 200, s ? s.log.slice(-1500) : [])
    }
    if (req.method === 'GET' && url.pathname === '/api/bot') {
      let st = null
      try { st = JSON.parse(fs.readFileSync(path.join(BOT_DIR, 'status.json'), 'utf8')) } catch {}
      return json(res, 200, { status: st, results: botResults() })
    }
    if (req.method === 'GET' && url.pathname === '/api/audit') {
      let r = null
      try { r = JSON.parse(fs.readFileSync(path.join(RUNTIME, 'audit', 'latest.json'), 'utf8')) } catch {}
      if (!r) return json(res, 200, { report: null, running: auditing })
      return json(res, 200, { running: auditing, report: { started: r.started, overall: r.overall, count: r.count, tcount: r.tcount, live: r.live, diff: r.diff,
        findings: r.findings.map((f) => ({ sev: f.sev, title: f.title, detail: f.detail, fix: f.fix })) } })
    }
    if (req.method === 'GET' && url.pathname === '/api/audit/report') {
      let md = 'Todavía no hay auditorías.'
      try { md = fs.readFileSync(path.join(RUNTIME, 'audit', 'latest.md'), 'utf8') } catch {}
      res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' })
      return res.end(md)
    }
    if (req.method === 'GET' && url.pathname === '/api/stats') return json(res, 200, await survivalStats())
    if (req.method === 'GET' && url.pathname === '/api/bot/templates') return json(res, 200, { templates: Builder.list() })
    if (req.method === 'GET' && url.pathname === '/api/bot/analysis') return json(res, 200, { report: latestAnalysis() })
    if (req.method === 'GET' && (url.pathname === '/api/bot/analysis/map' || url.pathname === '/api/bot/analysis/report')) {
      const id = safeId(url.searchParams.get('id'))
      const isMap = url.pathname.endsWith('/map')
      const f = path.join(ANALYSIS_DIR, id, isMap ? 'map.png' : 'report.md')
      if (!id || !fs.existsSync(f)) { res.writeHead(404); return res.end() }
      res.writeHead(200, { 'Content-Type': isMap ? 'image/png' : 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' })
      return res.end(fs.readFileSync(f))
    }
    if (req.method === 'POST' && url.pathname === '/api/bot/task') {
      if (!services.bot || services.bot.state === 'apagado') throw new Error('Enciende BotanicaBot primero')
      return json(res, 200, { ok: true, id: botTaskFromPanel(await body(req)) })
    }
    if (req.method === 'GET' && url.pathname === '/api/events') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' })
      res.write(': ok\n\n')
      clients.add(res)
      req.on('close', () => clients.delete(res))
      return
    }
    if (req.method === 'POST' && url.pathname === '/api/service') {
      const b = await body(req)
      if (b.op === 'start') start(b.id).catch((e) => push(services.tarea, `[panel] ${e.message}`))
      else if (b.op === 'stop') stop(b.id)
      else if (b.op === 'restart') stop(b.id).then(() => start(b.id)).catch((e) => push(services.tarea, `[panel] ${e.message}`))
      else if (b.op === 'send') send(b.id, String(b.command || '').slice(0, 500))
      else throw new Error('operación desconocida')
      return json(res, 200, { ok: true })
    }
    if (req.method === 'POST' && url.pathname === '/api/action') {
      const b = await body(req)
      const fn = ACTIONS[b.action]
      if (!fn) throw new Error('acción desconocida')
      const r = fn()
      if (r && r.catch) r.catch((e) => push(services.tarea, `[panel] ${e.message}`))
      return json(res, 200, { ok: true, result: typeof r === 'string' ? r : undefined })
    }
    res.writeHead(404); res.end()
  } catch (e) {
    json(res, 400, { ok: false, error: e.message })
  }
})

server.listen(PORT, '127.0.0.1', () => {
  const link = `http://127.0.0.1:${PORT}/?k=${TOKEN}`
  console.log('')
  console.log('  Panel de Botanic Network')
  console.log(`  ${link}`)
  console.log('')
  console.log('  Deja esta ventana abierta (puedes minimizarla). Al cerrarla, el panel apaga los servidores que encendió.')
  if (IS_WIN && !process.env.PANEL_NO_BROWSER) exec(`start "" "${link}"`)
  if (process.argv.includes('--auto')) {
    console.log('  --auto: enciendo toda la network en 30 s (espera a que la PC termine de arrancar).')
    setTimeout(() => startAll().catch((e) => push(services.tarea, `[panel] ${e.message}`)), 30000)
  }
})
server.on('error', (e) => {
  console.error(e.code === 'EADDRINUSE' ? `El puerto ${PORT} está ocupado: ¿ya hay un panel abierto?` : e.message)
  process.exit(1)
})

let exiting = false
async function shutdown () {
  if (exiting) return
  exiting = true
  console.log('Apagando los servidores encendidos desde el panel...')
  // Todo a la vez: si Windows cierra la ventana, solo hay unos segundos.
  for (const s of Object.values(services)) {
    if (!s.proc) continue
    try {
      if (s.kind === 'paper') s.proc.stdin.write('stop\n')
      else if (s.kind === 'velocity') s.proc.stdin.write('end\n')
      else if (s.kind === 'bot' || s.kind === 'task') s.proc.kill()
    } catch {}
  }
  const end = Date.now() + 45000
  while (Date.now() < end && Object.values(services).some((s) => s.proc && s.kind !== 'db')) await sleep(500)
  try { await stop('mariadb') } catch {}
  process.exit(0)
}
process.on('SIGINT', shutdown)
process.on('SIGTERM', shutdown)
process.on('SIGHUP', shutdown)
process.on('SIGBREAK', shutdown)
