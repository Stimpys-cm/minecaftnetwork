/*
 * Pregunta a un servidor de Minecraft Java cuántos jugadores tiene (Server List Ping), como hace el menú de
 * multijugador. Se usa con los servidores Paper (127.0.0.1), nunca con el proxy público.
 */
'use strict'

const net = require('net')

function varint (n) {
  const out = []
  do { let b = n & 0x7f; n >>>= 7; if (n) b |= 0x80; out.push(b) } while (n)
  return Buffer.from(out)
}

function readVarint (buf, off) {
  let n = 0; let shift = 0; let b
  do {
    if (off >= buf.length) return null
    b = buf[off++]
    n |= (b & 0x7f) << shift
    shift += 7
    if (shift > 35) throw new Error('varint')
  } while (b & 0x80)
  return [n, off]
}

function packet (id, payload) {
  const body = Buffer.concat([varint(id), payload])
  return Buffer.concat([varint(body.length), body])
}

function ping (port, host = '127.0.0.1', timeout = 2500) {
  return new Promise((resolve) => {
    const sock = net.connect({ host, port })
    let buf = Buffer.alloc(0)
    const done = (v) => { sock.destroy(); resolve(v) }
    sock.setTimeout(timeout, () => done(null))
    sock.on('error', () => done(null))
    sock.on('connect', () => {
      const h = Buffer.from(host)
      const port16 = Buffer.alloc(2); port16.writeUInt16BE(port)
      sock.write(packet(0, Buffer.concat([varint(767), varint(h.length), h, port16, varint(1)])))
      sock.write(packet(0, Buffer.alloc(0)))
    })
    sock.on('data', (d) => {
      buf = Buffer.concat([buf, d])
      try {
        const len = readVarint(buf, 0)
        if (!len || buf.length < len[1] + len[0]) return
        let off = len[1]
        const id = readVarint(buf, off); off = id[1]
        const sl = readVarint(buf, off); off = sl[1]
        const j = JSON.parse(buf.slice(off, off + sl[0]).toString('utf8'))
        const p = j.players || {}
        done({ online: p.online || 0, max: p.max || 0, sample: (p.sample || []).map((s) => s.name).filter(Boolean), version: j.version && j.version.name })
      } catch { done(null) }
    })
  })
}

module.exports = { ping }
