/*
 * Administrador de archivos del panel: solo dentro de runtime/ (servidores, proxy, plugins, configs).
 * - Nunca muestra ni deja editar secretos (contraseñas de la base de datos, la clave de playit, las cuentas del panel).
 * - Los archivos con claves de pago (Stripe, Clip) solo los abre el dueño.
 * - Al guardar, deja una copia del archivo anterior (nombre.bak-panel-AAAAMMDD-HHMMSS). No borra nada.
 */
'use strict'

const fs = require('fs')
const path = require('path')

const MAX_TEXT = 2 * 1024 * 1024
const TEXT_EXT = new Set(['.yml', '.yaml', '.json', '.properties', '.toml', '.txt', '.conf', '.cfg', '.log', '.md', '.csv', '.sk', '.mcmeta', '.ini', '.xml', '.js', '.lang', ''])
// Rutas (relativas a runtime/, con /) que nadie ve desde el panel.
const HIDDEN = [/^secrets\.json$/i, /^panel(\/|$)/i, /^playit\/.*\.toml$/i, /^mariadb\/data(\/|$)/i, /^node(\/|$)/i, /(^|\/)\.git(\/|$)/]
const PAYMENT = /sk_(live|test)_[0-9A-Za-z]|rk_(live|test)_|whsec_[0-9A-Za-z]|clip[-_ ]?(api[-_ ]?)?(key|secret|token)\s*[:=]\s*\S{8,}/i

class Files {
  constructor (root) { this.root = path.resolve(root) }

  rel (p) {
    const clean = String(p || '').replace(/\\/g, '/').replace(/^\/+/, '')
    const abs = path.resolve(this.root, clean)
    if (abs !== this.root && !abs.startsWith(this.root + path.sep)) throw new Error('Ruta fuera de la carpeta permitida.')
    const r = path.relative(this.root, abs).split(path.sep).join('/')
    if (r && HIDDEN.some((re) => re.test(r))) throw new Error('Ese archivo está protegido.')
    return { abs, rel: r }
  }

  list (p) {
    const { abs, rel } = this.rel(p)
    const st = fs.statSync(abs)
    if (!st.isDirectory()) throw new Error('No es una carpeta.')
    const items = []
    for (const d of fs.readdirSync(abs, { withFileTypes: true })) {
      const r = (rel ? rel + '/' : '') + d.name
      if (HIDDEN.some((re) => re.test(r))) continue
      let size = 0; let mtime = 0
      try { const s = fs.statSync(path.join(abs, d.name)); size = s.size; mtime = s.mtimeMs } catch {}
      items.push({ name: d.name, dir: d.isDirectory(), size, mtime, text: !d.isDirectory() && TEXT_EXT.has(path.extname(d.name).toLowerCase()) })
    }
    items.sort((a, b) => (b.dir - a.dir) || a.name.localeCompare(b.name))
    return { path: rel, items }
  }

  read (p, role) {
    const { abs, rel } = this.rel(p)
    const st = fs.statSync(abs)
    if (!st.isFile()) throw new Error('No es un archivo.')
    if (!TEXT_EXT.has(path.extname(abs).toLowerCase())) throw new Error('Solo se pueden abrir archivos de texto.')
    if (st.size > MAX_TEXT) throw new Error('El archivo es demasiado grande para abrirlo aquí (más de 2 MB).')
    const text = fs.readFileSync(abs, 'utf8')
    if (role !== 'dueno' && PAYMENT.test(text)) throw new Error('Este archivo tiene claves de pago: solo lo puede abrir el dueño.')
    return { path: rel, text, mtime: st.mtimeMs }
  }

  /** Guarda un archivo de texto que ya existe. mtime evita pisar cambios hechos por otro mientras lo editabas. */
  write (p, text, mtime, role) {
    const { abs, rel } = this.rel(p)
    const st = fs.statSync(abs)
    if (!st.isFile()) throw new Error('No es un archivo.')
    if (!TEXT_EXT.has(path.extname(abs).toLowerCase())) throw new Error('Solo se pueden editar archivos de texto.')
    if (typeof text !== 'string' || Buffer.byteLength(text) > MAX_TEXT) throw new Error('Texto no válido o demasiado grande.')
    const old = fs.readFileSync(abs, 'utf8')
    if (role !== 'dueno' && (PAYMENT.test(old) || PAYMENT.test(text))) throw new Error('Este archivo tiene claves de pago: solo lo puede editar el dueño.')
    if (mtime && Math.abs(st.mtimeMs - Number(mtime)) > 1) throw new Error('Alguien cambió este archivo mientras lo editabas. Vuelve a abrirlo.')
    const d = new Date()
    const stamp = d.getFullYear() + String(d.getMonth() + 1).padStart(2, '0') + String(d.getDate()).padStart(2, '0') + '-' +
      String(d.getHours()).padStart(2, '0') + String(d.getMinutes()).padStart(2, '0') + String(d.getSeconds()).padStart(2, '0')
    fs.copyFileSync(abs, `${abs}.bak-panel-${stamp}`)
    const tmp = abs + '.tmp-panel'
    fs.writeFileSync(tmp, text)
    fs.renameSync(tmp, abs)
    return { path: rel, mtime: fs.statSync(abs).mtimeMs }
  }

  stream (p) {
    const { abs } = this.rel(p)
    const st = fs.statSync(abs)
    if (!st.isFile()) throw new Error('No es un archivo.')
    return { abs, size: st.size, name: path.basename(abs) }
  }
}

module.exports = { Files, PAYMENT }
