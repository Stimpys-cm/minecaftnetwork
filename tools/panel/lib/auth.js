/*
 * Cuentas del panel: usuarios con contraseña (scrypt), roles y sesiones por cookie.
 * Todo en runtime/panel/users.json. Sin dependencias.
 *
 * Roles (de más a menos):
 *   dueno      todo, incluidas las cuentas, la instalación y el acceso remoto
 *   admin      encender/apagar, consola, archivos, copias, tareas programadas
 *   moderador  ver todo, reiniciar servidores de juego, consola con comandos de moderación
 *   observador solo ver
 */
'use strict'

const fs = require('fs')
const path = require('path')
const crypto = require('crypto')

const ROLES = ['observador', 'moderador', 'admin', 'dueno']
const ROLE_NAMES = { dueno: 'Dueño', admin: 'Administrador', moderador: 'Moderador', observador: 'Observador' }

// Qué puede hacer cada rol. El servidor lo comprueba en cada petición; la página solo esconde botones.
const PERMS = {
  'ver': 'observador',
  'consola.ver': 'observador',
  'servidor.reiniciar': 'moderador',
  'consola.moderar': 'moderador',
  'servidor.encender': 'admin',
  'servidor.apagar': 'admin',
  'consola.todo': 'admin',
  'archivos.ver': 'admin',
  'archivos.editar': 'admin',
  'copias': 'admin',
  'tareas': 'admin',
  'actividad': 'admin',
  'herramientas': 'admin',
  'usuarios': 'dueno',
  'instalar': 'dueno',
  'ajustes': 'dueno'
}

function can (role, perm) {
  const need = PERMS[perm]
  if (!need) return false
  return ROLES.indexOf(role) >= ROLES.indexOf(need)
}

function hash (password, salt) {
  return crypto.scryptSync(String(password), salt, 64, { N: 16384, r: 8, p: 1 }).toString('hex')
}

function validName (n) { return /^[A-Za-z0-9_.-]{3,24}$/.test(String(n || '')) }
function validPassword (p) { return typeof p === 'string' && p.length >= 8 && p.length <= 200 }

class Auth {
  constructor (dir) {
    this.dir = dir
    this.file = path.join(dir, 'users.json')
    this.sessions = new Map() // id -> { user, role, expires, csrf, ip }
    this.fails = new Map() // ip -> { n, until }
    this.load()
  }

  load () {
    try { this.users = JSON.parse(fs.readFileSync(this.file, 'utf8')).users || [] } catch { this.users = [] }
  }

  save () {
    fs.mkdirSync(this.dir, { recursive: true })
    const tmp = this.file + '.tmp'
    fs.writeFileSync(tmp, JSON.stringify({ users: this.users }, null, 2))
    fs.renameSync(tmp, this.file)
  }

  list () {
    return this.users.map((u) => ({ name: u.name, role: u.role, created: u.created, lastLogin: u.lastLogin || null, disabled: !!u.disabled }))
  }

  find (name) { return this.users.find((u) => u.name.toLowerCase() === String(name || '').toLowerCase()) }

  create (name, password, role) {
    if (!validName(name)) throw new Error('El usuario debe tener de 3 a 24 letras, números, punto, guion o guion bajo.')
    if (!validPassword(password)) throw new Error('La contraseña debe tener al menos 8 caracteres.')
    if (!ROLES.includes(role)) throw new Error('Rol desconocido.')
    if (this.find(name)) throw new Error('Ese usuario ya existe.')
    const salt = crypto.randomBytes(16).toString('hex')
    this.users.push({ name, role, salt, hash: hash(password, salt), created: Date.now() })
    this.save()
  }

  update (name, changes) {
    const u = this.find(name)
    if (!u) throw new Error('No existe ese usuario.')
    if (changes.role !== undefined) {
      if (!ROLES.includes(changes.role)) throw new Error('Rol desconocido.')
      if (u.role === 'dueno' && changes.role !== 'dueno' && this.users.filter((x) => x.role === 'dueno' && !x.disabled).length <= 1) {
        throw new Error('Tiene que quedar al menos un dueño.')
      }
      u.role = changes.role
    }
    if (changes.password !== undefined) {
      if (!validPassword(changes.password)) throw new Error('La contraseña debe tener al menos 8 caracteres.')
      u.salt = crypto.randomBytes(16).toString('hex')
      u.hash = hash(changes.password, u.salt)
    }
    if (changes.disabled !== undefined) {
      if (changes.disabled && u.role === 'dueno' && this.users.filter((x) => x.role === 'dueno' && !x.disabled).length <= 1) {
        throw new Error('Tiene que quedar al menos un dueño activo.')
      }
      u.disabled = !!changes.disabled
    }
    this.save()
    // Cualquier cambio cierra sus sesiones abiertas: vuelve a entrar con lo nuevo.
    for (const [id, s] of this.sessions) if (s.user.toLowerCase() === u.name.toLowerCase()) this.sessions.delete(id)
  }

  /** Comprueba usuario y contraseña. Bloquea 5 minutos una IP tras 5 fallos seguidos. */
  login (name, password, ip) {
    const f = this.fails.get(ip)
    if (f && f.until > Date.now()) throw new Error('Demasiados intentos. Espera unos minutos.')
    const u = this.find(name)
    const ok = u && !u.disabled && crypto.timingSafeEqual(Buffer.from(hash(password, u.salt), 'hex'), Buffer.from(u.hash, 'hex'))
    if (!ok) {
      const n = (f && f.until <= Date.now() ? 0 : (f ? f.n : 0)) + 1
      this.fails.set(ip, { n, until: n >= 5 ? Date.now() + 300000 : 0 })
      throw new Error('Usuario o contraseña incorrectos.')
    }
    this.fails.delete(ip)
    u.lastLogin = Date.now()
    this.save()
    return this.newSession(u.name, u.role, ip)
  }

  newSession (user, role, ip) {
    const id = crypto.randomBytes(32).toString('hex')
    const s = { user, role, ip, csrf: crypto.randomBytes(16).toString('hex'), expires: Date.now() + 12 * 3600000 }
    this.sessions.set(id, s)
    return { id, session: s }
  }

  get (id) {
    const s = id && this.sessions.get(id)
    if (!s) return null
    if (s.expires < Date.now()) { this.sessions.delete(id); return null }
    // El rol puede haber cambiado: se lee siempre del usuario (las sesiones del enlace local no tienen usuario).
    const u = this.find(s.user)
    if (u) { if (u.disabled) { this.sessions.delete(id); return null } s.role = u.role }
    return s
  }

  logout (id) { this.sessions.delete(id) }
}

module.exports = { Auth, ROLES, ROLE_NAMES, PERMS, can }
