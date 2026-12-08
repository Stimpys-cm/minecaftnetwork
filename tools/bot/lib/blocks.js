'use strict'
/** Clasificación de bloques por nombre: se puede atravesar, se puede pisar, deja pasar la luz, da luz. */

const base = (full) => {
  if (!full) return null
  const s = full.startsWith('minecraft:') ? full.slice(10) : full
  const b = s.indexOf('[')
  return b < 0 ? s : s.slice(0, b)
}
const prop = (full, key) => {
  const m = full && full.match(new RegExp(`[\\[,]${key}=([^,\\]]+)`))
  return m ? m[1] : null
}

const AIR = new Set(['air', 'cave_air', 'void_air'])
const PLANT = /(^|_)(short_grass|tall_grass|grass|fern|large_fern|dandelion|poppy|blue_orchid|allium|azure_bluet|tulip|oxeye_daisy|cornflower|lily_of_the_valley|wither_rose|sunflower|lilac|rose_bush|peony|pink_petals|wildflowers|leaf_litter|torchflower|pitcher_plant|sapling|dead_bush|bush|firefly_bush|short_dry_grass|tall_dry_grass|cactus_flower|closed_eyeblossom|open_eyeblossom|seagrass|kelp|sweet_berry_bush|wheat|carrots|potatoes|beetroots|nether_sprouts|crimson_roots|warped_roots|hanging_roots|spore_blossom|vine|glow_lichen|sculk_vein|moss_carpet|cave_vines|cave_vines_plant|twisting_vines|weeping_vines|sugar_cane)$/
const THIN = /(torch|wall_torch|_sign|_hanging_sign|button|lever|rail|redstone_wire|tripwire|banner|_carpet|pressure_plate|snow$|light$|structure_void|cobweb|ladder|string|nether_portal|end_portal|frogspawn|sea_pickle|_wall_fan|_coral_fan|_coral$|lily_pad|resin_clump)/
const LIQUID = new Set(['water', 'lava', 'bubble_column'])
// Bloques que no dejan pasar la luz (aproximado: bloques completos que no son vidrio ni hojas).
const SEE_THROUGH = /(glass|leaves|slab|stairs|fence|wall|pane|bars|chain|door|trapdoor|lantern|torch|_sign|banner|carpet|pressure_plate|button|lever|rail|flower_pot|potted|candle|head|skull|_bed$|cake|campfire|chest|anvil|bell|lectern|enchanting_table|end_rod|lightning_rod|hopper|cauldron|composter|grindstone|stonecutter|daylight_detector|scaffolding|ice|honey_block|slime_block|beacon|conduit|amethyst_cluster|bud|dripstone|azalea|mangrove_roots|cobweb|ladder|vine|snow$|light$|barrier|spawner|decorated_pot|hanging|pointed|leaf_litter|bush|sapling|short_grass|tall_grass|(^|_)fern$|flower|petals|tulip|dandelion|poppy|orchid|allium|bluet|daisy|cornflower|lily|rose|peony|lilac|sunflower|dead_bush|roots|sprouts|lichen|kelp|seagrass|vines|water|lava|farmland|dirt_path|soul_sand|mud$|chorus|sculk_sensor|sculk_shrieker|calibrated|copper_grate|heavy_core|creaking_heart|vault|trial_spawner|crafter)/
const TALL = /(fence|_wall$|wall\[|fence_gate)/

const LIGHT = [
  [/^(lantern|campfire|sea_lantern|glowstone|shroomlight|jack_o_lantern|beacon|conduit|end_gateway|respawn_anchor|.*froglight|lava|fire)$/, 15],
  [/^(torch|wall_torch|end_rod|cave_vines|cave_vines_plant|glow_berries)$/, 14],
  [/^(soul_lantern|soul_torch|soul_wall_torch|soul_campfire|soul_fire|crying_obsidian)$/, 10],
  [/^(redstone_lamp|redstone_ore|deepslate_redstone_ore)$/, 15],
  [/^(glow_lichen)$/, 7],
  [/^(amethyst_cluster)$/, 5],
  [/^(sea_pickle)$/, 6],
  [/^(magma_block)$/, 3],
  [/candle/, 3],
  [/^(copper_bulb|exposed_copper_bulb|weathered_copper_bulb|oxidized_copper_bulb|waxed_.*copper_bulb)$/, 15],
  [/^(copper_torch|copper_wall_torch|copper_lantern)$/, 14],
  [/^(light)$/, 15]
]

function lightOf (full) {
  const b = base(full)
  if (!b) return 0
  if (b === 'light') return Number(prop(full, 'level') || 15)
  if (/redstone_lamp|redstone_ore|campfire|candle|copper_bulb|furnace|smoker/.test(b) && prop(full, 'lit') === 'false') return 0
  if (/campfire|candle|furnace|smoker/.test(b) && prop(full, 'lit') !== 'true' && !/campfire/.test(b)) return 0
  if (/cave_vines/.test(b) && prop(full, 'berries') !== 'true') return 0
  for (const [re, lvl] of LIGHT) if (re.test(b)) return b.includes('candle') ? lvl * Number(prop(full, 'candles') || 1) : lvl
  return 0
}

const isAir = (full) => !full || AIR.has(base(full))
const isPlant = (full) => PLANT.test(base(full) || '')
const isLiquid = (full) => LIQUID.has(base(full)) || prop(full, 'waterlogged') === 'true' && false
/** Se puede atravesar al caminar (aire, plantas, carteles, alfombras...). */
const passable = (full) => { const b = base(full); return !b || AIR.has(b) || PLANT.test(b) || THIN.test(b) }
/** Bloque sobre el que se puede estar de pie (sólido, no líquido, no valla/muro de 1,5). */
const standable = (full) => { const b = base(full); return !!b && !passable(full) && !LIQUID.has(b) && !TALL.test(b) && !/carpet|pressure_plate/.test(b) }
const isTall = (full) => TALL.test(base(full) || '')
/** Deja pasar la luz. */
const transparent = (full) => { const b = base(full); return !b || AIR.has(b) || PLANT.test(b) || THIN.test(b) || SEE_THROUGH.test(b) }
/** Bloques "naturales" que el constructor puede reemplazar sin preguntar. */
const replaceable = (full) => isAir(full) || isPlant(full) || /^(snow|light)$/.test(base(full) || '')

module.exports = { base, prop, isAir, isPlant, isLiquid, passable, standable, isTall, transparent, replaceable, lightOf }
