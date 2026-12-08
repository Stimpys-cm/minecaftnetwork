'use strict'
/*
 * Constructor de BotanicaBot (sin IA): planifica una plantilla, revisa la zona, y solo construye
 * sobre aire o plantas. Guarda una copia de cada bloque que cambia para poder deshacerlo.
 */
const fs = require('fs')
const path = require('path')
const B = require('./blocks.js')
const TEMPLATES = require('./templates.js')

const FACINGS = ['north', 'east', 'south', 'west']
const MAX_BLOCKS = 400

/** Gira (dx, dz) y las propiedades facing/axis según hacia dónde mira la plantilla. */
function rotate (dx, dz, state, facing) {
  const steps = Math.max(0, FACINGS.indexOf(facing))
  let x = dx; let z = dz
  for (let i = 0; i < steps; i++) { const nx = -z; const nz = x; x = nx; z = nz }
  let s = state
  if (steps) {
    s = s.replace(/facing=(north|east|south|west)/, (_, f) => 'facing=' + FACINGS[(FACINGS.indexOf(f) + steps) % 4])
    if (steps % 2) s = s.replace(/axis=(x|z)/, (_, a) => 'axis=' + (a === 'x' ? 'z' : 'x'))
  }
  return { dx: x, dz: z, state: s }
}

function list () {
  return Object.entries(TEMPLATES).map(([id, t]) => ({ id, name: t.name, description: t.description, blocks: t.blocks.length }))
}

/**
 * Planifica. read(x,y,z) devuelve el bloque actual (con estados) o null si no está cargado.
 * Devuelve { ok, blocks: [{x,y,z,state,prev}], problems: [...] } sin tocar nada.
 */
function plan (templateId, at, facing, read) {
  const t = TEMPLATES[templateId]
  if (!t) throw new Error(`no existe la plantilla "${templateId}". Hay: ${Object.keys(TEMPLATES).join(', ')}`)
  facing = FACINGS.includes(facing) ? facing : 'north'
  let { x, y, z } = at
  x = Math.floor(x); y = Math.floor(y); z = Math.floor(z)
  const problems = []
  if (t.ceiling) {
    // sube hasta el techo (máx. 8) y cuelga el bloque justo debajo
    let cy = y
    while (cy < y + 8 && B.isAir(read(x, cy + 1, z))) cy++
    if (cy >= y + 8 || !B.standable(read(x, cy + 1, z))) problems.push(`no hay techo firme encima de ${x}, ${y}, ${z} (hasta 8 bloques)`)
    y = cy
  } else {
    // si nos dieron el bloque del suelo, se construye encima
    if (!B.passable(read(x, y, z)) && B.passable(read(x, y + 1, z))) y++
  }
  const blocks = []
  for (const [dx, dy, dz, state] of t.blocks) {
    const r = rotate(dx, dz, state, facing)
    const bx = x + r.dx; const by = y + dy; const bz = z + r.dz
    const prev = read(bx, by, bz)
    if (prev == null) problems.push(`${bx}, ${by}, ${bz} no está cargado (el bot tiene que estar cerca)`)
    else if (!B.replaceable(prev) && B.base(prev) !== B.base(r.state)) problems.push(`${bx}, ${by}, ${bz} está ocupado por ${B.base(prev)}`)
    blocks.push({ x: bx, y: by, z: bz, state: r.state, prev })
  }
  for (const [fx, fz] of t.floor || []) {
    const r = rotate(fx, fz, '', facing)
    const below = read(x + r.dx, y - 1, z + r.dz)
    if (below != null && !B.standable(below)) problems.push(`no hay suelo firme en ${x + r.dx}, ${y - 1}, ${z + r.dz} (hay ${B.base(below) || 'aire'})`)
  }
  if (blocks.length > MAX_BLOCKS) problems.push(`demasiados bloques (${blocks.length}, máximo ${MAX_BLOCKS})`)
  return { ok: problems.length === 0, template: templateId, name: t.name, at: { x, y, z }, facing, blocks, problems }
}

/** Compara lo que se quería poner con lo que hay: mismo bloque y mismas propiedades pedidas. */
function matches (want, got) {
  if (!got || B.base(want) !== B.base(got)) return false
  const props = (want.match(/\[(.*)\]/) || [])[1]
  if (!props) return true
  return props.split(',').every((kv) => { const [k, v] = kv.split('='); return B.prop(got, k) === v })
}

/** Comando /setblock para un bloque (sin el prefijo "minecraft:" para que quepa siempre en el chat). */
const setblock = (b, state) => `/setblock ${b.x} ${b.y} ${b.z} ${state.replace(/^minecraft:/, '')}`

