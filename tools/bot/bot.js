/*
 * BotanicaBot: bot de pruebas y construcción para Botánica Network.
 *
 * Entra por el proxy de pruebas (solo local, 127.0.0.1:25600) y obedece tareas que se dejan como archivos JSON en
 * runtime/bot/inbox/. Cada resultado queda en runtime/bot/outbox/<id>.json (y .md para leerlo fácil).
 * El estado en vivo está en runtime/bot/status.json y todo lo que pasa en runtime/bot/bot.log.
 *
 * Tareas:
 *   {"id":"t1","action":"test"}                                     pruebas completas del lobby
 *   {"id":"t2","action":"command","text":"/spawn","waitMs":2000}    ejecuta un comando o mensaje y junta las respuestas
 *   {"id":"t3","action":"tp","x":0,"y":101,"z":0}                   se teletransporta (necesita permiso de /tp)
 *   {"id":"t4","action":"inspect","x":0,"y":101,"z":0,"r":4}        lista los bloques alrededor de un punto
 *   {"id":"t5","action":"build","blocks":[[x,y,z,"minecraft:stone"]],"fills":[[x1,y1,z1,x2,y2,z2,"oak_planks"]]}
 *   {"id":"t6","action":"server","name":"survival"}                 cambia de servidor con /server
 *   {"id":"t7","action":"analyze"}                                  analiza el lobby (luz, bloques sueltos, agujeros,
 *                                                                   caminos, pantalla) y guarda un mapa en runtime/bot/analysis
 *   {"id":"t8","action":"hud"}                                      lee el scoreboard, el tabulador y la bossbar
 *   {"id":"t9","action":"templates"}                                lista las plantillas del constructor
 *   {"id":"t10","action":"construct","template":"farola","x":0,"y":101,"z":0,"facing":"north","dryRun":true}
 *                                                                   revisa la zona y (sin dryRun) construye, comprueba y guarda copia
 *   {"id":"t11","action":"undo","build":"<id>"}                     deshace una construcción (o la última si no se indica)
 *
 * El constructor solo pone bloques sobre aire o plantas: si algo ocupa el sitio, no construye nada.
 */
'use strict'

const fs = require('fs')
const path = require('path')
const mineflayer = require('mineflayer')
const { Vec3 } = require('vec3')
const Grid = require('./lib/grid.js')
const { analyze } = require('./lib/analyze.js')
const Builder = require('./lib/builder.js')
const { attachHud } = require('./lib/hud.js')

const ROOT = path.resolve(__dirname, '..', '..')
const BASE = process.env.BOT_DIR || path.join(ROOT, 'runtime', 'bot')
const INBOX = path.join(BASE, 'inbox')
const DONE = path.join(INBOX, 'done')
const OUTBOX = path.join(BASE, 'outbox')
const LOG = path.join(BASE, 'bot.log')
const ANALYSIS = path.join(BASE, 'analysis')
const BUILDS = path.join(BASE, 'builds')
for (const d of [BASE, INBOX, DONE, OUTBOX, ANALYSIS, BUILDS]) fs.mkdirSync(d, { recursive: true })

const cfg = JSON.parse(fs.readFileSync(path.join(__dirname, 'config.json'), 'utf8'))
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

function log (...a) {
  const line = `[${new Date().toISOString()}] ${a.join(' ')}`
  console.log(line)
  fs.appendFileSync(LOG, line + '\n')
}

let bot = null
let hud = null
let connected = false
let currentServer = 'lobby'
let abilities = { flags: 0 }
const chatBuffer = []      // { t, text }

function textOf (msg) {
  try { return typeof msg === 'string' ? msg : msg.toString() } catch { return String(msg) }
}

function connect () {
  log(`Conectando a ${cfg.host}:${cfg.port} como ${cfg.username} (versión ${cfg.version})...`)
  bot = mineflayer.createBot({
    host: cfg.host,
    port: cfg.port,
    username: cfg.username,
    version: cfg.version,
    auth: 'offline',
    hideErrors: false
  })
  hud = attachHud(bot)
  bot.once('login', () => log('Sesión iniciada.'))
  bot.on('spawn', () => { connected = true; spawnedAt = Date.now(); log(`Apareció en ${fmt(bot.entity.position)} (modo ${bot.game.gameMode}).`) })
  bot.on('messagestr', (m, pos) => {
    if (!m || !m.trim()) return
    chatBuffer.push({ t: Date.now(), text: m, pos })
    if (chatBuffer.length > 300) chatBuffer.shift()
    if (pos !== 'game_info') log(`[chat] ${m}`)
  })
  bot.on('actionBar', (m) => chatBuffer.push({ t: Date.now(), text: textOf(m), pos: 'game_info' }))
  bot._client.on('abilities', (p) => { abilities = p })
  bot.on('kicked', (reason) => log(`Expulsado: ${textOf(reason)}`))
  bot.on('error', (e) => log(`Error: ${e.message}`))
  bot.on('end', (why) => {
    connected = false
    log(`Desconectado (${why}). Reintento en 10 s.`)
    setTimeout(connect, 10000)
  })
}

