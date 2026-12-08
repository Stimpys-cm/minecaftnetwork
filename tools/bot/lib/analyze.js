'use strict'
/*
 * Analista de BotanicaBot (sin IA, sin API): revisa una cuadrícula de bloques y encuentra
 * zonas oscuras, bloques flotantes, agujeros al vacío, sitios a los que no se llega caminando
 * y puntos importantes mal colocados. Todo es cálculo determinista: mismo mapa, mismo resultado.
 */
const B = require('./blocks.js')
const G = require('./grid.js')
const png = require('./png.js')
const COLORS = require('../colors.json')

const DIRS6 = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]]
const DIRS4 = [[1, 0], [-1, 0], [0, 1], [0, -1]]

/** Tablas por entrada de la paleta (así cada bloque se clasifica una sola vez). */
function classify (g) {
  const n = g.palette.length
  const t = { air: new Uint8Array(n), pass: new Uint8Array(n), stand: new Uint8Array(n), clear: new Uint8Array(n),
    light: new Uint8Array(n), liquid: new Uint8Array(n), leaves: new Uint8Array(n), plant: new Uint8Array(n) }
  g.palette.forEach((name, i) => {
    t.air[i] = B.isAir(name) ? 1 : 0
    t.pass[i] = B.passable(name) && !B.isLiquid(name) ? 1 : 0
    t.stand[i] = B.standable(name) ? 1 : 0
    t.clear[i] = B.transparent(name) ? 1 : 0
    t.light[i] = B.lightOf(name)
    t.liquid[i] = B.isLiquid(name) ? 1 : 0
    t.leaves[i] = /leaves/.test(B.base(name)) ? 1 : 0
    t.plant[i] = B.isPlant(name) ? 1 : 0
  })
  return t
}

/** Luz aproximada (cielo + antorchas/faroles...) como la calcula Minecraft, a mediodía. */
function computeLight (g, t) {
  const { sx, sy, sz, data } = g
  const N = sx * sy * sz
  const L = new Uint8Array(N)
  const queue = new Int32Array(N)
  const clearAt = (i) => { const v = data[i]; return v === G.UNKNOWN || t.clear[v] === 1 }
  const extra = (i) => { const v = data[i]; return v !== G.UNKNOWN && (t.leaves[v] || t.liquid[v]) ? 1 : 0 }
  let qh = 0; let qt = 0
  // Cielo: columna de arriba abajo hasta el primer bloque opaco.
  for (let z = 0; z < sz; z++) {
    for (let x = 0; x < sx; x++) {
      let lvl = 15
      for (let y = sy - 1; y >= 0; y--) {
        const i = (y * sz + z) * sx + x
        if (!clearAt(i)) break
        lvl -= extra(i)
        if (lvl <= 0) break
        L[i] = lvl
        queue[qt++] = i
      }
    }
  }
  // Fuentes de luz de bloques.
  for (let i = 0; i < N; i++) {
    const v = data[i]
    if (v !== G.UNKNOWN && t.light[v] > L[i]) { L[i] = t.light[v]; queue[qt++] = i }
  }
  // Propagación: -1 por bloque (-2 al cruzar hojas o agua).
  const plane = sx * sz
  while (qh !== qt) {
    const i = queue[qh++]; if (qh === N) qh = 0
    const lvl = L[i]
    if (lvl <= 1) continue
    const y = Math.floor(i / plane); const r = i - y * plane; const z = Math.floor(r / sx); const x = r - z * sx
    for (const [dx, dy, dz] of DIRS6) {
      const nx = x + dx; const ny = y + dy; const nz = z + dz
      if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) continue
      const j = (ny * sz + nz) * sx + nx
      if (!clearAt(j)) continue
      const nl = lvl - 1 - extra(j)
      if (nl > L[j]) { L[j] = nl; queue[qt++] = j; if (qt === N) qt = 0 }
    }
  }
  return L
}

