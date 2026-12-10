# Pueblo inicial del Survival: plano por módulos

Generado por `tools/survivalgen/plano.py` a partir del mismo código que construye el mapa.
Coordenadas relativas al centro de la plaza. `y` es la altura sobre el suelo del pueblo
(0 = suelo, 1 = donde se pisa). El plugin coloca el pueblo a la altura del terreno real.

- Mapa: 141 × 60 × 141 bloques; pueblo de radio 50; anillo de terreno suavizado hasta 70.
- Spawn: x 0.5, y 1, z 10.5 (mirando a la fuente).
- Revisión automática (`check.py`): **sin problemas**.

## Orden de construcción y módulos

Cada módulo se construye en este orden; ninguno pisa bloques de otro (salvo el suelo base) y ninguno
escribe fuera del pueblo. El revisor falla si eso cambia.

### 1. suelo

Disco de terreno: piedra, tierra y pasto con textura. Base de todo (se puede pisar).

- Desde x -50, y -14, z -50 hasta x 50, y 0, z 50 (101 × 15 × 101).
- Depende de: ninguno.
- Materiales principales: stone (73963), dirt (21765), tuff (5387), grass_block (5324), andesite (3420), diorite (3414), granite (108), moss_block (16).

### 2. plaza

Plaza empedrada de radio 12 con fuente, árbol de azalea, bancos, faroles y macizos de flores.

- Desde x -13, y -1, z -13 hasta x 13, y 11, z 13 (27 × 13 × 27).
- Depende de: suelo.
- Materiales principales: stone_bricks (198), smooth_stone (104), azalea_leaves (99), moss_block (93), flowering_azalea_leaves (80), water (72), andesite (71), mossy_stone_bricks (64).

### 3. caminos

Cuatro caminos (N, S, E, O) desde la plaza hasta las salidas, con faroles.

- Desde x -48, y 0, z -48 hasta x 47, y 4, z 48 (96 × 5 × 97).
- Depende de: suelo.
- Materiales principales: moss_block (197), rooted_dirt (196), packed_mud (144), gravel (110), grass_block (86), dirt_path (37), dark_oak_trapdoor (24), dark_oak_fence (24).

### 4. ayuntamiento

Casa de dos plantas con mostrador, atril, velas, alfombra roja, estanterías y bancos. Planta alta con escalera de mano, cama, alfombra y farol.

- Desde x -23, y -2, z -35 hasta x -9, y 20, z -18 (15 × 23 × 18).
- Edificio: muros de x -19 a -11, z -34 a -22, 2 planta(s), fachada al este, cumbrera en y 17.
- Depende de: suelo.
- Materiales principales: dark_oak_stairs (236), cracked_stone_bricks (192), stripped_dark_oak_log (182), calcite (139), mossy_stone_bricks (130), dark_oak_planks (116), spruce_trapdoor (99), cobblestone (99).

### 5. biblioteca

Casa de dos plantas con mesa de encantamientos, 15 estanterías, alfombra, mesas de lectura con velas y más estanterías. Planta alta con escalera de mano, cama, alfombra y farol.

- Desde x 8, y -2, z -37 hasta x 23, y 20, z -19 (16 × 23 × 19).
- Edificio: muros de x 11 a 19, z -34 a -22, 2 planta(s), fachada al oeste, cumbrera en y 17.
- Depende de: suelo.
- Materiales principales: spruce_stairs (200), stripped_dark_oak_log (182), cobblestone (170), cracked_stone_bricks (159), dark_oak_stairs (143), dark_oak_planks (131), calcite (121), mossy_stone_bricks (103).

### 6. herreria

Taller de una planta: alto horno, horno, mesa de herrería, yunques, afiladora, cortapiedras, caldero, carbón, leña y patio.

- Desde x 22, y -2, z -19 hasta x 39, y 14, z -5 (18 × 17 × 15).
- Edificio: muros de x 25 a 35, z -15 a -9, 1 planta(s), fachada al sur, cumbrera en y 11.
- Depende de: suelo.
- Materiales principales: cracked_stone_bricks (140), dark_oak_stairs (92), spruce_stairs (88), mossy_stone_bricks (87), stripped_dark_oak_log (80), cobblestone (77), spruce_planks (57), calcite (52).