const fmt = (p) => p ? `${p.x.toFixed(1)}, ${p.y.toFixed(1)}, ${p.z.toFixed(1)}` : '?'
const near = (p, arr, d) => p && Math.hypot(p.x - arr[0], p.y - arr[1], p.z - arr[2]) <= d
const canFly = () => (abilities.flags & 0x04) !== 0
const isFlying = () => (abilities.flags & 0x02) !== 0

function messagesSince (t) {
  return chatBuffer.filter((c) => c.t >= t).map((c) => c.text)
}

async function waitFor (cond, ms, step = 100) {
  const end = Date.now() + ms
  while (Date.now() < end) {
    if (cond()) return true
    await sleep(step)
  }
  return cond()
}

async function run (text, waitMs = 1500) {
  const t = Date.now()
  bot.chat(text)
  await sleep(waitMs)
  return messagesSince(t)
}

function plainName (n) {
  if (!n) return ''
  if (typeof n === 'string') {
    try { return plainName(JSON.parse(n)) } catch { return n }
  }
  if (Array.isArray(n)) return n.map(plainName).join('')
  if (typeof n === 'object') {
    if (n.value !== undefined && n.type) return plainName(n.value)
    let t = typeof n.text === 'string' ? n.text : plainName(n.text || n[''] || '')
    if (n.extra) t += plainName(n.extra)
    if (!t) { try { const s = n.toString(); if (s && s !== '[object Object]') return s } catch {} }
    return t
  }
  return String(n)
}

function itemName (it) {
  if (!it) return null
  let custom = ''
  custom = plainName(it.customName)
  return custom ? `${it.name} "${custom}"` : it.name
}

function hotbar () {
  const out = []
  for (let i = 0; i < 9; i++) out.push(itemName(bot.inventory.slots[36 + i]))
  return out
}

function windowOpen (ms) {
  return new Promise((resolve) => {
    const t = setTimeout(() => { bot.removeListener('windowOpen', on); resolve(null) }, ms)
    function on (w) { clearTimeout(t); resolve(w) }
    bot.once('windowOpen', on)
  })
}

function waitServerSwitch (ms) {
  return new Promise((resolve) => {
    const t = setTimeout(() => { bot.removeListener('respawn', on); resolve(false) }, ms)
    function on () { clearTimeout(t); resolve(true) }
    bot.once('respawn', on)
  })
}

// ------------------------------------------------------------------ pruebas