/** Sitios donde un jugador puede estar de pie: suelo firme y dos bloques libres encima. */
function standingCells (g, t) {
  const { sx, sy, sz, data } = g
  const plane = sx * sz
  const S = new Uint8Array(sx * sy * sz)
  const ok = (i, table) => data[i] !== G.UNKNOWN && table[data[i]] === 1
  for (let y = 1; y < sy - 1; y++) {
    for (let k = 0; k < plane; k++) {
      const i = y * plane + k
      if (ok(i - plane, t.stand) && ok(i, t.pass) && ok(i + plane, t.pass)) S[i] = 1
    }
  }
  return S
}

/** Caminando (sin doble salto ni launch pads): subir 1 bloque, bajar hasta 3. */
function reachable (g, S, start) {
  const { sx, sy, sz } = g
  const plane = sx * sz
  const R = new Uint8Array(S.length)
  if (start < 0) return R
  const queue = new Int32Array(S.length)
  let qh = 0; let qt = 0
  R[start] = 1; queue[qt++] = start
  while (qh < qt) {
    const i = queue[qh++]
    const y = Math.floor(i / plane); const r = i - y * plane; const z = Math.floor(r / sx); const x = r - z * sx
    for (const [dx, dz] of DIRS4) {
      const nx = x + dx; const nz = z + dz
      if (nx < 0 || nz < 0 || nx >= sx || nz >= sz) continue
      for (let dy = 1; dy >= -3; dy--) {
        const ny = y + dy
        if (ny < 1 || ny >= sy - 1) continue
        const j = (ny * sz + nz) * sx + nx
        if (!S[j]) continue
        if (dy === 1 && (y + 2 >= sy || !S[i])) continue
        if (R[j]) break
        R[j] = 1; queue[qt++] = j
        break
      }
    }
  }
  return R
}

/** Agrupa celdas marcadas (vecinas en 3D, incluidas diagonales en el plano) y devuelve los grupos. */
function clusters (g, mark, maxGroups = 500) {
  const { sx, sy, sz } = g
  const plane = sx * sz
  const seen = new Uint8Array(mark.length)
  const out = []
  for (let i = 0; i < mark.length && out.length < maxGroups; i++) {
    if (!mark[i] || seen[i]) continue
    const cells = [i]; seen[i] = 1
    for (let k = 0; k < cells.length; k++) {
      const c = cells[k]
      const y = Math.floor(c / plane); const r = c - y * plane; const z = Math.floor(r / sx); const x = r - z * sx
      for (let dy = -1; dy <= 1; dy++) {
        for (let dz = -1; dz <= 1; dz++) {
          for (let dx = -1; dx <= 1; dx++) {
            const nx = x + dx; const ny = y + dy; const nz = z + dz
            if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) continue
            const j = (ny * sz + nz) * sx + nx
            if (mark[j] && !seen[j]) { seen[j] = 1; cells.push(j) }
          }
        }
      }
    }
    out.push(cells)
  }
  return out
}

const toXYZ = (g, i) => {
  const plane = g.sx * g.sz
  const y = Math.floor(i / plane); const r = i - y * plane; const z = Math.floor(r / g.sx); const x = r - z * g.sx
  return [x + g.ox, y + g.oy, z + g.oz]
}

/** Bloques sueltos: grupos de 1 a 3 bloques que no tocan nada, ni siquiera en diagonal. */
function floatingBlocks (g, t, limit = 3) {
  const { sx, sy, sz, data } = g
  const plane = sx * sz
  const solid = (i) => data[i] !== G.UNKNOWN && !t.air[data[i]]
  const seen = new Uint8Array(data.length)
  const out = []
  for (let i = 0; i < data.length; i++) {
    if (seen[i] || !solid(i)) continue
    const cells = [i]; seen[i] = 1
    let big = false
    for (let k = 0; k < cells.length; k++) {
      const c = cells[k]
      const y = Math.floor(c / plane); const r = c - y * plane; const z = Math.floor(r / sx); const x = r - z * sx
      // 26 vecinos: dos bloques que se tocan en diagonal forman parte de la misma construcción.
      for (let dy = -1; dy <= 1; dy++) {
        for (let dz = -1; dz <= 1; dz++) {
          for (let dx = -1; dx <= 1; dx++) {
            if (!dx && !dy && !dz) continue
            const nx = x + dx; const ny = y + dy; const nz = z + dz
            if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) { big = true; continue }
            const j = (ny * sz + nz) * sx + nx
            if (data[j] === G.UNKNOWN) { big = true; continue }
            if (solid(j) && !seen[j]) { seen[j] = 1; cells.push(j) }
          }
        }
      }
    }
    if (!big && cells.length <= limit) {
      out.push({ at: toXYZ(g, cells[0]), size: cells.length, blocks: [...new Set(cells.map((c) => B.base(g.palette[data[c]])))] })
    }
  }
  return out
}

