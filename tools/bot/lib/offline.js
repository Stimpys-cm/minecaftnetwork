'use strict'
/*
 * Análisis del lobby guardado (lobby.mcnmap) sin que el bot esté conectado ni la network encendida.
 * Usa los puntos guardados en el propio mapa (spawn, NPCs, parkour). No incluye la pantalla.
 */
const fs = require('fs')
const path = require('path')
const Grid = require('./grid.js')
const { analyze } = require('./analyze.js')

function pointsFromMarkers (m) {
  const pts = {}
  if (m.spawn) pts.spawn = m.spawn.slice(0, 3)
  for (const n of m.npcs || []) pts[`NPC ${n.mode}`] = n.pos.slice(0, 3)
  if (m.parkour && m.parkour.start) pts.parkour = m.parkour.start.slice(0, 3)
  return pts
}

function analyzeSaved (root, file) {
  file = file || path.join(root, 'runtime', 'lobby', 'plugins', 'NetworkLobby', 'lobby.mcnmap')
  if (!fs.existsSync(file)) throw new Error('no hay lobby guardado (usa "lobby save" en la consola del lobby)')
  const g = Grid.readMcnmap(file)
  const r = analyze(g, { points: pointsFromMarkers(g.markers || {}) })
  const id = `${new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14)}-guardado`
  const base = path.join(root, 'runtime', 'bot', 'analysis')
  const dir = path.join(base, id)
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(path.join(dir, 'map.png'), r.map.png)
  const report = { id, time: new Date().toISOString(), server: 'lobby (guardado)', position: path.basename(file), summary: r.summary,
    loadedPct: 100, stats: r.stats, findings: r.findings, suggestions: r.suggestions,
    screen: { sidebar: null, tab: { header: '', footer: '', players: [] }, bossbars: [], titles: [] } }
  fs.writeFileSync(path.join(dir, 'report.json'), JSON.stringify(report, null, 2))
  let md = `# Análisis del lobby guardado ${id}\n\n${file}\n\n**${r.summary}**\n\n![mapa](map.png)\n\n## Hallazgos\n\n`
  for (const f of r.findings) md += `- **${f.sev}** ${f.title}. ${f.detail}\n`
  md += '\n## Sugerencias del constructor\n\n'
  for (const s of r.suggestions) md += `- ${s.template} en ${s.x}, ${s.y}, ${s.z}: ${s.reason}\n`
  md += '\nEste análisis es del archivo guardado: no incluye lo que se ve en pantalla. Para eso, "Analizar el lobby" con el bot dentro.\n'
  fs.writeFileSync(path.join(dir, 'report.md'), md)
  fs.writeFileSync(path.join(base, 'latest.json'), JSON.stringify({ id, time: report.time }))
  return { id, summary: r.summary, dir }
}

module.exports = { analyzeSaved, pointsFromMarkers }

if (require.main === module) {
  const root = path.resolve(__dirname, '..', '..', '..')
  const r = analyzeSaved(root, process.argv[2])
  console.log(`${r.summary}\nInforme: ${path.join(r.dir, 'report.md')}`)
}