async function testSuite () {
  const steps = []
  const check = (name, ok, detail) => { steps.push({ name, ok: !!ok, detail }); log(`${ok ? 'OK ' : 'FALLA'} ${name}${detail ? ' - ' + detail : ''}`) }
  const L = cfg.lobby

  // 1. volver al spawn
  await run('/spawn', 1500)
  const pos = bot.entity.position
  check('Spawn', near(pos, L.spawn, 3), `posición ${fmt(pos)}, esperado ${L.spawn.join(', ')}`)
  check('Modo aventura', bot.game.gameMode === 'adventure', `modo ${bot.game.gameMode}`)

  // 2. hotbar
  const hb = hotbar()
  check('Hotbar: brújula del selector (slot 1)', hb[0] && hb[0].startsWith('compass'), hb[0])
  check('Hotbar: pluma del parkour (slot 5)', hb[4] && hb[4].startsWith('feather'), hb[4])
  check('Hotbar: tinte de visibilidad (slot 9)', hb[8] && /_dye/.test(hb[8]), hb[8])

  // 3. doble salto (el servidor permite "volar" para detectar el doble toque)
  check('Doble salto activado', canFly(), `flags=${abilities.flags}`)

  // 4. protección: intentar romper el bloque bajo los pies
  const below = bot.blockAt(bot.entity.position.offset(0, -1, 0))
  if (below && below.name !== 'air') {
    const before = below.name
    try { await Promise.race([bot.dig(below, true), sleep(3000)]) } catch (e) { /* esperado en modo aventura */ }
    await sleep(500)
    // mineflayer pone aire en su copia local al terminar de picar, así que se pregunta al servidor.
    const bp = below.position
    const ans = await run(`/execute if block ${bp.x} ${bp.y} ${bp.z} minecraft:${before}`, 1500)
    const passed = ans.some((m) => /test passed|prueba superada|superad/i.test(m))
    const failed = ans.some((m) => /test failed|prueba fallida|fallid/i.test(m))
    check('Protección: no se puede romper el spawn', passed && !failed,
      passed ? `${before} sigue en su sitio` : (ans.join(' / ') || 'sin respuesta del servidor (¿falta el rango BOT?)'))
  } else {
    check('Protección: no se puede romper el spawn', false, 'no hay bloque bajo los pies')
  }

  // 5. selector de modos
  bot.setQuickBarSlot(0)
  await sleep(300)
  const pw = windowOpen(4000)
  bot.activateItem()
  const win = await pw
  let modeSlots = {}
  if (win) {
    const items = win.slots.slice(0, win.inventoryStart).map((it, i) => it ? { i, n: itemName(it) } : null).filter(Boolean)
    for (const it of items) {
      if (/survival/i.test(it.n)) modeSlots.survival = it.i
      if (/skywars/i.test(it.n)) modeSlots.skywars = it.i
    }
    check('Selector: se abre el menú', true, `título ${plainName(win.title)}`)
    check('Selector: tiene Survival y SkyWars', modeSlots.survival !== undefined && modeSlots.skywars !== undefined,
      items.filter((x) => !/glass_pane/.test(x.n)).map((x) => `${x.i}:${x.n}`).join(' | '))
    bot.closeWindow(win)
  } else {
    check('Selector: se abre el menú', false, 'no se abrió ninguna ventana en 4 s')
  }

  // 6. NPCs
  for (const [mode, p] of Object.entries(L.npcs)) {
    const ents = Object.values(bot.entities).filter((e) => e !== bot.entity && e.position && near(e.position, p, 2.5))
    check(`NPC de ${mode}`, ents.some((e) => e.type !== 'object' && !/armor_stand/.test(e.name || '')) || ents.length > 0,
      ents.map((e) => `${e.name || e.type}@${fmt(e.position)}`).join(', ') || 'nada cerca (¿chunk sin cargar?)')
  }

  // 7. /fly
  let msgs = await run('/fly', 1200)
  check('/fly activa el vuelo', canFly() && !msgs.some((m) => /permiso|unknown|desconocido/i.test(m)), msgs.join(' / '))
  msgs = await run('/fly', 1200)
  check('/fly desactiva el vuelo', !isFlying(), msgs.join(' / '))
  await run('/spawn', 1200)

  // 8. parkour
  bot.setQuickBarSlot(4)
  await sleep(300)
  const t0 = Date.now()
  bot.activateItem()
  const atStart = await waitFor(() => near(bot.entity.position, L.parkourStart, 2.5), 4000)
  check('Parkour: la pluma lleva al inicio', atStart, `posición ${fmt(bot.entity.position)}`)
  // Bajarse de la placa como haría un jugador al empezar a saltar.
  bot.setControlState('forward', true)
  await sleep(250)
  bot.setControlState('forward', false)
  const started = await waitFor(() => messagesSince(t0).some((m) => /parkour iniciado|tobogán/i.test(m)) ||
    hotbar().some((n) => n && n.startsWith('barrier')), 4000)
  check('Parkour: empieza al pisar la placa', started, `hotbar: ${hotbar().filter(Boolean).join(', ')}`)
  await run('/spawn', 1500)
  check('Parkour: /spawn lo cancela y devuelve los ítems', hotbar()[0] && hotbar()[0].startsWith('compass'), hotbar().filter(Boolean).join(', '))

  // 9. chat
  const tag = `prueba-${Math.random().toString(36).slice(2, 7)}`
  msgs = await run(`hola, soy el bot (${tag})`, 1500)
  check('Chat: el mensaje llega con formato', msgs.some((m) => m.includes(tag)), msgs.filter((m) => m.includes(tag)).join(' / ') || 'no volvió el mensaje')

  // 10. cambio de servidor desde el selector
  if (modeSlots.survival !== undefined) {
    bot.setQuickBarSlot(0)
    await sleep(300)
    const pw2 = windowOpen(4000)
    bot.activateItem()
    const w2 = await pw2
    if (w2) {
      const sw = waitServerSwitch(10000)
      await bot.clickWindow(modeSlots.survival, 0, 0).catch(() => {})
      const moved = await sw
      const m = messagesSince(Date.now() - 10000)
      check('Selector: lleva a Survival', moved, moved ? `ahora en ${fmt(bot.entity.position)}` : m.slice(-3).join(' / '))
      if (moved) {
        currentServer = 'survival'
        await sleep(2000)
        const back = waitServerSwitch(10000)
        bot.chat('/server lobby')
        const ok = await back
        check('Volver al lobby con /server lobby', ok, ok ? '' : messagesSince(Date.now() - 10000).slice(-3).join(' / '))
        if (ok) currentServer = 'lobby'
      }
    } else {
      check('Selector: lleva a Survival', false, 'el menú no se abrió la segunda vez')
    }
  }
  const passed = steps.filter((s) => s.ok).length
  return { summary: `${passed}/${steps.length} pruebas OK`, steps }
}