/**
 * Construye una plantilla en el mundo real. w = { read(x,y,z), send(cmd) -> errores, sleep(ms), goNear(x,y,z), dir }.
 * Orden: revisar zona -> guardar copia -> poner bloques -> volver a leer cada bloque para comprobarlo.
 */
async function construct (t, w) {
  const at = { x: Number(t.x), y: Number(t.y), z: Number(t.z) }
  if (![at.x, at.y, at.z].every(Number.isFinite)) throw new Error('faltan las coordenadas x, y, z')
  if (w.goNear) await w.goNear(at.x, at.y, at.z)
  const p = plan(t.template, at, t.facing, w.read)
  const info = { template: p.template, name: p.name, at: p.at, facing: p.facing, blocks: p.blocks.length }
  if (!p.ok) return Object.assign(info, { built: false, summary: `No se construyó: ${p.problems.length} problema(s) en la zona`, problems: p.problems })
  if (t.dryRun) {
    return Object.assign(info, { built: false, dryRun: true, summary: `Vista previa: ${p.blocks.length} bloques, la zona está libre. Nada cambió.`,
      commands: p.blocks.map((b) => setblock(b, b.state)) })
  }
  const file = path.join(w.dir, `${String(t.id).replace(/[^\w.-]/g, '')}.json`)
  const record = { id: t.id, time: new Date().toISOString(), template: p.template, at: p.at, facing: p.facing, blocks: p.blocks, undone: false }
  fs.writeFileSync(file, JSON.stringify(record, null, 2))
  const errors = []
  for (const b of p.blocks) for (const e of await w.send(setblock(b, b.state))) errors.push(`${b.x}, ${b.y}, ${b.z}: ${e}`)
  await w.sleep(1200)
  const wrong = p.blocks.filter((b) => !matches(b.state, w.read(b.x, b.y, b.z)))
  record.verified = p.blocks.length - wrong.length
  fs.writeFileSync(file, JSON.stringify(record, null, 2))
  return Object.assign(info, {
    built: true, build: t.id, verified: record.verified, errors,
    summary: wrong.length ? `Construido con fallos: ${record.verified}/${p.blocks.length} bloques comprobados en el mundo`
      : `Construido y comprobado: ${p.blocks.length}/${p.blocks.length} bloques en su sitio`,
    wrong: wrong.slice(0, 10).map((b) => `${b.x}, ${b.y}, ${b.z}: se esperaba ${b.state}, hay ${w.read(b.x, b.y, b.z)}`)
  })
}

/** Deshace una construcción. Solo restaura los bloques que siguen como los dejó el bot. */
async function undo (t, w) {
  let file
  if (t.build) file = path.join(w.dir, `${String(t.build).replace(/[^\w.-]/g, '')}.json`)
  else {
    const all = fs.existsSync(w.dir) ? fs.readdirSync(w.dir).filter((f) => f.endsWith('.json')).sort().reverse() : []
    file = all.map((f) => path.join(w.dir, f)).find((f) => { try { return !JSON.parse(fs.readFileSync(f, 'utf8')).undone } catch { return false } })
  }
  if (!file || !fs.existsSync(file)) throw new Error('no hay ninguna construcción para deshacer')
  const rec = JSON.parse(fs.readFileSync(file, 'utf8'))
  if (rec.undone) throw new Error(`la construcción ${rec.id} ya se deshizo`)
  if (w.goNear) await w.goNear(rec.at.x, rec.at.y, rec.at.z)
  const restore = []; const skipped = []
  for (const b of rec.blocks) {
    const now = w.read(b.x, b.y, b.z)
    if (matches(b.state, now)) restore.push(b)
    else skipped.push(`${b.x}, ${b.y}, ${b.z} (ahora hay ${now})`)
  }
  const errors = []
  for (const b of restore) for (const e of await w.send(setblock(b, b.prev || 'minecraft:air'))) errors.push(`${b.x}, ${b.y}, ${b.z}: ${e}`)
  await w.sleep(1200)
  const back = restore.filter((b) => matches(b.prev || 'minecraft:air', w.read(b.x, b.y, b.z)))
  rec.undone = back.length === restore.length
  rec.undoneAt = new Date().toISOString()
  fs.writeFileSync(file, JSON.stringify(rec, null, 2))
  return { build: rec.id, template: rec.template, restored: back.length, skipped, errors,
    summary: `Deshecho ${rec.template}: ${back.length}/${rec.blocks.length} bloques restaurados y comprobados` +
      (skipped.length ? `; ${skipped.length} no se tocaron porque alguien los cambió después` : '') }
}

module.exports = { TEMPLATES, FACINGS, list, plan, rotate, matches, setblock, construct, undo }
