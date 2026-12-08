'use strict'
/*
 * Plantillas del constructor. Coordenadas relativas: x a la derecha, y hacia arriba, z hacia atrás.
 * La plantilla mira al norte (-z); el constructor la gira a east/south/west.
 * y = 0 es el primer bloque de aire sobre el suelo. floor: casillas que necesitan suelo firme debajo.
 */
const T = {}

T.farola = {
  name: 'Farola',
  description: 'Poste de roble oscuro con farol sobre una base de muro musgoso. Ilumina unos 14 bloques.',
  blocks: [
    [0, 0, 0, 'minecraft:mossy_stone_brick_wall'],
    [0, 1, 0, 'minecraft:dark_oak_fence'],
    [0, 2, 0, 'minecraft:dark_oak_fence'],
    [0, 3, 0, 'minecraft:lantern[hanging=false]']
  ],
  floor: [[0, 0]]
}

T['farol-colgante'] = {
  name: 'Farol colgante',
  description: 'Un farol colgado del techo (para interiores oscuros). Se coloca justo debajo del techo.',
  blocks: [[0, 0, 0, 'minecraft:lantern[hanging=true]']],
  ceiling: [[0, 0]],
  floor: []
}

T.banco = {
  name: 'Banco',
  description: 'Banco de 3 escalones de roble oscuro con apoyabrazos. Mira hacia donde se elija (por defecto al norte).',
  blocks: [
    [-1, 0, 0, 'minecraft:dark_oak_stairs[facing=south,half=bottom]'],
    [0, 0, 0, 'minecraft:dark_oak_stairs[facing=south,half=bottom]'],
    [1, 0, 0, 'minecraft:dark_oak_stairs[facing=south,half=bottom]'],
    [-2, 0, 0, 'minecraft:dark_oak_trapdoor[facing=west,half=bottom,open=true]'],
    [2, 0, 0, 'minecraft:dark_oak_trapdoor[facing=east,half=bottom,open=true]']
  ],
  floor: [[-1, 0], [0, 0], [1, 0]]
}

T.jardinera = {
  name: 'Jardinera',
  description: 'Jardinera elevada de 3 bloques con musgo y flores, rodeada de trampillas de roble oscuro.',
  blocks: [
    [-1, 0, 0, 'minecraft:moss_block'], [0, 0, 0, 'minecraft:moss_block'], [1, 0, 0, 'minecraft:moss_block'],
    [-1, 1, 0, 'minecraft:allium'], [0, 1, 0, 'minecraft:azure_bluet'], [1, 1, 0, 'minecraft:cornflower'],
    [-1, 0, -1, 'minecraft:dark_oak_trapdoor[facing=north,half=bottom,open=true]'],
    [0, 0, -1, 'minecraft:dark_oak_trapdoor[facing=north,half=bottom,open=true]'],
    [1, 0, -1, 'minecraft:dark_oak_trapdoor[facing=north,half=bottom,open=true]'],
    [-1, 0, 1, 'minecraft:dark_oak_trapdoor[facing=south,half=bottom,open=true]'],
    [0, 0, 1, 'minecraft:dark_oak_trapdoor[facing=south,half=bottom,open=true]'],
    [1, 0, 1, 'minecraft:dark_oak_trapdoor[facing=south,half=bottom,open=true]'],
    [-2, 0, 0, 'minecraft:dark_oak_trapdoor[facing=west,half=bottom,open=true]'],
    [2, 0, 0, 'minecraft:dark_oak_trapdoor[facing=east,half=bottom,open=true]']
  ],
  floor: [[-1, 0], [0, 0], [1, 0]]
}

T.fuente = {
  name: 'Fuente',
  description: 'Fuente de 5×5: borde de ladrillo musgoso, agua y columna central con farol.',
  blocks: (() => {
    const b = []
    for (let x = -2; x <= 2; x++) {
      for (let z = -2; z <= 2; z++) {
        const edge = Math.abs(x) === 2 || Math.abs(z) === 2
        if (edge) b.push([x, 0, z, (x + z) % 2 === 0 ? 'minecraft:mossy_stone_bricks' : 'minecraft:stone_bricks'])
        else if (x === 0 && z === 0) b.push([0, 0, 0, 'minecraft:chiseled_stone_bricks'])
        else b.push([x, 0, z, 'minecraft:water'])
      }
    }
    b.push([0, 1, 0, 'minecraft:stone_brick_wall'])
    b.push([0, 2, 0, 'minecraft:lantern[hanging=false]'])
    return b
  })(),
  floor: (() => { const f = []; for (let x = -2; x <= 2; x++) for (let z = -2; z <= 2; z++) f.push([x, z]); return f })()
}

T.podio = {
  name: 'Podio 1-2-3',
  description: 'Podio de ganadores (oro, hierro y cobre) para el top del parkour o eventos.',
  blocks: [
    [0, 0, 0, 'minecraft:smooth_quartz'], [0, 1, 0, 'minecraft:smooth_quartz'], [0, 2, 0, 'minecraft:gold_block'],
    [-1, 0, 0, 'minecraft:smooth_quartz'], [-1, 1, 0, 'minecraft:iron_block'],
    [1, 0, 0, 'minecraft:copper_block']
  ],
  floor: [[-1, 0], [0, 0], [1, 0]]
}

T.seto = {
  name: 'Seto con flores',
  description: 'Seto de 5 bloques de hojas de azalea florecida (no se deshacen solas).',
  blocks: [-2, -1, 0, 1, 2].map((x) => [x, 0, 0, `minecraft:${x % 2 ? 'flowering_azalea_leaves' : 'azalea_leaves'}[persistent=true]`]),
  floor: [[-2, 0], [-1, 0], [0, 0], [1, 0], [2, 0]]
}

module.exports = T
