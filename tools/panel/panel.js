/*
 * Panel de control de Botanic Network (tipo hosting).
 *
 * Este proceso corre oculto (sin ventanas) y enciende, apaga y vigila todo: MariaDB, los servidores Paper, el proxy,
 * el proxy de pruebas, el bot y el túnel de playit. Guarda sus consolas y lo muestra todo en el navegador:
 *   http://127.0.0.1:<puerto>/   (entrar con usuario y contraseña, o con el enlace del dueño: scripts\abrir-panel.vbs)
 *
 * Cuentas y roles (lib/auth.js), CPU/RAM (lib/metrics.js), jugadores (lib/slp.js), archivos (lib/files.js),
 * tareas programadas (lib/scheduler.js). Sin dependencias: solo Node.js (el portátil que instala setup.bat).
 */
'use strict'

const http = require('http')
const fs = require('fs')
const path = require('path')
const net = require('net')
const crypto = require('crypto')
const { spawn, exec, execFile } = require('child_process')
const { Auth, ROLES, ROLE_NAMES, can } = require('./lib/auth')
const { Metrics } = require('./lib/metrics')
const { ping } = require('./lib/slp')
const { Files, PAYMENT } = require('./lib/files')
const { Scheduler } = require('./lib/scheduler')

const ROOT = path.resolve(__dirname, '..', '..')
const RUNTIME = path.join(ROOT, 'runtime')
const PANEL_DIR = path.join(RUNTIME, 'panel')
const CONFIG = JSON.parse(fs.readFileSync(path.join(ROOT, 'network.config.json'), 'utf8').replace(/^﻿/, ''))
const IS_WIN = process.platform === 'win32'
const NODE = IS_WIN ? path.join(RUNTIME, 'node', 'node.exe') : process.execPath
fs.mkdirSync(PANEL_DIR, { recursive: true })

// Ajustes del panel que cambia el dueño desde la página (runtime/panel/settings.json).
const SETTINGS_FILE = path.join(PANEL_DIR, 'settings.json')
function readSettings () {
  let s = {}
  try { s = JSON.parse(fs.readFileSync(SETTINGS_FILE, 'utf8')) } catch {}
  return Object.assign({ remote: false, javaAddress: '', bedrockAddress: '', bedrockPort: '' }, s)
}
let settings = readSettings()
function saveSettings () { fs.writeFileSync(SETTINGS_FILE, JSON.stringify(settings, null, 2)) }

const PORT = Number(process.env.PANEL_PORT || (CONFIG.panel && CONFIG.panel.port) || 8090)
// Enlace del dueño: entra sin contraseña. Cambia en cada arranque y solo se guarda en esta PC.
const TOKEN = crypto.randomBytes(24).toString('hex')

// Banderas recomendadas por PaperMC (Aikar). Las mismas que scripts/start-all.ps1.
const AIKAR = ('-XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 -XX:+UnlockExperimentalVMOptions ' +
  '-XX:+DisableExplicitGC -XX:+AlwaysPreTouch -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 ' +
  '-XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 ' +
  '-XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 ' +
  '-XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1').split(' ')
const PROXY_FLAGS = '-XX:+UseG1GC -XX:G1HeapRegionSize=4M -XX:+UnlockExperimentalVMOptions -XX:+ParallelRefProcEnabled -XX:+AlwaysPreTouch'.split(' ')

// ------------------------------------------------------------------ actividad (quién hizo qué)

const ACTIVITY = path.join(PANEL_DIR, 'activity.jsonl')
function activity (user, what) {
  const e = { t: Date.now(), user: user || 'sistema', what }
  try { fs.appendFileSync(ACTIVITY, JSON.stringify(e) + '\n') } catch {}
  broadcast({ type: 'activity', ...e })
}
function readActivity (n = 300) {
  try {
    return fs.readFileSync(ACTIVITY, 'utf8').trim().split('\n').slice(-n).reverse().map((l) => { try { return JSON.parse(l) } catch { return null } }).filter(Boolean)
  } catch { return [] }
}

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
  name: 'Base de datos', kind: 'db', port: dbPort, memory: null,
  cwd: path.join(RUNTIME, 'mariadb', 'app', 'bin'),
  cmd: () => [path.join(RUNTIME, 'mariadb', 'app', 'bin', IS_WIN ? 'mariadbd.exe' : 'mariadbd'),
    [`--datadir=${path.join(RUNTIME, 'mariadb', 'data')}`, `--port=${dbPort}`, '--bind-address=127.0.0.1', '--console']]
})
for (const [name, srv] of Object.entries(CONFIG.servers)) {
  def(name, {
    name: name.charAt(0).toUpperCase() + name.slice(1), kind: 'paper', port: Number(srv.port), memory: srv.memory,
    cwd: path.join(RUNTIME, name),
    cmd: () => ['java', [`-Xms${srv.memory}`, `-Xmx${srv.memory}`, ...AIKAR, '-jar', 'server.jar', '--nogui']]
  })
}
def('proxy', {
  name: 'Proxy', kind: 'velocity', port: Number(CONFIG.proxy.port), memory: CONFIG.proxy.memory,
  cwd: path.join(RUNTIME, 'proxy'),
  cmd: () => ['java', [`-Xms${CONFIG.proxy.memory}`, `-Xmx${CONFIG.proxy.memory}`, ...PROXY_FLAGS, '-jar', 'server.jar']]
})
if (CONFIG.testProxy && CONFIG.testProxy.enabled) {
  def('proxy-test', {
    name: 'Proxy de pruebas', kind: 'velocity', port: Number(CONFIG.testProxy.port), memory: CONFIG.testProxy.memory,
    cwd: path.join(RUNTIME, 'proxy-test'),
    cmd: () => ['java', [`-Xms${CONFIG.testProxy.memory}`, `-Xmx${CONFIG.testProxy.memory}`, '-XX:+UseG1GC', '-jar', 'server.jar']]
  })
  def('bot', {
    name: 'BotanicaBot', kind: 'bot', port: null,
    cwd: path.join(ROOT, 'tools', 'bot'),
    cmd: () => [NODE, ['bot.js']]
  })
}
// Túnel de playit.gg (la dirección pública). Usa el lanzador que dejó la instalación en runtime/playit.
const PLAYIT_DIR = path.join(RUNTIME, 'playit')
def('playit', {
  name: 'Túnel playit', kind: 'tunnel', port: null,
  cwd: PLAYIT_DIR,
  cmd: () => IS_WIN ? [process.env.ComSpec || 'cmd.exe', ['/d', '/c', path.join(PLAYIT_DIR, 'playitd.cmd')]] : ['sh', [path.join(PLAYIT_DIR, 'playitd.sh')]]
})
def('tarea', { name: 'Tareas', kind: 'task', port: null, cwd: ROOT, cmd: null })