// ------------------------------------------------------------------ tareas

async function inspect (t) {
  const r = Math.min(16, t.r || 4)
  const out = {}
  let unloaded = 0
  for (let y = t.y - r; y <= t.y + r; y++) {
    for (let x = t.x - r; x <= t.x + r; x++) {
      for (let z = t.z - r; z <= t.z + r; z++) {
        const b = bot.blockAt(new Vec3(x, y, z))
        if (!b) { unloaded++; continue }
        if (b.name === 'air') continue
        ;(out[b.name] = out[b.name] || []).push([x, y, z])
      }
    }
  }
  const counts = Object.fromEntries(Object.entries(out).map(([k, v]) => [k, v.length]).sort((a, b) => b[1] - a[1]))
  return { summary: `${Object.keys(out).length} tipos de bloque, ${unloaded} posiciones sin cargar`, counts, blocks: t.full ? out : undefined }
}

async function build (t) {
  const cmds = []
  for (const b of t.blocks || []) cmds.push(`/setblock ${b[0]} ${b[1]} ${b[2]} ${b[3]}`)
  for (const f of t.fills || []) cmds.push(`/fill ${f[0]} ${f[1]} ${f[2]} ${f[3]} ${f[4]} ${f[5]} ${f[6]}${f[7] ? ' ' + f[7] : ''}`)
  for (const c of t.commands || []) cmds.push(c.startsWith('/') ? c : '/' + c)
  const errors = []
  const t0 = Date.now()
  for (const c of cmds) {
    const s = Date.now()
    bot.chat(c)
    await sleep(cfg.commandDelayMs || 120)
    for (const m of messagesSince(s)) if (/permiso|unknown|desconocido|error|incorrect|could not/i.test(m)) errors.push(`${c} -> ${m}`)
  }
  await sleep(800)
  return { summary: `${cmds.length} comandos enviados, ${errors.length} con error`, errors, chat: messagesSince(t0).slice(-40) }
}

// ------------------------------------------------------------------ analista y constructor (sin IA)

/** Bloque con sus estados ("minecraft:lantern[hanging=true,...]") o null si ese chunk no está cargado. */
function stateAt (x, y, z) {
  const b = bot.blockAt(new Vec3(x, y, z))
  if (!b) return null
  let props = ''
  try {
    const p = b.getProperties()
    const keys = Object.keys(p).sort()
    if (keys.length) props = '[' + keys.map((k) => `${k}=${p[k]}`).join(',') + ']'
  } catch {}
  return `minecraft:${b.name}${props}`
}

function needLobby () {
  if (currentServer !== 'lobby') throw new Error(`el bot está en ${currentServer}; el analista y el constructor solo trabajan en el lobby`)
}

async function goNear (x, y, z) {
  if (bot.entity.position.distanceTo(new Vec3(x, y, z)) <= 40) return
  await run(`/tp ${cfg.username} ${x} ${y + 3} ${z}`, 2500)
  await sleep(1500)
}

function lobbyPoints () {
  const l = cfg.lobby || {}
  const pts = {}
  if (l.spawn) pts.spawn = l.spawn
  if (l.parkourStart) pts.parkour = l.parkourStart
  for (const [k, v] of Object.entries(l.npcs || {})) pts[`NPC ${k}`] = v
  return pts
}