### 7. mercado

Tres puestos con toldo de colores y el comerciante.

- Desde x 17, y 0, z 6 hasta x 35, y 5, z 9 (19 × 6 × 4).
- Depende de: suelo.
- Materiales principales: spruce_fence (36), spruce_planks (28), white_wool (18), dark_oak_planks (17), spruce_slab (9), yellow_wool (9), light_blue_wool (9), lime_wool (9).

### 8. casa-noroeste

Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.

- Desde x -36, y -2, z -20 hasta x -22, y 19, z -7 (15 × 22 × 14).
- Edificio: muros de x -34 a -26, z -16 a -10, 2 planta(s), fachada al sur, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: spruce_stairs (147), stripped_dark_oak_log (137), cracked_stone_bricks (106), calcite (95), cobblestone (77), dark_oak_planks (73), mossy_stone_bricks (72), spruce_trapdoor (70).

### 9. casa-suroeste

Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.

- Desde x -34, y -2, z 9 hasta x -21, y 19, z 22 (14 × 22 × 14).
- Edificio: muros de x -33 a -23, z 12 a 18, 2 planta(s), fachada al norte, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (160), dark_oak_stairs (159), cracked_stone_bricks (117), mossy_stone_bricks (105), spruce_stairs (86), calcite (83), dark_oak_planks (76), spruce_trapdoor (71).

### 10. casa-sur

Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.

- Desde x 7, y -2, z 26 hasta x 17, y 19, z 38 (11 × 22 × 13).
- Edificio: muros de x 9 a 15, z 27 a 35, 2 planta(s), fachada al oeste, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (137), dark_oak_stairs (131), calcite (103), cracked_stone_bricks (92), cobblestone (90), spruce_trapdoor (70), dark_oak_planks (62), mossy_stone_bricks (53).

### 11. pozo

Pozo de piedra con agua y techito de losas.

- Desde x 8, y -6, z 17 hasta x 10, y 4, z 19 (3 × 11 × 3).
- Depende de: suelo.
- Materiales principales: spruce_slab (9), cobblestone (8), spruce_fence (8), water (7), mossy_cobblestone (4), cobblestone_wall (4), lantern (1).

### 12. caseta-mina

Caseta de una planta con el pozo de bajada a la mina (la mina la construye el plugin).

- Desde x 20, y -2, z 17 hasta x 33, y 14, z 31 (14 × 17 × 15).
- Edificio: muros de x 24 a 32, z 21 a 27, 1 planta(s), fachada al norte, cumbrera en y 11.
- Depende de: suelo.
- Materiales principales: cracked_stone_bricks (100), dark_oak_stairs (87), mossy_stone_bricks (81), cobblestone (66), stripped_dark_oak_log (65), calcite (53), mossy_cobblestone (41), spruce_planks (35).

### 13. granja

Granja comunal vallada: trigo, zanahorias y papas maduros con canales de agua.

- Desde x -24, y 0, z 22 hasta x -7, y 3, z 38 (18 × 4 × 17).
- Depende de: suelo.
- Materiales principales: farmland (150), wheat (80), oak_fence (58), water (45), carrots (40), potatoes (30), spruce_fence (3), oak_fence_gate (2).

### 14. seto

Seto de hojas alrededor del pueblo y cuatro arcos de salida.

- Desde x -46, y 1, z -46 hasta x 46, y 6, z 46 (93 × 6 × 93).
- Depende de: suelo.
- Materiales principales: oak_leaves (451), azalea_leaves (348), flowering_azalea_leaves (57), stripped_dark_oak_log (36), mossy_stone_bricks (26), stone_brick_slab (8), lantern (8), stone_bricks (4).

### 15. tablon

Tablón de anuncios de madera mirando a la plaza; el texto lo pone el plugin (village.announcements).

- Desde x 3, y 0, z 13 hasta x 7, y 4, z 14 (5 × 5 × 2).
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (6), spruce_planks (6), dark_oak_slab (5), spruce_slab (3), stone_bricks (1).

### 16. podio

