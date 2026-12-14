/*
 * Uso de CPU y memoria: de la PC entera (os) y de cada proceso que encendió el panel.
 * En Windows lee los procesos con un solo Get-Process cada pocos segundos (oculto); en Linux, /proc.
 * Guarda los últimos 10 minutos para las gráficas.
 */
'use strict'

const os = require('os')
const fs = require('fs')
const { execFile } = require('child_process')

const IS_WIN = process.platform === 'win32'
const KEEP = 120 // puntos (cada 5 s = 10 min)

function cpuTimes () {
  let idle = 0; let total = 0
  for (const c of os.cpus()) { for (const v of Object.values(c.times)) total += v; idle += c.times.idle }
  return { idle, total }
}

function readProcs (pids) {
  if (!pids.length) return Promise.resolve({})
  if (!IS_WIN) {
    const out = {}
    const tick = 100
    for (const pid of pids) {
      try {
        const st = fs.readFileSync(`/proc/${pid}/stat`, 'utf8').split(') ')[1].split(' ')
        const rss = Number(fs.readFileSync(`/proc/${pid}/statm`, 'utf8').split(' ')[1]) * 4096
        out[pid] = { cpu: (Number(st[11]) + Number(st[12])) / tick, mem: rss }
      } catch {}
    }
    return Promise.resolve(out)
  }
  return new Promise((resolve) => {
    const cmd = `Get-Process -Id ${pids.join(',')} -ErrorAction SilentlyContinue | ForEach-Object { "$($_.Id) $($_.CPU) $($_.WorkingSet64)" }`
    execFile('powershell', ['-NoProfile', '-NonInteractive', '-Command', cmd], { windowsHide: true, timeout: 8000 }, (err, out) => {
      const res = {}
      if (!err) {
        for (const line of String(out).split(/\r?\n/)) {
          const [pid, cpu, mem] = line.trim().split(' ')
          if (pid) res[pid] = { cpu: Number(String(cpu).replace(',', '.')) || 0, mem: Number(mem) || 0 }
        }
      }
      resolve(res)
    })
  })
}

class Metrics {
  constructor (getProcs) {
    this.getProcs = getProcs // () => [{ id, pid }]
    this.system = [] // { t, cpu, mem }
    this.procs = {} // id -> [{ t, cpu, mem }]
    this.lastCpu = cpuTimes()
    this.lastProc = {} // pid -> { t, cpu }
    this.cores = os.cpus().length
    this.timer = null
  }

  start () {
    const tick = () => this.sample().catch(() => {}).finally(() => { this.timer = setTimeout(tick, 5000) })
    tick()
  }

  stop () { clearTimeout(this.timer) }

  async sample () {
    const t = Date.now()
    const c = cpuTimes()
    const dt = c.total - this.lastCpu.total
    const cpu = dt > 0 ? Math.round(1000 * (1 - (c.idle - this.lastCpu.idle) / dt)) / 10 : 0
    this.lastCpu = c
    const mem = os.totalmem() - os.freemem()
    this.system.push({ t, cpu, mem })
    if (this.system.length > KEEP) this.system.shift()

    const list = this.getProcs().filter((p) => p.pid)
    const data = await readProcs(list.map((p) => p.pid))
    const seen = new Set()
    for (const p of list) {
      const d = data[p.pid]
      if (!d) continue
      seen.add(p.pid)
      const prev = this.lastProc[p.pid]
      // % de UN núcleo, como los hostings (200 % = dos núcleos llenos).
      const pct = prev ? Math.max(0, Math.round(1000 * (d.cpu - prev.cpu) / ((t - prev.t) / 1000)) / 10) : 0
      this.lastProc[p.pid] = { t, cpu: d.cpu }
      const arr = this.procs[p.id] = this.procs[p.id] || []
      arr.push({ t, cpu: pct, mem: d.mem })
      if (arr.length > KEEP) arr.shift()
    }
    for (const pid of Object.keys(this.lastProc)) if (!seen.has(Number(pid)) && !seen.has(pid)) delete this.lastProc[pid]
  }

  snapshot () {
    const cur = {}
    for (const [id, arr] of Object.entries(this.procs)) cur[id] = arr[arr.length - 1] || null
    let disk = null
    try {
      if (fs.statfsSync) {
        const s = fs.statfsSync(process.cwd())
        disk = { total: s.blocks * s.bsize, free: s.bavail * s.bsize }
      }
    } catch {}
    return {
      cores: this.cores,
      totalMem: os.totalmem(),
      uptime: os.uptime(),
      host: os.hostname(),
      disk,
      system: this.system,
      current: cur,
      history: this.procs
    }
  }

  forget (id) { delete this.procs[id] }
}

module.exports = { Metrics }