/** Agujeros: columnas vacías hasta el vacío rodeadas de suelo (6 de 8 vecinas con suelo a poca altura). */
function holes (g, t) {
  const { sx, sy, sz, data } = g
  const top = new Int16Array(sx * sz).fill(-1)
  for (let z = 0; z < sz; z++) {
    for (let x = 0; x < sx; x++) {
      for (let y = sy - 1; y >= 0; y--) {
        const v = data[(y * sz + z) * sx + x]
        if (v !== G.UNKNOWN && !t.air[v] && !t.plant[v] && !t.leaves[v]) { top[z * sx + x] = y; break }
      }
    }
  }
  const out = []
  for (let z = 1; z < sz - 1; z++) {
    for (let x = 1; x < sx - 1; x++) {
      if (top[z * sx + x] >= 0) continue
      const hs = []
      for (let dz = -1; dz <= 1; dz++) for (let dx = -1; dx <= 1; dx++) if (dx || dz) hs.push(top[(z + dz) * sx + x + dx])
      const ground = hs.filter((h) => h >= 0)
      if (ground.length >= 6 && Math.max(...ground) - Math.min(...ground) <= 3) {
        out.push({ at: [x + g.ox, Math.max(...ground) + g.oy + 1, z + g.oz] })
      }
    }
  }
  return { list: out, top }
}

function colorOf (name) {
  for (const [k, c] of COLORS) if (name.includes(k)) return c
  return [170, 170, 170]
}

/** Mapa visto desde arriba con lo encontrado encima. 4 px por bloque. */
function renderMap (g, t, top, marks) {
  const s = 4
  const W = g.sx * s; const H = g.sz * s
  const rgb = new Uint8Array(W * H * 3)
  const { sx, sz, data } = g
  const sky = [126, 182, 230]
  const put = (px, py, c) => { if (px < 0 || py < 0 || px >= W || py >= H) return; const o = (py * W + px) * 3; rgb[o] = c[0]; rgb[o + 1] = c[1]; rgb[o + 2] = c[2] }
  for (let z = 0; z < sz; z++) {
    for (let x = 0; x < sx; x++) {
      let c = sky; let h = -1
      for (let y = g.sy - 1; y >= 0; y--) {
        const v = data[(y * sz + z) * sx + x]
        if (v !== G.UNKNOWN && !t.air[v]) { c = colorOf(g.palette[v]); h = y; break }
      }
      // sombra según altura (más alto = más claro)
      const f = h < 0 ? 1 : 0.65 + 0.35 * (h / g.sy)
      const cc = h < 0 ? c : [c[0] * f, c[1] * f, c[2] * f].map((n) => Math.min(255, Math.round(n)))
      for (let py = 0; py < s; py++) for (let px = 0; px < s; px++) put(x * s + px, z * s + py, cc)
    }
  }
  const dot = (xyz, c, r = 2) => {
    const cx = (xyz[0] - g.ox) * s + 2; const cz = (xyz[2] - g.oz) * s + 2
    for (let dy = -r; dy <= r; dy++) for (let dx = -r; dx <= r; dx++) if (dx * dx + dy * dy <= r * r + 1) put(cx + dx, cz + dy, c)
  }
  const ring = (xyz, c, r) => {
    const cx = (xyz[0] - g.ox) * s + 2; const cz = (xyz[2] - g.oz) * s + 2
    for (let a = 0; a < 360; a += 4) { const rad = a * Math.PI / 180; put(Math.round(cx + r * Math.cos(rad)), Math.round(cz + r * Math.sin(rad)), c) }
  }
  // zonas oscuras: cuadros rayados rojo/negro (no se confunden con las manzanas de los árboles)
  for (const m of marks.dark) {
    const bx = (m[0] - g.ox) * s; const bz = (m[2] - g.oz) * s
    for (let py = 0; py < s; py++) for (let px = 0; px < s; px++) put(bx + px, bz + py, (px + py) % 2 ? [255, 50, 50] : [40, 0, 0])
  }
  for (const m of marks.floating) ring(m, [255, 0, 255], 7)
  for (const m of marks.holes) ring(m, [20, 20, 20], 6)
  for (const m of marks.unreachable) ring(m, [255, 140, 0], 9)
  for (const m of marks.points) dot(m.at, m.color, 4)
  return { png: png.encode(W, H, rgb), width: W, height: H }
}