Podio de rankings junto a la plaza (bloque de oro y cuarzo); el plugin cambia el cartel cada minuto.

- Desde x -7, y 1, z 14 hasta x -3, y 2, z 14 (5 × 2 × 1).
- Depende de: suelo.
- Materiales principales: potted_flowering_azalea_bush (2), polished_andesite (1), gold_block (1), smooth_quartz_slab (1), polished_andesite_slab (1).

### 17. arboles

Árboles y plantas en los huecos libres.

- Desde x -41, y 0, z -41 hasta x 43, y 13, z 40 (85 × 14 × 82).
- Depende de: suelo.
- Materiales principales: oak_leaves (660), dark_oak_leaves (449), azalea_leaves (354), birch_leaves (354), oak_log (114), birch_log (54), leaf_litter (40), flowering_azalea_leaves (15).

### 18. decoracion

Flores al borde de los caminos, bancos mirando al camino, pacas de heno junto a la granja, calabazas, melones y heno junto al mercado y macizos de flores delante de cada casa.

- Desde x -43, y 1, z -42 hasta x 43, y 2, z 43 (87 × 2 × 86).
- Depende de: suelo.
- Materiales principales: cornflower (25), poppy (18), oxeye_daisy (14), dandelion (14), lily_of_the_valley (10), azure_bluet (9), allium (7), pink_tulip (7).

### 19. pulido

Arreglos finales: apoyos, dinteles, escalones de entrada, conexiones de vallas y forma de escaleras. Los cambios que solo tocan el estado de un bloque (forma de escalera, conexión) no cambian su dueño: se listan aparte en «Cambios de estado del pulido».

- Desde x -30, y 0, z -28 hasta x 33, y 6, z 31 (64 × 7 × 60).
- Depende de: todos.
- Materiales principales: stone_bricks (7), stripped_dark_oak_log (7), stone_brick_stairs (7), iron_chain (4), yellow_wool (1), light_blue_wool (1), lime_wool (1).

### 20. farolillos

Iluminación de noche: farolillos de jardín (valla + farol) donde quedaba suelo transitable sin luz, y bloques de luz invisibles encima del seto para la franja de fuera. Se colocan al final, con todo lo demás ya pulido, y el revisor comprueba que no quede suelo oscuro.

- Desde x -46, y 1, z -44 hasta x 42, y 3, z 42 (89 × 3 × 87).
- Depende de: suelo.
- Materiales principales: spruce_fence (42), lantern (21), light (10).

## Cambios de estado del pulido

Bloques que el pulido solo cambió de estado (forma de escalera, conexión de valla, mitad de trampilla).
Siguen siendo del módulo que los puso.

| Módulo dueño | Bloques |
|---|---|
| ayuntamiento | 432 |
| biblioteca | 429 |
| casa-suroeste | 312 |
| casa-noroeste | 267 |
| casa-sur | 267 |
| herreria | 227 |
| caseta-mina | 195 |
| granja | 61 |
| caminos | 48 |
| mercado | 36 |
| plaza | 24 |
| pozo | 12 |

## Geometría que cambió el pulido