async function analyzeTask (t) {
  needLobby()
  const box = t.box || (cfg.lobby && cfg.lobby.analysisBox) || { x1: -90, y1: 20, z1: -90, x2: 90, y2: 150, z2: 125 }
  const t0 = Date.now()
  const grid = Grid.fromBot(bot, box)
  const known = grid.data.reduce((n, v) => n + (v === Grid.UNKNOWN ? 0 : 1), 0)
  const r = analyze(grid, { points: lobbyPoints() })
  const snap = hud.snapshot()
  const screen = hud.check(snap, currentServer)
  const findings = screen.concat(r.findings)
  const loadedPct = Math.round(100 * known / grid.data.length)
  if (loadedPct < 70) {
    findings.unshift({ sev: 'MEDIO', kind: 'vista', title: `El bot solo ve el ${loadedPct}% de la zona`, detail: 'Lo que está lejos no está cargado. Acerca el bot al centro (tarea tp) o sube view-distance del lobby y repite.' })
  }
  const dir = path.join(ANALYSIS, t.id)
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(path.join(dir, 'map.png'), r.map.png)
  const report = { id: t.id, time: new Date().toISOString(), server: currentServer, position: fmt(bot.entity.position),
    summary: r.summary, loadedPct, stats: r.stats, findings, suggestions: r.suggestions, screen: snap, ms: Date.now() - t0 }
  fs.writeFileSync(path.join(dir, 'report.json'), JSON.stringify(report, null, 2))
  fs.writeFileSync(path.join(dir, 'report.md'), analysisMarkdown(report))
  fs.writeFileSync(path.join(ANALYSIS, 'latest.json'), JSON.stringify({ id: t.id, time: report.time }))
  const count = { ALTO: 0, MEDIO: 0, BAJO: 0 }
  for (const f of findings) count[f.sev] = (count[f.sev] || 0) + 1
  return { summary: `${r.summary} Pantalla: ${screen.length} problema(s).`, count, folder: `runtime/bot/analysis/${t.id}`,
    findings: findings.slice(0, 25), suggestions: r.suggestions }
}

function analysisMarkdown (r) {
  let md = `# Análisis del lobby ${r.id}\n\n${r.time} · bot en ${r.position} · ve el ${r.loadedPct}% de la zona\n\n**${r.summary}**\n\n`
  md += `![mapa](map.png)\n\nEn el mapa: puntos rojos = zonas oscuras, círculos morados = bloques sueltos, negros = agujeros, naranjas = puntos sin camino; amarillo = spawn, cian = NPCs, violeta = parkour.\n\n## Hallazgos\n\n`
  for (const f of r.findings) md += `- **${f.sev}** ${f.title}. ${f.detail}\n`
  if (!r.findings.length) md += 'Nada que corregir.\n'
  md += '\n## Sugerencias del constructor\n\n'
  for (const s of r.suggestions) md += `- ${s.template} en ${s.x}, ${s.y}, ${s.z}: ${s.reason}\n`
  if (!r.suggestions.length) md += 'Ninguna.\n'
  const sc = r.screen
  md += '\n## Lo que se ve en pantalla\n\n'
  md += sc.sidebar ? `Scoreboard "${sc.sidebar.title}":\n\n` + sc.sidebar.lines.map((l) => `    ${l}`).join('\n') + '\n\n' : 'Sin scoreboard.\n\n'
  md += `Tabulador arriba: ${sc.tab.header.replace(/\n/g, ' / ') || '(vacío)'}\n\nTabulador abajo: ${sc.tab.footer.replace(/\n/g, ' / ') || '(vacío)'}\n\n`
  md += `Bossbar: ${sc.bossbars.map((b) => b.title).join(' | ') || '(ninguna)'}\n`
  return md
}

// El constructor vive en lib/builder.js; aquí solo se le da acceso al mundo y al chat.
const builderWorld = () => ({
  read: stateAt,
  async send (cmd) {
    const s = Date.now()
    bot.chat(cmd)
    await sleep(cfg.commandDelayMs || 120)
    return messagesSince(s).filter((m) => /permiso|unknown|desconocido|error|incorrect|could not|no se pudo/i.test(m))
  },
  sleep,
  goNear,
  dir: BUILDS
})

async function construct (t) {
  needLobby()
  return Builder.construct(t, builderWorld())
}