/**
 * Análisis completo. points: { nombre: [x,y,z] } (spawn, NPCs, parkour...). spawn es obligatorio para la accesibilidad.
 */
function analyze (g, opts = {}) {
  const t0 = Date.now()
  const t = classify(g)
  const findings = []
  const suggestions = []
  const N = g.data.length
  let unknown = 0; let solidCount = 0
  const counts = new Map()
  for (let i = 0; i < N; i++) {
    const v = g.data[i]
    if (v === G.UNKNOWN) { unknown++; continue }
    if (!t.air[v]) { solidCount++; const b = B.base(g.palette[v]); counts.set(b, (counts.get(b) || 0) + 1) }
  }
  const L = computeLight(g, t)
  const S = standingCells(g, t)

  // Punto de partida: el spawn (o el sitio de pie más cercano a él).
  const nearestStanding = (p, maxD = 2) => {
    if (!p) return -1
    let best = -1; let bd = 1e9
    const bx = Math.floor(p[0]); const by = Math.floor(p[1]); const bz = Math.floor(p[2])
    for (let dy = -maxD; dy <= maxD; dy++) {
      for (let dz = -maxD; dz <= maxD; dz++) {
        for (let dx = -maxD; dx <= maxD; dx++) {
          const x = bx + dx; const y = by + dy; const z = bz + dz
          if (!G.inside(g, x, y, z)) continue
          const i = G.idx(g, x, y, z)
          const d = dx * dx + dy * dy * 2 + dz * dz
          if (S[i] && d < bd) { bd = d; best = i }
        }
      }
    }
    return best
  }
  const points = opts.points || {}
  const spawnIdx = nearestStanding(points.spawn, 1)
  if (points.spawn && spawnIdx < 0) {
    findings.push({ sev: 'ALTO', kind: 'spawn', title: 'El spawn no es un sitio seguro', detail: `En ${points.spawn.join(', ')} no hay suelo firme con dos bloques libres encima.`, at: points.spawn })
  }
  const R = reachable(g, S, spawnIdx)
  let standCount = 0; let reachCount = 0
  for (let i = 0; i < N; i++) { if (S[i]) standCount++; if (R[i]) reachCount++ }

  // Puntos importantes: ¿se llega caminando desde el spawn?
  const pointMarks = []
  const unreachable = []
  const pointColors = { spawn: [255, 220, 0], parkour: [150, 80, 220], leaderboard: [150, 80, 220] }
  for (const [name, p] of Object.entries(points)) {
    if (!p) continue
    const i = nearestStanding(p, 3)
    const color = pointColors[name] || [0, 220, 230]
    pointMarks.push({ name, at: p, color })
    if (name === 'spawn' || name === 'leaderboard') continue
    if (i < 0) {
      findings.push({ sev: 'MEDIO', kind: 'punto', title: `${name}: no hay suelo cerca`, detail: `Alrededor de ${p.map((n) => Math.round(n)).join(', ')} no hay ningún sitio donde estar de pie.`, at: p })
    } else if (spawnIdx >= 0 && !R[i]) {
      unreachable.push(p)
      findings.push({ sev: 'MEDIO', kind: 'accesible', title: `${name}: no se llega caminando desde el spawn`, detail: 'Hace falta doble salto, launch pad o volar. Revisa que haya un camino (escaleras o rampa).', at: p })
    }
  }

  // Zonas oscuras donde la gente camina (luz < 8 con el sol de mediodía).
  const darkMark = new Uint8Array(N)
  let darkCount = 0
  for (let i = 0; i < N; i++) if (R[i] && L[i] < 8) { darkMark[i] = 1; darkCount++ }
  const dark = clusters(g, darkMark).filter((c) => c.length >= 4).sort((a, b) => b.length - a.length)
  const darkPoints = []
  for (const c of dark.slice(0, 12)) {
    const xyz = c.map((i) => toXYZ(g, i))
    const cx = xyz.reduce((s, p) => s + p[0], 0) / xyz.length
    const cz = xyz.reduce((s, p) => s + p[2], 0) / xyz.length
    // la celda más cercana al centro con sitio para una farola (4 bloques libres encima)
    let best = null; let bd = 1e9
    for (const p of xyz) {
      const d = (p[0] - cx) ** 2 + (p[2] - cz) ** 2
      let free = true
      for (let h = 0; h < 4 && free; h++) { const n = G.get(g, p[0], p[1] + h, p[2]); free = B.isAir(n) || B.isPlant(n) }
      if (free && d < bd) { bd = d; best = p }
    }
    const minL = Math.min(...c.map((i) => L[i]))
    const at = best || xyz[0]
    darkPoints.push(...xyz)
    findings.push({ sev: c.length >= 20 ? 'MEDIO' : 'BAJO', kind: 'oscuro', title: `Zona oscura de ${c.length} bloques`, detail: `Luz mínima ${minL} (de 15) cerca de ${at.join(', ')}. Los jugadores caminan por aquí.`, at })
    // Bajo techo (interior): farol colgado del techo. Al aire libre: farola.
    const spot = best || xyz[0]
    let covered = false
    for (let h = 4; h <= 10 && !covered; h++) { const n = G.get(g, spot[0], spot[1] + h, spot[2]); covered = n != null && !B.isAir(n) && !B.isPlant(n) }
    if (!best) covered = true
    suggestions.push({ template: covered ? 'farol-colgante' : 'farola', x: spot[0], y: spot[1], z: spot[2],
      reason: `ilumina una zona oscura de ${c.length} bloques (luz ${minL})${covered ? ', bajo techo' : ''}` })
  }

  // Bloques sueltos flotando.
  const floating = floatingBlocks(g, t)
  for (const f of floating.slice(0, 30)) {
    findings.push({ sev: 'BAJO', kind: 'flotante', title: `Bloque suelto flotando (${f.blocks.join(', ')})`, detail: `${f.size} bloque(s) sin nada alrededor en ${f.at.join(', ')}. Puede ser un resto de construcción.`, at: f.at })
  }
  const hole = holes(g, t)
  for (const h of hole.list.slice(0, 30)) {
    findings.push({ sev: 'MEDIO', kind: 'agujero', title: 'Agujero al vacío', detail: `En ${h.at.join(', ')} hay un hueco que cae hasta el vacío rodeado de suelo.`, at: h.at })
  }

  const map = renderMap(g, t, hole.top, {
    dark: darkPoints, floating: floating.map((f) => f.at), holes: hole.list.map((h) => h.at), unreachable, points: pointMarks
  })
  const top = [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, 12)
  const order = { CRÍTICO: 0, ALTO: 1, MEDIO: 2, BAJO: 3 }
  findings.sort((a, b) => order[a.sev] - order[b.sev])
  const stats = {
    area: `${g.sx}×${g.sy}×${g.sz} desde ${g.ox}, ${g.oy}, ${g.oz}`,
    blocks: solidCount, unknown, standing: standCount, reachable: reachCount,
    reachablePct: standCount ? Math.round(100 * reachCount / standCount) : 0,
    darkCells: darkCount, floating: floating.length, holes: hole.list.length, topBlocks: top, ms: Date.now() - t0
  }
  const summary = `${findings.length} hallazgos: ${dark.length} zonas oscuras, ${floating.length} bloques sueltos, ${hole.list.length} agujeros, ` +
    `${unreachable.length} puntos sin camino. Se llega caminando al ${stats.reachablePct}% de los sitios pisables.`
  return { summary, stats, findings, suggestions, map }
}

module.exports = { analyze, computeLight, standingCells, reachable, classify }