| x | y | z | Antes | Después | Dueño anterior |
|---|---|---|---|---|---|
| -10 | 1 | -28 | air | stone_brick_stairs[facing=west,half=bottom,shape=straight] | (vacío) |
| -10 | 0 | -28 | stone_brick_stairs[facing=west,half=bottom,shape=straight] | stone_bricks | ayuntamiento |
| 10 | 1 | -28 | air | stone_brick_stairs[facing=east,half=bottom,shape=straight] | (vacío) |
| 10 | 0 | -28 | stone_brick_stairs[facing=east,half=bottom,shape=straight] | stone_bricks | biblioteca |
| -30 | 1 | -9 | air | stone_brick_stairs[facing=north,half=bottom,shape=straight] | (vacío) |
| -30 | 0 | -9 | stone_brick_stairs[facing=north,half=bottom,shape=straight] | stone_bricks | casa-noroeste |
| 30 | 1 | -8 | air | stone_brick_stairs[facing=north,half=bottom,shape=straight] | (vacío) |
| 30 | 0 | -8 | stone_brick_stairs[facing=north,half=bottom,shape=straight] | stone_bricks | herreria |
| -28 | 1 | 11 | air | stone_brick_stairs[facing=south,half=bottom,shape=straight] | (vacío) |
| -28 | 0 | 11 | stone_brick_stairs[facing=south,half=bottom,shape=straight] | stone_bricks | casa-suroeste |
| 28 | 1 | 20 | air | stone_brick_stairs[facing=south,half=bottom,shape=straight] | (vacío) |
| 28 | 0 | 20 | stone_brick_stairs[facing=south,half=bottom,shape=straight] | stone_bricks | caseta-mina |
| 8 | 1 | 31 | air | stone_brick_stairs[facing=east,half=bottom,shape=straight] | (vacío) |
| 8 | 0 | 31 | stone_brick_stairs[facing=east,half=bottom,shape=straight] | stone_bricks | casa-sur |
| 19 | 4 | 6 | yellow_carpet | yellow_wool | mercado |
| 26 | 4 | 6 | light_blue_carpet | light_blue_wool | mercado |
| 33 | 4 | 6 | lime_carpet | lime_wool | mercado |
| 17 | 4 | 6 | yellow_carpet | air | mercado |
| 18 | 4 | 6 | white_carpet | air | mercado |
| 20 | 4 | 6 | white_carpet | air | mercado |
| 21 | 4 | 6 | yellow_carpet | air | mercado |
| 24 | 4 | 6 | light_blue_carpet | air | mercado |
| 25 | 4 | 6 | white_carpet | air | mercado |
| 27 | 4 | 6 | white_carpet | air | mercado |
| 28 | 4 | 6 | light_blue_carpet | air | mercado |
| 31 | 4 | 6 | lime_carpet | air | mercado |
| 32 | 4 | 6 | white_carpet | air | mercado |
| 34 | 4 | 6 | white_carpet | air | mercado |
| 35 | 4 | 6 | lime_carpet | air | mercado |
| 26 | 6 | -10 | air | iron_chain[axis=y] | (vacío) |
| 30 | 6 | -8 | air | iron_chain[axis=y] | (vacío) |
| -28 | 5 | 11 | lantern[hanging=true] | air | casa-suroeste |
| 28 | 6 | 20 | air | iron_chain[axis=y] | (vacío) |
| 25 | 6 | 26 | air | iron_chain[axis=y] | (vacío) |
| -11 | 4 | -28 | air | stripped_dark_oak_log[axis=z] | ayuntamiento |
| 11 | 4 | -28 | air | stripped_dark_oak_log[axis=z] | biblioteca |
| -30 | 4 | -10 | air | stripped_dark_oak_log[axis=x] | casa-noroeste |
| 30 | 4 | -9 | air | stripped_dark_oak_log[axis=x] | herreria |
| -28 | 4 | 12 | air | stripped_dark_oak_log[axis=x] | casa-suroeste |
| 28 | 4 | 21 | air | stripped_dark_oak_log[axis=x] | caseta-mina |
| 9 | 4 | 31 | air | stripped_dark_oak_log[axis=z] | casa-sur |

## Escaleras de mano, farolillos y luces

- Escalera de mano a la planta alta de ayuntamiento: x -18, z -33.
- Escalera de mano a la planta alta de biblioteca: x 16, z -33.
- Escalera de mano a la planta alta de casa-noroeste: x -33, z -15.
- Escalera de mano a la planta alta de casa-suroeste: x -24, z 17.
- Escalera de mano a la planta alta de casa-sur: x 14, z 34.
- Farolillos de jardín (21): (28, -25), (-28, -28), (-27, 27), (-13, 19), (17, -37), (19, 35), (-20, -39), (-40, -18), (36, -18), (37, 15), (-20, -16), (-15, 41), (-37, 14), (18, -18), (29, 30), (-20, -1), (-5, -17), (-9, 13), (22, -28), (-39, 9), (-29, 32).
- Bloques de luz invisibles a y 3 encima del seto (10): (-17, -44), (18, -43), (32, -34), (-34, -32), (38, -27), (42, -18), (-46, -10), (42, 18), (-41, 21), (20, 42).
