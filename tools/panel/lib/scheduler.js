/*
 * Tareas programadas del panel (como los hostings): reiniciar un servidor, copia de seguridad o un comando de
 * consola, cada día a una hora o cada N horas. Se guardan en runtime/panel/schedule.json. Usa la hora de la PC.
 */
'use strict'

const fs = require('fs')
const path = require('path')
const crypto = require('crypto')

const KINDS = ['restart', 'restart-survival', 'backup', 'command']

function validate (t, services) {
  const out = { id: t.id || crypto.randomBytes(6).toString('hex'), name: String(t.name || '').slice(0, 60).trim(), enabled: t.enabled !== false }
  if (!out.name) throw new Error('Ponle un nombre a la tarea.')
  if (t.when && t.when.type === 'daily') {
    if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(String(t.when.time))) throw new Error('Hora no válida (usa HH:MM).')
    out.when = { type: 'daily', time: t.when.time }
  } else if (t.when && t.when.type === 'interval') {
    const h = Number(t.when.hours)
    if (!Number.isInteger(h) || h < 1 || h > 168) throw new Error('Cada cuántas horas: entre 1 y 168.')
    out.when = { type: 'interval', hours: h }
  } else throw new Error('Elige cuándo se ejecuta.')
  if (!KINDS.includes(t.action)) throw new Error('Acción desconocida.')
  out.action = t.action
  if (t.action === 'restart' || t.action === 'command') {
    if (!services[t.service] || ['task'].includes(services[t.service].kind)) throw new Error('Elige un servidor.')
    out.service = t.service
  }
  if (t.action === 'command') {
    out.command = String(t.command || '').replace(/^\//, '').trim().slice(0, 300)
    if (!out.command) throw new Error('Escribe el comando.')
  }
  out.lastRun = t.lastRun || 0
  return out
}

class Scheduler {
  constructor (dir, run, log) {
    this.file = path.join(dir, 'schedule.json')
    this.dir = dir
    this.run = run // async (task) => void
    this.log = log
    try { this.tasks = JSON.parse(fs.readFileSync(this.file, 'utf8')).tasks || [] } catch { this.tasks = [] }
  }

  save () {
    fs.mkdirSync(this.dir, { recursive: true })
    fs.writeFileSync(this.file + '.tmp', JSON.stringify({ tasks: this.tasks }, null, 2))
    fs.renameSync(this.file + '.tmp', this.file)
  }

  upsert (t, services) {
    const v = validate(t, services)
    const i = this.tasks.findIndex((x) => x.id === v.id)
    if (i >= 0) { v.lastRun = this.tasks[i].lastRun; this.tasks[i] = v } else this.tasks.push(v)
    this.save()
    return v
  }

  remove (id) {
    this.tasks = this.tasks.filter((t) => t.id !== id)
    this.save()
  }

  due (t, now) {
    if (!t.enabled) return false
    if (t.when.type === 'interval') return (t.lastRun || this.started) <= now - t.when.hours * 3600000
    const d = new Date(now)
    const [h, m] = t.when.time.split(':').map(Number)
    const at = new Date(d.getFullYear(), d.getMonth(), d.getDate(), h, m).getTime()
    return now >= at && now - at < 10 * 60000 && (t.lastRun || 0) < at
  }

  start () {
    this.started = Date.now()
    setInterval(() => this.tick(), 20000)
  }

  async tick () {
    const now = Date.now()
    for (const t of this.tasks) {
      if (!this.due(t, now)) continue
      t.lastRun = now
      this.save()
      this.log(`Tarea programada "${t.name}"`)
      try { await this.run(t) } catch (e) { this.log(`Tarea programada "${t.name}" falló: ${e.message}`) }
    }
  }
}

module.exports = { Scheduler }
