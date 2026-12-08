'use strict'
/*
 * Lo que el bot ve en pantalla: scoreboard lateral, tabulador (arriba, abajo y jugadores), bossbars y títulos.
 * Lee los paquetes directamente para entender también el scoreboard "moderno" (1.20.3+) que usa TAB.
 */

const PLACEHOLDER = /%[A-Za-z0-9_:.\-]+%/

function attachHud (bot) {
  let ChatMessage = null
  const chat = () => ChatMessage || (ChatMessage = require('prismarine-chat')(bot.registry))
  const toText = (x) => {
    try {
      if (x == null) return ''
      if (typeof x === 'string') { try { return new (chat())(JSON.parse(x)).toString() } catch { return x } }
      if (x.toString && x.constructor && x.constructor.name === 'ChatMessage') return x.toString()
      return chat().fromNotch(x).toString()
    } catch { return '' }
  }
  const hud = { objectives: {}, sidebar: null, titles: [], updatedAt: 0 }
  const c = bot._client
  c.on('scoreboard_objective', (p) => {
    if (p.action === 1) { delete hud.objectives[p.name]; return }
    const prev = hud.objectives[p.name]
    hud.objectives[p.name] = { title: toText(p.displayText), scores: prev ? prev.scores : {} }
    hud.updatedAt = Date.now()
  })
  c.on('scoreboard_display_objective', (p) => { if (p.position === 1) hud.sidebar = p.name })
  c.on('scoreboard_score', (p) => {
    const o = hud.objectives[p.scoreName]
    if (!o) return
    o.scores[p.itemName] = { value: p.value, display: p.display_name ? toText(p.display_name) : null }
    hud.updatedAt = Date.now()
  })
  c.on('reset_score', (p) => {
    for (const [name, o] of Object.entries(hud.objectives)) {
      if (!p.objective_name || p.objective_name === name) delete o.scores[p.entity_name]
    }
  })
  bot.on('title', (text, type) => {
    hud.titles.push({ t: Date.now(), type, text: toText(text) })
    if (hud.titles.length > 20) hud.titles.shift()
  })

  /** Foto de lo que se ve ahora mismo, en texto plano. */
  function snapshot () {
    const out = { sidebar: null, tab: { header: '', footer: '', players: [] }, bossbars: [], titles: hud.titles.slice(-5) }
    const o = hud.sidebar && hud.objectives[hud.sidebar]
    if (o) {
      const lines = Object.entries(o.scores)
        .sort((a, b) => b[1].value - a[1].value)
        .map(([name, s]) => {
          if (s.display != null) return s.display
          const team = bot.teamMap && bot.teamMap[name]
          return team ? toText(team.displayName(name)) : name
        })
      out.sidebar = { title: o.title, lines }
    }
    try {
      out.tab.header = toText(bot.tablist.header)
      out.tab.footer = toText(bot.tablist.footer)
    } catch {}
    for (const p of Object.values(bot.players || {})) {
      out.tab.players.push({ name: p.username, shown: p.displayName ? toText(p.displayName) : p.username, ping: p.ping })
    }
    try { out.bossbars = (bot.bossBars || []).map((b) => ({ title: toText(b.title), health: b.health })) } catch {}
    return out
  }

  /** Revisa la foto y devuelve hallazgos (mismo formato que el análisis del mapa). */
  function check (snap, server) {
    const f = []
    const add = (sev, title, detail) => f.push({ sev, kind: 'pantalla', title, detail })
    const unresolved = (where, text) => {
      const m = text && text.match(PLACEHOLDER)
      if (m) add('ALTO', `${where}: placeholder sin resolver ${m[0]}`, `Se ve el texto "${text.trim()}". Falta el plugin que lo da (PlaceholderAPI, TAB-Bridge o NetworkCore-Paper) o está mal escrito.`)
    }
    if (!snap.sidebar) add('MEDIO', 'No se ve el scoreboard lateral', 'TAB no está enviando scoreboard a este servidor (revisa scoreboard.enabled y display-condition).')
    else {
      unresolved('Título del scoreboard', snap.sidebar.title)
      snap.sidebar.lines.forEach((l) => unresolved('Scoreboard', l))
      if (snap.sidebar.lines.length > 15) add('MEDIO', `El scoreboard tiene ${snap.sidebar.lines.length} líneas`, 'Minecraft solo muestra 15.')
      const long = snap.sidebar.lines.filter((l) => l.trim().length > 32)
      if (long.length) add('BAJO', `${long.length} línea(s) del scoreboard muy largas`, `En Bedrock pueden cortarse: "${long[0].trim()}"`)
    }
    if (!snap.tab.header.trim() && !snap.tab.footer.trim()) add('MEDIO', 'El tabulador no tiene texto arriba ni abajo', 'Revisa header-footer en plugins/tab/config.yml.')
    unresolved('Tabulador (arriba)', snap.tab.header)
    unresolved('Tabulador (abajo)', snap.tab.footer)
    snap.tab.players.forEach((p) => unresolved(`Tabulador (${p.name})`, p.shown))
    snap.bossbars.forEach((b) => unresolved('Bossbar', b.title))
    if (server === 'lobby' && !snap.bossbars.length) add('BAJO', 'No se ve la bossbar del lobby', 'TAB la muestra con %server%=lobby; quizá el jugador la ocultó con /barra.')
    return f
  }

  return { snapshot, check }
}

module.exports = { attachHud }
