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
- Materiales principales: stone (73963), dirt (21765), tuff (5387), grass_block (5325), andesite (3420), diorite (3414), granite (108), moss_block (16).

### 2. plaza

Plaza empedrada de radio 12 con fuente, árbol de azalea, bancos, faroles y macizos de flores.

- Desde x -13, y -1, z -13 hasta x 13, y 11, z 13 (27 × 13 × 27).
- Depende de: suelo.
- Materiales principales: stone_bricks (198), smooth_stone (104), azalea_leaves (99), moss_block (93), flowering_azalea_leaves (80), water (72), andesite (71), mossy_stone_bricks (64).

### 3. caminos

Cuatro caminos (N, S, E, O) desde la plaza hasta las salidas, con faroles.

- Desde x -48, y 0, z -48 hasta x 47, y 4, z 48 (96 × 5 × 97).
- Depende de: suelo.
- Materiales principales: moss_block (197), rooted_dirt (196), packed_mud (144), gravel (110), grass_block (86), dirt_path (37), cobblestone (12), stripped_dark_oak_log (12).

### 4. ayuntamiento

Casa de dos plantas con mostrador, atril y estandarte.

- Desde x -23, y -2, z -35 hasta x -9, y 20, z -18 (15 × 23 × 18).
- Edificio: muros de x -19 a -11, z -34 a -22, 2 planta(s), fachada al este, cumbrera en y 17.
- Depende de: suelo.
- Materiales principales: cracked_stone_bricks (192), stripped_dark_oak_log (182), calcite (139), mossy_stone_bricks (130), dark_oak_planks (117), spruce_trapdoor (100), cobblestone (99), spruce_planks (83).

### 5. biblioteca

Casa de dos plantas con mesa de encantamientos y 15 estanterías.

- Desde x 8, y -2, z -37 hasta x 23, y 20, z -19 (16 × 23 × 19).
- Edificio: muros de x 11 a 19, z -34 a -22, 2 planta(s), fachada al oeste, cumbrera en y 17.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (182), cobblestone (170), cracked_stone_bricks (159), dark_oak_planks (132), calcite (121), mossy_stone_bricks (103), spruce_trapdoor (100), spruce_planks (77).

### 6. herreria

Taller de una planta: alto horno, mesa de herrería, yunques, afiladora, cortapiedras y patio.

- Desde x 22, y -2, z -19 hasta x 39, y 14, z -5 (18 × 17 × 15).
- Edificio: muros de x 25 a 35, z -15 a -9, 1 planta(s), fachada al sur, cumbrera en y 11.
- Depende de: suelo.
- Materiales principales: cracked_stone_bricks (140), mossy_stone_bricks (87), stripped_dark_oak_log (80), cobblestone (77), spruce_planks (57), calcite (52), stone_bricks (34), spruce_trapdoor (32).

### 7. mercado

Tres puestos con toldo de colores y el comerciante.

- Desde x 17, y 0, z 6 hasta x 35, y 5, z 9 (19 × 6 × 4).
- Depende de: suelo.
- Materiales principales: spruce_planks (28), white_wool (18), dark_oak_planks (17), spruce_slab (9), yellow_wool (9), light_blue_wool (9), lime_wool (9), hay_block (7).

### 8. casa-noroeste

Casa de dos plantas.

- Desde x -36, y -2, z -20 hasta x -22, y 19, z -7 (15 × 22 × 14).
- Edificio: muros de x -34 a -26, z -16 a -10, 2 planta(s), fachada al sur, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (137), cracked_stone_bricks (106), calcite (95), cobblestone (77), dark_oak_planks (74), mossy_stone_bricks (72), spruce_trapdoor (70), spruce_planks (35).

### 9. casa-suroeste

Casa de dos plantas.

- Desde x -34, y -2, z 9 hasta x -21, y 19, z 22 (14 × 22 × 14).
- Edificio: muros de x -33 a -23, z 12 a 18, 2 planta(s), fachada al norte, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (160), cracked_stone_bricks (117), mossy_stone_bricks (105), calcite (83), dark_oak_planks (77), spruce_trapdoor (72), cobblestone (70), spruce_planks (58).

### 10. casa-sur

Casa de dos plantas.

- Desde x 7, y -2, z 26 hasta x 17, y 19, z 38 (11 × 22 × 13).
- Edificio: muros de x 9 a 15, z 27 a 35, 2 planta(s), fachada al oeste, cumbrera en y 16.
- Depende de: suelo.
- Materiales principales: stripped_dark_oak_log (137), calcite (103), cracked_stone_bricks (92), cobblestone (90), spruce_trapdoor (70), dark_oak_planks (63), mossy_stone_bricks (53), mossy_cobblestone (50).

### 11. pozo

Pozo de piedra con agua y techito de losas.

- Desde x 8, y -6, z 17 hasta x 10, y 4, z 19 (3 × 11 × 3).
- Depende de: suelo.
- Materiales principales: spruce_slab (9), cobblestone (8), water (7), mossy_cobblestone (4), lantern (1).

### 12. caseta-mina

Caseta de una planta con el pozo de bajada a la mina (la mina la construye el plugin).

- Desde x 20, y -2, z 17 hasta x 33, y 14, z 31 (14 × 17 × 15).
- Edificio: muros de x 24 a 32, z 21 a 27, 1 planta(s), fachada al norte, cumbrera en y 11.
- Depende de: suelo.
- Materiales principales: cracked_stone_bricks (100), mossy_stone_bricks (81), cobblestone (66), stripped_dark_oak_log (65), calcite (53), mossy_cobblestone (41), spruce_planks (35), spruce_trapdoor (30).

### 13. granja

Granja comunal vallada: trigo, zanahorias y papas maduros con canales de agua.

- Desde x -24, y 0, z 22 hasta x -7, y 3, z 38 (18 × 4 × 17).
- Depende de: suelo.
- Materiales principales: farmland (150), wheat (80), water (45), carrots (40), potatoes (30), oak_fence_gate (2), hay_block (1), carved_pumpkin (1).

### 14. seto

Seto de hojas alrededor del pueblo y cuatro arcos de salida.

- Desde x -46, y 1, z -46 hasta x 46, y 6, z 46 (93 × 6 × 93).
- Depende de: suelo.
- Materiales principales: oak_leaves (451), azalea_leaves (348), flowering_azalea_leaves (57), stripped_dark_oak_log (36), mossy_stone_bricks (26), stone_brick_slab (8), lantern (8), stone_bricks (4).

### 15. arboles

Árboles y plantas en los huecos libres.

- Desde x -41, y 0, z -41 hasta x 43, y 13, z 40 (85 × 14 × 82).
- Depende de: suelo.
- Materiales principales: oak_leaves (660), dark_oak_leaves (449), azalea_leaves (354), birch_leaves (354), oak_log (114), birch_log (54), leaf_litter (40), flowering_azalea_leaves (15).

### 16. pulido

Arreglos finales: apoyos, dinteles, escalones de entrada, conexiones de vallas y forma de escaleras.

- Desde x -44, y 0, z -44 hasta x 45, y 16, z 44 (90 × 17 × 89).
- Depende de: todos.
- Materiales principales: dark_oak_stairs (904), spruce_stairs (637), stone_brick_stairs (256), glass_pane (204), deepslate_tile_stairs (124), oak_fence (58), spruce_fence (47), dark_oak_fence (32).