async function undo (t) {
  needLobby()
  return Builder.undo(t, builderWorld())
}

async function handle (t) {
  if (t.action === 'templates') return { summary: `${Builder.list().length} plantillas`, templates: Builder.list() }
  if (!connected) throw new Error('el bot no está conectado')
  switch (t.action) {
    case 'test': return testSuite()
    case 'command':
    case 'chat': return { chat: await run(t.text, t.waitMs || 2000) }
    case 'tp': {
      const msgs = await run(`/tp ${cfg.username} ${t.x} ${t.y} ${t.z}`, 1500)
      return { position: fmt(bot.entity.position), chat: msgs }
    }
    case 'inspect': return inspect(t)
    case 'build': return build(t)
    case 'analyze': return analyzeTask(t)
    case 'hud': { const snap = hud.snapshot(); const f = hud.check(snap, currentServer); return { summary: `${f.length} problema(s) en pantalla`, findings: f, screen: snap } }
    case 'templates': return { summary: `${Builder.list().length} plantillas`, templates: Builder.list() }
    case 'construct': return construct(t)
    case 'undo': return undo(t)
    case 'server': {
      const sw = waitServerSwitch(10000)
      bot.chat(`/server ${t.name}`)
      const ok = await sw
      if (ok) currentServer = t.name
      return { ok, chat: messagesSince(Date.now() - 10000).slice(-5) }
    }
    default: throw new Error(`acción desconocida: ${t.action}`)
  }
}

function writeResult (id, res) {
  fs.writeFileSync(path.join(OUTBOX, `${id}.json`), JSON.stringify(res, null, 2))
  let md = `# Resultado ${id} (${res.action})\n\n${res.ok ? '' : '**ERROR:** ' + res.error + '\n\n'}`
  if (res.result && res.result.summary) md += `**${res.result.summary}**\n\n`
  if (res.result && res.result.findings) {
    for (const f of res.result.findings) md += `- **${f.sev}** ${f.title}. ${f.detail}\n`
  }
  if (res.result && res.result.problems) for (const p of res.result.problems) md += `- ${p}\n`
  if (res.result && res.result.steps) {
    for (const s of res.result.steps) md += `- ${s.ok ? '✅' : '❌'} ${s.name}${s.detail ? ' — ' + s.detail : ''}\n`
  }
  fs.writeFileSync(path.join(OUTBOX, `${id}.md`), md)
}

let busy = false
let spawnedAt = 0
async function pollInbox () {
  // Las tareas esperan en la bandeja hasta que el bot esté dentro del servidor.
  if (busy || !connected || Date.now() - spawnedAt < 3000) return
  busy = true
  try {
    const files = fs.readdirSync(INBOX).filter((f) => f.endsWith('.json')).sort()
    for (const f of files) {
      const full = path.join(INBOX, f)
      let task
      try { task = JSON.parse(fs.readFileSync(full, 'utf8')) } catch (e) { log(`Tarea ilegible ${f}: ${e.message}`); fs.renameSync(full, path.join(DONE, f)); continue }
      const id = task.id || path.basename(f, '.json')
      log(`Tarea ${id}: ${task.action}`)
      const started = new Date().toISOString()
      let res
      try {
        res = { id, action: task.action, ok: true, started, result: await handle(task) }
      } catch (e) {
        res = { id, action: task.action, ok: false, started, error: e.message }
        log(`Tarea ${id} falló: ${e.message}`)
      }
      res.finished = new Date().toISOString()
      writeResult(id, res)
      fs.renameSync(full, path.join(DONE, f))
    }
  } catch (e) {
    log(`Error leyendo la bandeja: ${e.message}`)
  } finally {
    busy = false
  }
}

function writeStatus () {
  const s = {
    time: new Date().toISOString(),
    connected,
    server: currentServer,
    position: connected && bot.entity ? fmt(bot.entity.position) : null,
    gameMode: connected ? bot.game.gameMode : null,
    canFly: canFly(),
    hotbar: connected ? hotbar() : [],
    lastChat: chatBuffer.slice(-15).map((c) => c.text)
  }
  fs.writeFileSync(path.join(BASE, 'status.json'), JSON.stringify(s, null, 2))
}

connect()
setInterval(pollInbox, 1500)
setInterval(writeStatus, 5000)
process.on('unhandledRejection', (e) => log(`Promesa sin manejar: ${e && e.message}`))