const GAME = (s) => s.kind === 'paper' || s.kind === 'velocity'

function installed (s) {
  if (s.kind === 'task') return true
  if (s.kind === 'db') return fs.existsSync(s.cmd()[0])
  if (s.kind === 'bot') return fs.existsSync(path.join(s.cwd, 'node_modules', 'mineflayer'))
  if (s.kind === 'tunnel') return fs.existsSync(path.join(s.cwd, IS_WIN ? 'playitd.cmd' : 'playitd.sh'))
  return fs.existsSync(path.join(s.cwd, 'server.jar'))
}

// ------------------------------------------------------------------ registros (SSE)

const clients = new Set()
const ANSI = /\x1b\[[0-9;?]*[A-Za-z]|\x1b\][^\x07]*\x07/g
// La consola de playit puede mostrar su clave: nunca sale del panel.
const REDACT = /(secret[_-]?key|agent[_-]?key|secret)\s*[:=]\s*["']?[0-9a-f]{20,}["']?/ig

function push (s, text) {
  const lines = text.replace(ANSI, '').split(/\r?\n/)
  for (let line of lines) {
    if (!line.trim()) continue
    line = line.replace(REDACT, '$1=***')
    const entry = { t: Date.now(), line }
    s.log.push(entry)
    if (s.log.length > 3000) s.log.shift()
    if (/Done \(|Velocity .* started|ready for connections|Apareció en|Sesión iniciada|tunnel running|connected to|playit connected/i.test(line) && s.state === 'iniciando') setState(s, 'encendido')
    broadcast({ type: 'log', id: s.id, ...entry })
  }
}

function setState (s, state) {
  s.state = state
  broadcast({ type: 'state', id: s.id, state })
}

function broadcast (msg) {
  const data = `data: ${JSON.stringify(msg)}\n\n`
  for (const c of clients) c.res.write(data)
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

// Cierra un proceso y todos sus hijos (en Windows, "cmd /c" deja vivo al hijo si solo se cierra cmd).
function killTree (p) {
  if (!p || p.exitCode !== null) return
  if (IS_WIN) execFile('taskkill', ['/PID', String(p.pid), '/T', '/F'], { windowsHide: true }, () => {})
  else p.kill('SIGKILL')
}

function runProcess (s, file, args, opts = {}) {
  push(s, `> ${path.basename(file)} ${args.filter((a) => !/password/i.test(a)).join(' ')}`)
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
  if (!installed(s)) throw new Error(`${s.name} no está instalado.`)
  if (s.port && await portOpen(s.port)) {
    setState(s, 'externo')
    throw new Error(`${s.name} ya está encendido fuera del panel (puerto ${s.port}). Usa "Apagar" en su tarjeta para cerrarlo bien y luego enciéndelo aquí.`)
  }
  if (GAME(s)) await prepare()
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
    if (s.proc === p) s.proc = null
    s.startedAt = null
    setState(s, 'apagado')
    metrics.forget(s.id)
    watchdog(s)
  })
  if (s.kind === 'db') {
    if (await waitPort(s.port, 30000)) setState(s, 'encendido')
  }
  if (s.kind === 'bot' || s.kind === 'tunnel') setTimeout(() => s.proc === p && s.state === 'iniciando' && setState(s, 'encendido'), 8000)
}

let prepared = 0
function prepare () {
  // Ajustes de Geyser/Floodgate que hace start-all.ps1 (una vez cada 2 minutos como mucho).
  if (!IS_WIN || Date.now() - prepared < 120000) return Promise.resolve()
  prepared = Date.now()
  return new Promise((resolve) => {
    execFile('powershell', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', path.join(ROOT, 'scripts', 'start-all.ps1'), '-PrepareOnly'],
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
  if (!GAME(s)) throw new Error('ese servicio no tiene consola de comandos')
  push(s, `> ${command}`)
  s.proc.stdin.write(command + '\n')
}

// Siempre encendido: si algo que encendió el panel se cae solo (no lo apagaste tú), se vuelve a encender a los 10 s.
// Si se cae 3 veces en 10 minutos, se deja apagado y se avisa (algo está mal y hay que mirarlo).
function watchdog (s) {
  if (!s.wanted || s.kind === 'task') return
  const now = Date.now()
  s.crashes = (s.crashes || []).filter((t) => now - t < 600000)
  s.crashes.push(now)
  if (s.crashes.length > 3) {
    s.wanted = false
    push(services.tarea, `[panel] ${s.name} se cayó 3 veces en 10 minutos: lo dejo apagado. Mira su consola.`)
    activity('sistema', `${s.name} se cayó 3 veces en 10 minutos y se quedó apagado`)
    return
  }
  push(services.tarea, `[panel] ${s.name} se apagó solo: lo vuelvo a encender en 10 s.`)
  activity('sistema', `${s.name} se apagó solo; se vuelve a encender`)
  setTimeout(() => { if (s.wanted && !s.proc) start(s.id).catch((e) => push(services.tarea, `[panel] ${e.message}`)) }, 10000)
}

function dbShutdown (s) {
  const admin = path.join(s.cwd, IS_WIN ? 'mariadb-admin.exe' : 'mariadb-admin')
  const sec = secrets()
  const p = spawn(admin, ['-h', '127.0.0.1', `--port=${s.port}`, '-u', 'root', 'shutdown'],
    { cwd: s.cwd, windowsHide: true, env: Object.assign({}, process.env, { MYSQL_PWD: sec.dbRootPassword || '' }) })
  p.stdout.on('data', (d) => push(s, d.toString()))
  p.stderr.on('data', (d) => push(s, d.toString()))
  p.on('error', (e) => push(s, `[panel] ${e.message}`))
  return new Promise((resolve) => p.on('exit', resolve))
}

async function stop (id) {
  const s = services[id]
  if (s) s.wanted = false
  if (!s) return
  // Encendido fuera del panel: solo la base de datos se puede cerrar bien desde aquí (con mariadb-admin).
  if (!s.proc) {
    if (s.kind === 'db' && s.state === 'externo') {
      setState(s, 'apagando')
      await dbShutdown(s)
      if (!(await waitGone(s.port, 30000))) push(s, '[panel] La base de datos externa no se cerró. Ciérrala a mano.')
      setState(s, (await portOpen(s.port)) ? 'externo' : 'apagado')
    }
    return
  }
  setState(s, 'apagando')
  const p = s.proc
  if (s.kind === 'paper') send(id, 'stop')
  else if (s.kind === 'velocity') send(id, 'end')
  else if (s.kind === 'db') dbShutdown(s)
  else killTree(p)
  const end = Date.now() + 60000
  while (s.proc === p && Date.now() < end) await sleep(500)
  if (s.proc === p) {
    push(s, '[panel] No se apagó en 60 s: se fuerza el cierre.')
    killTree(p)
  }
}

async function waitGone (port, ms) {
  const end = Date.now() + ms
  while (Date.now() < end) {
    if (!(await portOpen(port))) return true
    await sleep(1000)
  }
  return false
}

let busyAll = false
async function startAll () {
  if (busyAll) throw new Error('ya hay una operación en curso')
  busyAll = true
  try {
    if (services.mariadb.state !== 'externo') await start('mariadb').catch((e) => push(services.tarea, `[panel] ${e.message}`))
    if (!(await waitPort(dbPort, 30000))) throw new Error('MariaDB no respondió')
    for (const name of Object.keys(CONFIG.servers)) await start(name).catch((e) => push(services.tarea, `[panel] ${e.message}`))
    await sleep(5000)
    await start('proxy').catch((e) => push(services.tarea, `[panel] ${e.message}`))
    if (services['proxy-test']) await start('proxy-test').catch((e) => push(services.tarea, `[panel] ${e.message}`))
    if (installed(services.playit)) await start('playit').catch((e) => push(services.tarea, `[panel] ${e.message}`))
  } finally { busyAll = false }
}

async function stopAll () {
  if (busyAll) throw new Error('ya hay una operación en curso')
  busyAll = true
  try {
    await stop('playit')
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
  const p = runProcess(s, 'powershell', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', path.join(ROOT, 'scripts', script), ...args], { cwd: ROOT })
  s.proc = p
  p.on('exit', (code) => {
    push(s, `[panel] ${label}: ${code === 0 ? 'terminado' : 'terminó con error (' + code + ')'}`)
    s.proc = null
    setState(s, 'apagado')
  })
}

// ------------------------------------------------------------------ métricas y jugadores

const metrics = new Metrics(() => order.map((id) => services[id]).filter((s) => s.proc).map((s) => ({ id: s.id, pid: s.proc.pid })))
const players = {} // id -> { online, max, sample, t }
async function pollPlayers () {
  for (const s of Object.values(services)) {
    if (s.kind !== 'paper') continue
    if (s.state !== 'encendido' && s.state !== 'externo') { delete players[s.id]; continue }
    const r = await ping(s.port)
    if (r) players[s.id] = Object.assign(r, { t: Date.now() })
  }
}
setInterval(() => pollPlayers().catch(() => {}), 10000)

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

// ------------------------------------------------------------------ acciones rápidas (Herramientas)

const ACTIONS = {
  'start-all': { perm: 'servidor.encender', label: 'Encender todo', fn: () => startAll() },
  'stop-all': { perm: 'servidor.apagar', label: 'Apagar todo', fn: () => stopAll() },
  'restart-survival': { perm: 'servidor.reiniciar', label: 'Reiniciar Survival (jugadores al lobby)', fn: () => restartSurvival() },
  'lobby-saveall': { perm: 'herramientas', label: 'Guardar lobby', fn: () => send('lobby', 'save-all') },
  'lobby-save': { perm: 'herramientas', label: 'lobby save', fn: () => send('lobby', 'lobby save') },
  'lobby-build': { perm: 'herramientas', label: 'lobby build', fn: () => send('lobby', 'lobby build confirm') },
  'parkour-new': { perm: 'herramientas', label: 'Pista nueva de parkour', fn: () => send('lobby', 'lobby parkour regenerate') },
  'ranks': { perm: 'usuarios', label: 'Aplicar rangos (setupranks)', fn: () => send('proxy', 'networkcore setupranks') },
  'bot-perms': { perm: 'usuarios', label: 'Rango BOT a BotanicaBot', fn: () => send('proxy', `lpv user ${(CONFIG.bot && CONFIG.bot.username) || 'BotanicaBot'} parent set bot`) },
  'bot-test': { perm: 'herramientas', label: 'Probar el lobby con el bot', fn: () => botTask({ action: 'test' }) },
  'bot-analyze': { perm: 'herramientas', label: 'Analizar el lobby', fn: () => botTask({ action: 'analyze' }) },
  'analyze-saved': {
    perm: 'herramientas',
    label: 'Analizar el lobby guardado',
    fn: () => {
      const r = Offline.analyzeSaved(ROOT)
      push(services.tarea, `[panel] Análisis del lobby guardado: ${r.summary}`)
      return r.id
    }
  },
  'audit': { perm: 'herramientas', label: 'Auditar la network', fn: () => runAudit() },
  'setup': { perm: 'instalar', label: 'Instalar / actualizar (setup)', fn: () => runTask('Instalar / actualizar (setup)', 'setup.ps1') },
  'backup': { perm: 'copias', label: 'Copia de seguridad', fn: () => runTask('Copia de seguridad', 'backup.ps1') },
  'autostart-on': { perm: 'ajustes', label: 'Encender al prender la PC', fn: () => autostart(true) },
  'autostart-off': { perm: 'ajustes', label: 'No encender al prender la PC', fn: () => autostart(false) },
  'panel-exit': { perm: 'ajustes', label: 'Cerrar el panel (apaga todo)', fn: () => { setTimeout(shutdown, 500) } }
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

async function restartService (id) {
  const s = services[id]
  if (id === 'survival') return restartSurvival()
  if (s && s.kind === 'paper' && s.proc) { send(id, 'say Este servidor se reinicia en 10 segundos.'); await sleep(10000) }
  await stop(id)
  await start(id)
}

// Encender la network sola al prender la PC: un acceso directo en la carpeta Inicio de Windows que abre el panel
// oculto (scripts\panel-oculto.vbs --auto). Deja también "Panel Botanic" en el escritorio para abrirlo.
// Sin permisos de administrador; se quita con el otro botón.
function shortcut (lnk, target, args, workdir) {
  const q = (v) => String(v).replace(/'/g, "''")
  const ps = `$s=(New-Object -ComObject WScript.Shell).CreateShortcut('${q(lnk)}');$s.TargetPath='${q(target)}';` +
    `$s.Arguments='${q(args)}';$s.WorkingDirectory='${q(workdir)}';$s.IconLocation='${q(path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'shell32.dll'))},13';$s.Save()`
  return new Promise((resolve, reject) => execFile('powershell', ['-NoProfile', '-NonInteractive', '-Command', ps], { windowsHide: true }, (err) => err ? reject(err) : resolve()))
}
async function autostart (on) {
  if (!IS_WIN) throw new Error('solo en Windows')
  const startup = path.join(process.env.APPDATA, 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'Startup')
  const lnk = path.join(startup, 'Botanic Network.lnk')
  if (!on) {
    fs.rmSync(lnk, { force: true })
    push(services.tarea, '[panel] Ya no se enciende sola al prender la PC.')
    return 'off'
  }
  const wscript = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'wscript.exe')
  await shortcut(lnk, wscript, `"${path.join(ROOT, 'scripts', 'panel-oculto.vbs')}" --auto`, ROOT)
  // playit ahora lo enciende el panel: el acceso directo viejo abriría una segunda copia en otra ventana.
  fs.rmSync(path.join(startup, 'Botanic playit.lnk'), { force: true })
  const desktop = path.join(process.env.USERPROFILE || '', 'Desktop')
  const oneDrive = process.env.OneDrive ? path.join(process.env.OneDrive, 'Escritorio') : null
  const deskDir = [oneDrive, oneDrive && path.join(process.env.OneDrive, 'Desktop'), desktop].find((d) => d && fs.existsSync(d))
  if (deskDir) await shortcut(path.join(deskDir, 'Panel Botanic.lnk'), wscript, `"${path.join(ROOT, 'scripts', 'abrir-panel.vbs')}"`, ROOT).catch(() => {})
  push(services.tarea, '[panel] Listo: al prender la PC se abre el panel (oculto) y enciende toda la network. Para verlo usa "Panel Botanic" en el escritorio.')
  return 'on'
}

// ------------------------------------------------------------------ copias de seguridad

const BACKUPS = path.join(ROOT, 'backups')
const sizeCache = new Map()
function dirSize (p) {
  const st = fs.statSync(p)
  if (!st.isDirectory()) return st.size
  const key = p + ':' + st.mtimeMs
  if (sizeCache.has(key)) return sizeCache.get(key)
  let total = 0
  const walk = (d) => {
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const f = path.join(d, e.name)
      try { if (e.isDirectory()) walk(f); else total += fs.statSync(f).size } catch {}
    }
  }
  walk(p)
  sizeCache.set(key, total)
  return total
}
function listBackups () {
  if (!fs.existsSync(BACKUPS)) return []
  return fs.readdirSync(BACKUPS, { withFileTypes: true }).map((e) => {
    const f = path.join(BACKUPS, e.name)
    let size = null; let mtime = 0
    try { mtime = fs.statSync(f).mtimeMs; size = dirSize(f) } catch {}
    return { name: e.name, dir: e.isDirectory(), size, mtime }
  }).sort((a, b) => b.mtime - a.mtime)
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

// ------------------------------------------------------------------ permisos de consola

// Solo el dueño: dar OP o cambiar permisos/rangos.
const OWNER_ONLY = /^(op|deop|lp|lpv|lpb|luckperms|luckpermsvelocity|perm|perms|permissions|networkcore\s+setupranks)\b/i
// Comandos de moderación para el rol Moderador.
const MOD_OK = new Set(['list', 'say', 'kick', 'ban', 'tempban', 'unban', 'pardon', 'ban-ip', 'pardon-ip', 'mute', 'tempmute', 'unmute',
  'warn', 'tps', 'mspt', 'broadcast', 'bc', 'alert', 'tell', 'msg', 'w', 'jail', 'unjail', 'history', 'seen', 'whois', 'banlist', 'checkban'])
function commandAllowed (role, cmd) {
  if (role === 'dueno') return true
  if (OWNER_ONLY.test(cmd)) return false
  if (can(role, 'consola.todo')) return true
  return can(role, 'consola.moderar') && MOD_OK.has(cmd.split(/\s+/)[0].toLowerCase())
}

// ------------------------------------------------------------------ HTTP

const auth = new Auth(PANEL_DIR)
const files = new Files(RUNTIME)
const scheduler = new Scheduler(PANEL_DIR, async (t) => {
  if (t.action === 'restart') await restartService(t.service)
  else if (t.action === 'restart-survival') await restartSurvival()
  else if (t.action === 'backup') runTask('Copia de seguridad (programada)', 'backup.ps1')
  else if (t.action === 'command') send(t.service, t.command)
}, (msg) => { push(services.tarea, `[panel] ${msg}`); activity('programador', msg) })

async function status () {
  const cur = metrics.snapshot().current
  const out = []
  for (const id of order) {
    const s = services[id]
    let state = s.state
    if (!s.proc && s.port && state !== 'apagando' && await portOpen(s.port)) state = 'externo'
    if (!s.proc && state === 'externo' && !(s.port && await portOpen(s.port))) state = 'apagado'
    s.state = state
    out.push({
      id, name: s.name, kind: s.kind, port: s.port, state, installed: installed(s), managed: !!s.proc, since: s.startedAt,
      memory: s.memory || null, usage: s.proc ? (cur[id] || null) : null, players: players[id] || null
    })
  }
  return out
}

function body (req) {
  return new Promise((resolve) => {
    let d = ''
    req.on('data', (c) => { d += c; if (d.length > 3e6) req.destroy() })
    req.on('end', () => { try { resolve(JSON.parse(d || '{}')) } catch { resolve({}) } })
  })
}

function json (res, code, obj) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(JSON.stringify(obj))
}

function cookies (req) {
  const out = {}
  for (const part of String(req.headers.cookie || '').split(';')) {
    const i = part.indexOf('=')
    if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim())
  }
  return out
}
const COOKIE = 'botanic_panel'
const setCookie = (res, id, maxAge) => res.setHeader('Set-Cookie', `${COOKIE}=${id}; HttpOnly; SameSite=Strict; Path=/; Max-Age=${maxAge}`)

class Denied extends Error {}
function need (sess, perm) { if (!sess || !can(sess.role, perm)) throw new Denied('No tienes permiso para esto.') }

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://panel')
  const ip = req.socket.remoteAddress
  res.setHeader('X-Frame-Options', 'DENY')
  res.setHeader('X-Content-Type-Options', 'nosniff')
  res.setHeader('Referrer-Policy', 'no-referrer')
  // Sin acceso remoto, solo se aceptan nombres locales (evita que una página web cualquiera hable con el panel).
  const host = (req.headers.host || '').replace(/:\d+$/, '').replace(/^\[|\]$/g, '')
  const hostOk = host === '127.0.0.1' || host === 'localhost' || (settings.remote && (host === tailscaleIp() || /\.ts\.net$/i.test(host)))
  if (!hostOk) { res.writeHead(403); return res.end() }
  if (req.method === 'POST' && req.headers.origin) {
    let oh = ''
    try { oh = new URL(req.headers.origin).host } catch {}
    if (oh !== req.headers.host) { res.writeHead(403); return res.end() }
  }

  const sid = cookies(req)[COOKIE]
  const sess = auth.get(sid)
  const who = sess ? sess.user : null

  try {
    // Enlace del dueño (scripts\abrir-panel.vbs): crea la sesión y quita la clave de la barra de direcciones.
    if (req.method === 'GET' && url.pathname === '/' && url.searchParams.get('k')) {
      const k = url.searchParams.get('k')
      if (k.length === TOKEN.length && crypto.timingSafeEqual(Buffer.from(k), Buffer.from(TOKEN))) {
        const { id } = auth.newSession('Dueño (esta PC)', 'dueno', ip)
        setCookie(res, id, 12 * 3600)
        activity('Dueño (esta PC)', 'Entró al panel con el enlace de esta PC')
      }
      res.writeHead(302, { Location: '/' })
      return res.end()
    }
    if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-store',
        'Content-Security-Policy': "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'"
      })
      return res.end(fs.readFileSync(path.join(__dirname, 'panel.html')))
    }
    if (req.method === 'POST' && url.pathname === '/api/login') {
      const b = await body(req)
      const { id, session } = auth.login(b.user, b.password, ip)
      setCookie(res, id, 12 * 3600)
      activity(session.user, `Entró al panel${ip && !/^(::1|127\.|::ffff:127\.)/.test(ip) ? ' desde ' + ip : ''}`)
      return json(res, 200, { ok: true })
    }

    if (!sess) return json(res, 401, { ok: false, error: 'Inicia sesión.', login: true })
    // Las órdenes llevan la clave de la sesión en una cabecera: otra página no la puede poner.
    if (req.method === 'POST' && req.headers['x-csrf'] !== sess.csrf) return json(res, 403, { ok: false, error: 'Sesión caducada: recarga la página.' })

    if (req.method === 'GET' && url.pathname === '/api/me') {
      const perms = Object.fromEntries(['ver', 'consola.ver', 'servidor.reiniciar', 'consola.moderar', 'servidor.encender', 'servidor.apagar', 'consola.todo',
        'archivos.ver', 'archivos.editar', 'copias', 'tareas', 'actividad', 'herramientas', 'usuarios', 'instalar', 'ajustes'].map((p) => [p, can(sess.role, p)]))
      return json(res, 200, { user: sess.user, role: sess.role, roleName: ROLE_NAMES[sess.role], csrf: sess.csrf, perms, account: !!auth.find(sess.user), hasUsers: auth.users.length > 0 })
    }
    if (req.method === 'POST' && url.pathname === '/api/logout') {
      auth.logout(sid)
      setCookie(res, '', 0)
      return json(res, 200, { ok: true })
    }
    if (req.method === 'POST' && url.pathname === '/api/me/password') {
      const b = await body(req)
      if (!auth.find(sess.user)) throw new Error('Esta sesión no tiene cuenta propia.')
      auth.login(sess.user, b.current, ip)
      auth.update(sess.user, { password: b.password })
      activity(who, 'Cambió su contraseña')
      return json(res, 200, { ok: true })
    }

    // ---- ver
    if (req.method === 'GET' && url.pathname === '/api/status') {
      need(sess, 'ver')
      const m = metrics.snapshot()
      return json(res, 200, {
        services: await status(), busy: busyAll,
        system: { cores: m.cores, totalMem: m.totalMem, uptime: m.uptime, host: m.host, disk: m.disk, now: m.system[m.system.length - 1] || null },
        addresses: { java: settings.javaAddress, bedrock: settings.bedrockAddress, bedrockPort: settings.bedrockPort }
      })
    }
    if (req.method === 'GET' && url.pathname === '/api/metrics') { need(sess, 'ver'); return json(res, 200, metrics.snapshot()) }
    if (req.method === 'GET' && url.pathname === '/api/log') {
      need(sess, 'consola.ver')
      const s = services[url.searchParams.get('id')]
      return json(res, 200, s ? s.log.slice(-1500) : [])
    }
    if (req.method === 'GET' && url.pathname === '/api/events') {
      need(sess, 'consola.ver')
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' })
      res.write(': ok\n\n')
      const c = { res, sid }
      clients.add(c)
      req.on('close', () => clients.delete(c))
      return
    }
    if (req.method === 'GET' && url.pathname === '/api/players') { need(sess, 'ver'); return json(res, 200, { players }) }

    // ---- servidores y consola
    if (req.method === 'POST' && url.pathname === '/api/service') {
      const b = await body(req)
      const s = services[b.id]
      if (!s || s.kind === 'task') throw new Error('servicio desconocido')
      if (b.op === 'start') {
        need(sess, s.kind === 'paper' ? 'servidor.reiniciar' : 'servidor.encender')
        activity(who, `Encendió ${s.name}`)
        start(b.id).catch((e) => push(services.tarea, `[panel] ${e.message}`))
      } else if (b.op === 'stop') {
        need(sess, 'servidor.apagar')
        activity(who, `Apagó ${s.name}`)
        stop(b.id)
      } else if (b.op === 'restart') {
        need(sess, s.kind === 'paper' ? 'servidor.reiniciar' : 'servidor.encender')
        activity(who, `Reinició ${s.name}`)
        restartService(b.id).catch((e) => push(services.tarea, `[panel] ${e.message}`))
      } else if (b.op === 'kill') {
        need(sess, 'servidor.apagar')
        if (!s.proc) throw new Error('no está encendido desde el panel')
        s.wanted = false
        activity(who, `Forzó el cierre de ${s.name}`)
        push(s, `[panel] Cierre forzado por ${who}.`)
        killTree(s.proc)
      } else if (b.op === 'send') {
        need(sess, 'consola.moderar')
        const cmd = String(b.command || '').replace(/^\//, '').trim().slice(0, 500)
        if (!cmd) throw new Error('Escribe un comando.')
        if (!commandAllowed(sess.role, cmd)) throw new Denied('Tu rol no puede usar ese comando.')
        send(b.id, cmd)
        activity(who, `Consola de ${s.name}: ${cmd}`)
      } else throw new Error('operación desconocida')
      return json(res, 200, { ok: true })
    }
    if (req.method === 'POST' && url.pathname === '/api/action') {
      const b = await body(req)
      const a = ACTIONS[b.action]
      if (!a) throw new Error('acción desconocida')
      need(sess, a.perm)
      activity(who, a.label)
      const r = a.fn()
      if (r && r.catch) r.catch((e) => push(services.tarea, `[panel] ${e.message}`))
      return json(res, 200, { ok: true, result: typeof r === 'string' ? r : undefined })
    }

    // ---- archivos
    if (req.method === 'GET' && url.pathname === '/api/files') { need(sess, 'archivos.ver'); return json(res, 200, files.list(url.searchParams.get('path'))) }
    if (req.method === 'GET' && url.pathname === '/api/files/read') { need(sess, 'archivos.ver'); return json(res, 200, files.read(url.searchParams.get('path'), sess.role)) }
    if (req.method === 'POST' && url.pathname === '/api/files/write') {
      need(sess, 'archivos.editar')
      const b = await body(req)
      const r = files.write(b.path, b.text, b.mtime, sess.role)
      activity(who, `Editó ${r.path}`)
      return json(res, 200, Object.assign({ ok: true }, r))
    }
    if (req.method === 'GET' && url.pathname === '/api/files/download') {
      need(sess, 'archivos.ver')
      const f = files.stream(url.searchParams.get('path'))
      if (sess.role !== 'dueno' && f.size < 20e6 && PAYMENT.test(fs.readFileSync(f.abs, 'latin1'))) throw new Denied('Este archivo tiene claves de pago: solo lo puede bajar el dueño.')
      res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Content-Length': f.size, 'Content-Disposition': `attachment; filename="${f.name.replace(/[^\w.-]/g, '_')}"` })
      return fs.createReadStream(f.abs).pipe(res)
    }

    // ---- copias, tareas programadas, actividad
    if (req.method === 'GET' && url.pathname === '/api/backups') { need(sess, 'copias'); return json(res, 200, { backups: listBackups(), running: !!services.tarea.proc }) }
    if (req.method === 'GET' && url.pathname === '/api/schedule') { need(sess, 'tareas'); return json(res, 200, { tasks: scheduler.tasks }) }
    if (req.method === 'POST' && url.pathname === '/api/schedule') {
      need(sess, 'tareas')
      const b = await body(req)
      if (b.op === 'save') { const t = scheduler.upsert(b.task || {}, services); activity(who, `Guardó la tarea programada "${t.name}"`) } else if (b.op === 'delete') {
        const t = scheduler.tasks.find((x) => x.id === b.id)
        scheduler.remove(b.id)
        if (t) activity(who, `Quitó la tarea programada "${t.name}"`)
      } else if (b.op === 'run') {
        const t = scheduler.tasks.find((x) => x.id === b.id)
        if (!t) throw new Error('No existe esa tarea.')
        activity(who, `Ejecutó ahora la tarea "${t.name}"`)
        scheduler.run(t).catch((e) => push(services.tarea, `[panel] ${e.message}`))
      } else throw new Error('operación desconocida')
      return json(res, 200, { ok: true, tasks: scheduler.tasks })
    }
    if (req.method === 'GET' && url.pathname === '/api/activity') { need(sess, 'actividad'); return json(res, 200, { activity: readActivity() }) }

    // ---- cuentas y ajustes (dueño)
    if (req.method === 'GET' && url.pathname === '/api/users') { need(sess, 'usuarios'); return json(res, 200, { users: auth.list(), roles: ROLES.map((r) => ({ id: r, name: ROLE_NAMES[r] })) }) }
    if (req.method === 'POST' && url.pathname === '/api/users') {
      need(sess, 'usuarios')
      const b = await body(req)
      if (b.op === 'create') { auth.create(String(b.name || ''), b.password, b.role); activity(who, `Creó la cuenta ${b.name} (${ROLE_NAMES[b.role]})`) } else if (b.op === 'update') {
        const ch = {}
        if (b.role !== undefined) ch.role = b.role
        if (b.password) ch.password = b.password
        if (b.disabled !== undefined) ch.disabled = b.disabled
        auth.update(String(b.name || ''), ch)
        activity(who, `Cambió la cuenta ${b.name}: ${[ch.role && 'rol ' + ROLE_NAMES[ch.role], ch.password && 'contraseña', ch.disabled !== undefined && (ch.disabled ? 'desactivada' : 'activada')].filter(Boolean).join(', ')}`)
      } else throw new Error('operación desconocida')
      return json(res, 200, { ok: true, users: auth.list() })
    }
    if (req.method === 'GET' && url.pathname === '/api/settings') { need(sess, 'ajustes'); return json(res, 200, { settings, port: PORT, autostart: autostartOn(), remoteUrl: tsAddress, tailscaleIp: tailscaleIp() }) }
    if (req.method === 'POST' && url.pathname === '/api/settings') {
      need(sess, 'ajustes')
      const b = await body(req)
      const before = settings.remote
      for (const k of ['javaAddress', 'bedrockAddress', 'bedrockPort']) if (b[k] !== undefined) settings[k] = String(b[k]).trim().slice(0, 120)
      if (b.remote !== undefined) {
        if (b.remote && !auth.users.some((u) => u.role === 'dueno' && !u.disabled)) throw new Error('Antes de abrir el panel a otras personas, crea tu cuenta de dueño con contraseña.')
        settings.remote = !!b.remote
      }
      saveSettings()
      if (settings.remote) listenTailscale()
      else if (tsServer) { tsServer.close(); tsServer = null; tsAddress = null }
      activity(who, 'Cambió los ajustes del panel' + (before !== settings.remote ? (settings.remote ? ' (acceso remoto activado)' : ' (acceso remoto desactivado)') : ''))
      return json(res, 200, { ok: true, settings })
    }

    // ---- herramientas (bot, auditoría, estadísticas)
    if (req.method === 'GET' && url.pathname === '/api/bot') {
      need(sess, 'ver')
      let st = null
      try { st = JSON.parse(fs.readFileSync(path.join(BOT_DIR, 'status.json'), 'utf8')) } catch {}
      return json(res, 200, { status: st, results: botResults() })
    }
    if (req.method === 'GET' && url.pathname === '/api/audit') {
      need(sess, 'ver')
      let r = null
      try { r = JSON.parse(fs.readFileSync(path.join(RUNTIME, 'audit', 'latest.json'), 'utf8')) } catch {}
      if (!r) return json(res, 200, { report: null, running: auditing })
      return json(res, 200, { running: auditing, report: { started: r.started, overall: r.overall, count: r.count, tcount: r.tcount, live: r.live, diff: r.diff,
        findings: r.findings.map((f) => ({ sev: f.sev, title: f.title, detail: f.detail, fix: f.fix })) } })
    }
    if (req.method === 'GET' && url.pathname === '/api/audit/report') {
      need(sess, 'herramientas')
      let md = 'Todavía no hay auditorías.'
      try { md = fs.readFileSync(path.join(RUNTIME, 'audit', 'latest.md'), 'utf8') } catch {}
      res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' })
      return res.end(md)
    }
    if (req.method === 'GET' && url.pathname === '/api/stats') { need(sess, 'ver'); return json(res, 200, await survivalStats()) }
    if (req.method === 'GET' && url.pathname === '/api/bot/templates') { need(sess, 'ver'); return json(res, 200, { templates: Builder.list() }) }
    if (req.method === 'GET' && url.pathname === '/api/bot/analysis') { need(sess, 'ver'); return json(res, 200, { report: latestAnalysis() }) }
    if (req.method === 'GET' && (url.pathname === '/api/bot/analysis/map' || url.pathname === '/api/bot/analysis/report')) {
      need(sess, 'ver')
      const id = safeId(url.searchParams.get('id'))
      const isMap = url.pathname.endsWith('/map')
      const f = path.join(ANALYSIS_DIR, id, isMap ? 'map.png' : 'report.md')
      if (!id || !fs.existsSync(f)) { res.writeHead(404); return res.end() }
      res.writeHead(200, { 'Content-Type': isMap ? 'image/png' : 'text/plain; charset=utf-8', 'Cache-Control': 'no-store' })
      return res.end(fs.readFileSync(f))
    }
    if (req.method === 'POST' && url.pathname === '/api/bot/task') {
      need(sess, 'herramientas')
      if (!services.bot || services.bot.state === 'apagado') throw new Error('Enciende BotanicaBot primero')
      const b = await body(req)
      const id = botTaskFromPanel(b)
      activity(who, `Tarea del bot: ${b.action}`)
      return json(res, 200, { ok: true, id })
    }
    res.writeHead(404); res.end()
  } catch (e) {
    json(res, e instanceof Denied ? 403 : 400, { ok: false, error: e.message })
  }
})

function autostartOn () {
  if (!IS_WIN || !process.env.APPDATA) return false
  return fs.existsSync(path.join(process.env.APPDATA, 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'Startup', 'Botanic Network.lnk'))
}

const OWNER_LINK = path.join(PANEL_DIR, 'owner-link.txt')
server.listen(PORT, '127.0.0.1', () => {
  const link = `http://127.0.0.1:${PORT}/?k=${TOKEN}`
  fs.writeFileSync(OWNER_LINK, link)
  fs.writeFileSync(path.join(PANEL_DIR, 'panel.pid'), String(process.pid))
  console.log('')
  console.log('  Panel de Botanic Network')
  console.log(`  ${link}`)
  console.log(settings.remote ? '  Acceso remoto ACTIVADO: también escucha en la IP de Tailscale (solo tu red privada).' : '  Solo desde esta PC.')
  if (settings.remote) listenTailscale()
  console.log('')
  activity('sistema', 'Panel encendido')
  metrics.start()
  scheduler.start()
  if (IS_WIN && !process.env.PANEL_NO_BROWSER && !process.argv.includes('--auto')) exec(`start "" "${link}"`, { windowsHide: true })
  if (process.argv.includes('--auto')) {
    console.log('  --auto: enciendo toda la network en 30 s (espera a que la PC termine de arrancar).')
    setTimeout(() => startAll().catch((e) => push(services.tarea, `[panel] ${e.message}`)), 30000)
  }
})
// Acceso remoto: el panel escucha también en la IP de Tailscale (100.64.0.0/10) de esta PC, así que solo lo alcanzan
// los equipos de tu red Tailscale (tus ayudantes invitados). Nunca en 0.0.0.0: ni la red de casa ni Internet lo ven.
let tsServer = null
function tailscaleIp () {
  for (const list of Object.values(require('os').networkInterfaces())) {
    for (const a of list || []) {
      if (a.family !== 'IPv4' && a.family !== 4) continue
      const [x, y] = a.address.split('.').map(Number)
      if (x === 100 && y >= 64 && y <= 127) return a.address
    }
  }
  return null
}
function listenTailscale () {
  if (tsServer) return
  const ip = tailscaleIp()
  // Al prender la PC, Tailscale puede tardar en conectarse: se reintenta cada 30 s.
  if (!ip) { setTimeout(listenTailscale, 30000); return }
  tsServer = http.createServer((req, res) => server.emit('request', req, res))
  tsServer.on('error', (e) => { push(services.tarea, `[panel] No pude escuchar en Tailscale (${ip}): ${e.message}`); tsServer = null; setTimeout(listenTailscale, 30000) })
  tsServer.listen(PORT, ip, () => {
    push(services.tarea, `[panel] Acceso remoto: http://${ip}:${PORT}/ (solo dentro de Tailscale).`)
    tsAddress = `http://${ip}:${PORT}/`
  })
}
let tsAddress = null

server.on('error', (e) => {
  console.error(e.code === 'EADDRINUSE' ? `El puerto ${PORT} está ocupado: ¿ya hay un panel abierto?` : e.message)
  process.exit(1)
})

let exiting = false
async function shutdown () {
  if (exiting) return
  exiting = true
  console.log('Apagando los servidores encendidos desde el panel...')
  activity('sistema', 'Panel cerrándose: apaga lo que encendió')
  for (const s of Object.values(services)) s.wanted = false
  // Todo a la vez: si Windows cierra la sesión, solo hay unos segundos.
  for (const s of Object.values(services)) {
    if (!s.proc) continue
    try {
      if (s.kind === 'paper') s.proc.stdin.write('stop\n')
      else if (s.kind === 'velocity') s.proc.stdin.write('end\n')
      else if (s.kind === 'bot' || s.kind === 'task' || s.kind === 'tunnel') killTree(s.proc)
    } catch {}
  }
  const end = Date.now() + 45000
  while (Date.now() < end && Object.values(services).some((s) => s.proc && s.kind !== 'db')) await sleep(500)
  try { await stop('mariadb') } catch {}
  try { fs.rmSync(OWNER_LINK, { force: true }) } catch {}
  process.exit(0)
}
process.on('SIGINT', shutdown)
process.on('SIGTERM', shutdown)
process.on('SIGHUP', shutdown)
process.on('SIGBREAK', shutdown)
