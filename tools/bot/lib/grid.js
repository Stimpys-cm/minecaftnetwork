'use strict'
/*
 * Cuadrícula de bloques: lo que el bot "ve". La misma estructura sale de un .mcnmap (lobby guardado) o de los
 * chunks que el bot tiene cargados, y así el análisis funciona igual en los dos casos.
 *   { ox, oy, oz, sx, sy, sz, palette: ['minecraft:stone', ...], data: Uint16Array (índice en palette) }
 * UNKNOWN (0xFFFF) = posición sin cargar.
 */
const fs = require('fs')
const zlib = require('zlib')

const UNKNOWN = 0xFFFF

function makeGrid (ox, oy, oz, sx, sy, sz) {
  return { ox, oy, oz, sx, sy, sz, palette: ['minecraft:air'], data: new Uint16Array(sx * sy * sz), markers: {} }
}

const idx = (g, x, y, z) => ((y - g.oy) * g.sz + (z - g.oz)) * g.sx + (x - g.ox)
const inside = (g, x, y, z) => x >= g.ox && y >= g.oy && z >= g.oz && x < g.ox + g.sx && y < g.oy + g.sy && z < g.oz + g.sz

/** Nombre completo con estados (minecraft:oak_stairs[facing=north,...]) o null si no se conoce. */
function get (g, x, y, z) {
  if (!inside(g, x, y, z)) return null
  const v = g.data[idx(g, x, y, z)]
  return v === UNKNOWN ? null : g.palette[v]
}

/** Lee un .mcnmap (formato de /lobby save). */
function readMcnmap (file) {
  const buf = zlib.gunzipSync(fs.readFileSync(file))
  let i = 0
  const int = () => { const v = buf.readInt32BE(i); i += 4; return v }
  if (int() !== 0x4D434E4D) throw new Error('no es un .mcnmap')
  int() // versión
  const [sx, sy, sz, ox, oy, oz] = [int(), int(), int(), int(), int(), int()]
  const n = int()
  const palette = []
  for (let k = 0; k < n; k++) {
    const len = buf.readUInt16BE(i); i += 2
    palette.push(buf.toString('utf8', i, i + len)); i += len
  }
  const total = sx * sy * sz
  const data = new Uint16Array(total)
  const varint = () => {
    let v = 0; let shift = 0
    for (;;) {
      const c = buf[i++]
      v += (c & 0x7F) * 2 ** shift
      if (!(c & 0x80)) return v
      shift += 7
    }
  }
  let pos = 0
  while (pos < total) {
    const run = varint(); const id = varint()
    data.fill(id, pos, pos + run)
    pos += run
  }
  const len = int()
  let markers = {}
  try { markers = JSON.parse(buf.toString('utf8', i, i + len)) } catch {}
  return { ox, oy, oz, sx, sy, sz, palette, data, markers }
}

/**
 * Copia a una cuadrícula los bloques que el bot tiene cargados (mineflayer).
 * Recorre chunk a chunk: mucho más rápido que pedir bloque a bloque.
 */
function fromBot (bot, box) {
  const g = makeGrid(box.x1, box.y1, box.z1, box.x2 - box.x1 + 1, box.y2 - box.y1 + 1, box.z2 - box.z1 + 1)
  g.data.fill(UNKNOWN)
  const pal = new Map([['minecraft:air', 0]])
  const byState = bot.registry.blocksByStateId
  const stateName = new Map()
  const nameOf = (sid) => {
    let n = stateName.get(sid)
    if (n !== undefined) return n
    const b = byState[sid]
    if (!b) n = 'minecraft:air'
    else {
      let props = ''
      try {
        const Block = require('prismarine-block')(bot.registry)
        const blk = Block.fromStateId(sid, 0)
        const p = blk.getProperties()
        const keys = Object.keys(p)
        if (keys.length) props = '[' + keys.sort().map((k) => `${k}=${p[k]}`).join(',') + ']'
      } catch {}
      n = 'minecraft:' + b.name + props
    }
    stateName.set(sid, n)
    return n
  }
  const { Vec3 } = require('vec3')
  for (let cx = Math.floor(box.x1 / 16); cx <= Math.floor(box.x2 / 16); cx++) {
    for (let cz = Math.floor(box.z1 / 16); cz <= Math.floor(box.z2 / 16); cz++) {
      const col = bot.world.getColumn(cx, cz)
      if (!col) continue
      const xa = Math.max(box.x1, cx * 16); const xb = Math.min(box.x2, cx * 16 + 15)
      const za = Math.max(box.z1, cz * 16); const zb = Math.min(box.z2, cz * 16 + 15)
      const local = new Vec3(0, 0, 0)
      for (let y = box.y1; y <= box.y2; y++) {
        local.y = y
        for (let z = za; z <= zb; z++) {
          local.z = z - cz * 16
          for (let x = xa; x <= xb; x++) {
            local.x = x - cx * 16
            const sid = col.getBlockStateId(local)
            const name = nameOf(sid)
            let p = pal.get(name)
            if (p === undefined) { p = g.palette.length; g.palette.push(name); pal.set(name, p) }
            g.data[idx(g, x, y, z)] = p
          }
        }
      }
    }
  }
  return g
}

module.exports = { UNKNOWN, makeGrid, idx, inside, get, readMcnmap, fromBot }
