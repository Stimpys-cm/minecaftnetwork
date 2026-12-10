"""
Pueblo inicial del Survival de Botanic Network (spawn).

Plaza con fuente en el centro, cuatro caminos hacia la naturaleza con arcos de salida, Ayuntamiento, Biblioteca
(encantamientos), Herrería, Mercado, casas, pozo y granja comunal, todo rodeado por un seto.
Se reutilizan las piezas del generador del lobby (casas, árboles, caminos, faroles).

El mapa se genera con el suelo en y=64. NetworkSurvival lo coloca a la altura del terreno real del mundo
y suaviza un anillo alrededor (los bloques structure_void del anillo significan "no tocar").

python tools/survivalgen/gen.py   -> plugins/networksurvival/src/main/resources/map/village.mcnmap
"""
import math
import os
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "lobbygen"))
import gen as lg  # noqa: E402  (piezas del lobby: casas, árboles, caminos, faroles)
from world import World, texture, hash3, noise2  # noqa: E402
import rules  # noqa: E402

G = 64            # suelo nominal; se pisa en y=65
R_IN = 50         # radio del pueblo (lo que pega el mapa)
R_OUT = 70        # radio exterior: el anillo R_IN..R_OUT lo suaviza el plugin contra el terreno real
DEPTH = 14        # bloques de suelo bajo la plaza que trae el mapa
SEED = 11

W = World(ox=-R_OUT, oy=G - DEPTH, oz=-R_OUT, sx=2 * R_OUT + 1, sy=DEPTH + 46, sz=2 * R_OUT + 1)
rnd = random.Random(SEED)
# Las funciones del lobby usan sus variables globales: se apuntan a este mundo.
lg.W, lg.G, lg.rnd = W, G, rnd
# clear() del lobby fija su altura por defecto con la G del lobby (100): se ajusta a la de este mapa
lg.clear.__defaults__ = (G + 30, None)

# ------------------------------------------------------------------ registro por módulos
# Cada bloque guarda qué módulo lo puso. Si un módulo pisa un bloque de otro (que no sea el suelo base), es un choque:
# lo informa el revisor (check.py) y la generación falla. También se cuentan los intentos de escribir fuera de los límites.
import numpy as np  # noqa: E402

MODULES = ["(vacío)"]
OWNER = np.zeros(W.grid.shape, dtype=np.int16)
CURRENT = [0]
CONFLICTS = {}       # (módulo que estaba, módulo que pisó) -> [coordenadas]
OUTSIDE = {}         # módulo -> intentos fuera de la caja
BASE = {"suelo"}     # módulos que se pueden pisar sin que sea un choque
RING_SPILL = {}      # módulo -> bloques que cayeron en el anillo "no tocar" (fuera del pueblo)
EXTENTS = {}         # módulo -> [x1, y1, z1, x2, y2, z2] de lo que colocó
STATE_EDITS = {}     # (módulo que cambió el estado, módulo dueño del bloque) -> [coordenadas]
POLISH_LOG = []      # cambios de geometría del pulido: (x, y, z, antes, después, dueño anterior)


class module:
    """with module("nombre"): ...  — todo lo que se coloque dentro queda a nombre de ese módulo."""

    def __init__(self, name):
        self.name = name

    def __enter__(self):
        if self.name not in MODULES:
            MODULES.append(self.name)
        self.prev = CURRENT[0]
        CURRENT[0] = MODULES.index(self.name)

    def __exit__(self, *a):
        CURRENT[0] = self.prev


_raw_set = W.set


def _tracked_set(x, y, z, block, only_air=False):
    x, y, z = int(math.floor(x)), int(math.floor(y)), int(math.floor(z))
    if not W.inside(x, y, z):
        OUTSIDE.setdefault(MODULES[CURRENT[0]], []).append((x, y, z))
        return
    iy, iz, ix = y - W.oy, z - W.oz, x - W.ox
    before = W.grid[iy, iz, ix]
    if only_air and before != 0:
        return
    _raw_set(x, y, z, block)
    after = W.grid[iy, iz, ix]
    if after == before:
        return
    prev = OWNER[iy, iz, ix]
    cur = CURRENT[0]
    b_name = W.palette[before].split("[")[0]
    a_name = W.palette[after].split("[")[0]
    if before != 0 and b_name == a_name:
        # solo cambia el estado (forma de escalera, conexión de valla, mitad de trampilla...): el bloque sigue
        # siendo del módulo que lo puso; se anota aparte
        if prev != cur:
            STATE_EDITS.setdefault((MODULES[cur], MODULES[prev]), []).append((x, y, z))
        return
    if before != 0 and prev != cur and MODULES[prev] not in BASE and MODULES[cur] != "pulido":
        CONFLICTS.setdefault((MODULES[prev], MODULES[cur]), []).append((x, y, z))
    if MODULES[cur] == "pulido":
        POLISH_LOG.append((x, y, z, W.palette[before].replace("minecraft:", ""), W.palette[after].replace("minecraft:", ""),
                           MODULES[prev]))
    OWNER[iy, iz, ix] = cur
    if after != 0:
        e = EXTENTS.setdefault(MODULES[cur], [x, y, z, x, y, z])
        e[0], e[1], e[2] = min(e[0], x), min(e[1], y), min(e[2], z)
        e[3], e[4], e[5] = max(e[3], x), max(e[4], y), max(e[5], z)


W.set = _tracked_set
_raw_column = W.column


def _tracked_column(x, z, y1, y2, block):
    for y in range(y1, y2 + 1):
        _tracked_set(x, y, z, block)


W.column = _tracked_column

FACE, OPP, LEFT, st, slab, L = lg.FACE, lg.OPP, lg.LEFT, lg.st, lg.slab, lg.L
GRASS_TOP = lg.GRASS_TOP
DIRT = ["dirt", "dirt", "coarse_dirt", "dirt", "rooted_dirt"]
STONE = ["stone", "stone", "andesite", "stone", "tuff", "diorite", "stone", "granite"]
PLAZA = ["polished_andesite", "stone_bricks", "polished_andesite", "andesite", "stone_bricks", "mossy_stone_bricks"]
KEEP = "structure_void"

NPCS = []         # comerciantes y otros personajes que pone el plugin
MINE = {}         # entrada de la mina: el plugin cava el pozo y construye la mina debajo
BOXES = []        # edificios: huella exacta, plantas y orientación (para revisar paredes y tejados)
HOLOS = []        # carteles flotantes: (x, y, z, [líneas MiniMessage])
BUILDINGS = []    # huellas (x1, z1, x2, z2) para no poner árboles encima


def holo(x, y, z, *lines):
    HOLOS.append({"pos": [x + 0.5, y, z + 0.5], "lines": list(lines)})


# ================================================================== suelo

def ground():
    keep = W.pid(KEEP)
    for x in range(-R_OUT, R_OUT + 1):
        for z in range(-R_OUT, R_OUT + 1):
            d = math.hypot(x, z)
            if d > R_IN:
                # anillo y esquinas: no tocar (el plugin suaviza el anillo)
                W.grid[:, z - W.oz, x - W.ox] = keep
                continue
            W.column(x, z, G - DEPTH, G - 4, "stone")
            for y in range(G - DEPTH, G - 4):
                if hash3(x, y, z, 3) < 0.25:
                    W.set(x, y, z, texture(x, y, z, STONE, 3, 4))
            W.column(x, z, G - 3, G - 1, "dirt")
            W.set(x, G, z, texture(x, 0, z, GRASS_TOP, 4, 5))


def plaza():
    for x in range(-13, 14):
        for z in range(-13, 14):
            d = math.hypot(x, z)
            if d > 12.6:
                continue
            ring = int(d)
            if d > 11.6:
                b = "stone_brick_slab[type=top]" if False else "polished_andesite"
                b = texture(x, 0, z, ["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"], 1.5, 6)
            elif ring % 4 == 3:
                b = "smooth_stone"
            else:
                b = texture(x, 0, z, PLAZA, 1.6, 7)
            W.set(x, G, z, b)
    # rosa de los vientos de piedra en el suelo, hacia cada camino
    for k in range(1, 12):
        for (dx, dz) in FACE.values():
            if k > 4:
                W.set(dx * k, G, dz * k, "chiseled_stone_bricks" if k % 3 == 0 else "smooth_stone")
    fountain()
    # bancos mirando a la fuente
    for k in range(8):
        a = math.radians(22.5 + k * 45)
        bx, bz = round(9.5 * math.cos(a)), round(9.5 * math.sin(a))
        f = ("east" if bx > 0 else "west") if abs(bx) > abs(bz) else ("south" if bz > 0 else "north")
        W.set(bx, G + 1, bz, st("spruce", f))
        lx, lz = FACE[LEFT[f]]
        W.set(bx + lx, G + 1, bz + lz, f"spruce_trapdoor[facing={LEFT[f]},half=bottom,open=true]")
        W.set(bx - lx, G + 1, bz - lz, f"spruce_trapdoor[facing={OPP[LEFT[f]]},half=bottom,open=true]")
    # faroles en las diagonales y macizos de flores
    for k in range(4):
        a = math.radians(45 + k * 90)
        lg.lamp_post(round(12 * math.cos(a)), round(12 * math.sin(a)))
        fx, fz = round(15.5 * math.cos(a)), round(15.5 * math.sin(a))
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                if abs(dx) + abs(dz) <= 3:
                    W.set(fx + dx, G, fz + dz, "moss_block")
                    W.set(fx + dx, G + 1, fz + dz, lg.pick([("pink_tulip", 1), ("allium", 1), ("cornflower", 1),
                                                           ("oxeye_daisy", 1), ("azure_bluet", 1),
                                                           ("wildflowers[flower_amount=4,facing=north]", 2)]))
        W.set(fx, G + 1, fz, "flowering_azalea")


def fountain():
    """Fuente de piedra con un árbol de azalea en flor en el centro (el símbolo de Botanic)."""
    for x in range(-5, 6):
        for z in range(-5, 6):
            d = math.hypot(x, z)
            if d <= 4.6:
                if d > 3.7:
                    W.set(x, G, z, "stone_bricks")
                    W.set(x, G + 1, z, "stone_brick_wall" if False else texture(x, 1, z, ["stone_bricks", "mossy_stone_bricks"], 1.2, 8))
                    W.set(x, G + 2, z, "stone_brick_slab[type=bottom]")
                else:
                    W.set(x, G - 1, z, "stone_bricks")
                    W.set(x, G, z, "water")
                    W.set(x, G + 1, z, "water")
    # isla central con el árbol
    for x in range(-1, 2):
        for z in range(-1, 2):
            W.set(x, G, z, "mossy_stone_bricks")
            W.set(x, G + 1, z, "moss_block")
    for (x, z) in ((1, 1), (-1, 1), (1, -1), (-1, -1)):
        W.set(x, G + 2, z, "moss_carpet")
    for y in range(G + 2, G + 8):
        W.set(0, y, 0, "cherry_log[axis=y]" if False else "oak_log[axis=y]")
    seed = 4242
    lg.blob(0.5, G + 9, 0.5, 4.2, 2.8, 4.2, [L("flowering_azalea"), L("azalea"), L("flowering_azalea"), L("oak")], seed)
    lg.log_line(0, G + 6, 0, 2, G + 8, 1, "oak_log")
    lg.log_line(0, G + 6, 0, -2, G + 8, -1, "oak_log")
    for (x, z) in ((3, 0), (-3, 0), (0, 3), (0, -3)):
        W.set(x, G + 3, z, "air")
    # luces bajo el agua
    for (x, z) in ((2, 2), (-2, 2), (2, -2), (-2, -2)):
        W.set(x, G - 1, z, "sea_lantern")
    holo(0, G + 13.5, 0, "<color:#4A8B5C><bold>❀ Botanic Village ❀</bold></color>", "<gray>Botanic Survival · Botanic Network")


# ================================================================== caminos, seto y salidas

def roads():
    for (dx, dz) in FACE.values():
        # de la orilla de la plaza (r=13) hasta antes del borde del mapa (el camino mide ~3.2 de radio)
        lg.path([(dx * 16, dz * 16), (dx * (R_IN - 5), dz * (R_IN - 5))], 2.4, None, lanterns=True)


def hedge():
    for x in range(-R_IN, R_IN + 1):
        for z in range(-R_IN, R_IN + 1):
            d = math.hypot(x, z)
            if not (45.5 <= d <= 47.2):
                continue
            if abs(x) <= 4 or abs(z) <= 4:
                continue
            W.set(x, G, z, "grass_block")
            for y in (G + 1, G + 2):
                W.set(x, y, z, texture(x, y, z, [L("oak"), L("azalea"), L("oak"), L("flowering_azalea")], 2, 9))
    for (dx, dz) in FACE.values():
        gate(dx * 46, dz * 46, dx, dz)


def gate(cx, cz, dx, dz):
    """Arco de salida: dos pilares de piedra, viga de madera, faroles y un cartel flotante."""
    px, pz = (abs(dz), abs(dx))   # dirección a lo largo del arco
    for s in (-4, 4):
        x, z = cx + px * s, cz + pz * s
        for y in range(G + 1, G + 6):
            W.set(x, y, z, texture(x, y, z, ["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"], 1.3, 10))
        W.set(x, G + 6, z, "stone_brick_slab[type=bottom]")
    axis = "x" if px else "z"
    for s in range(-4, 5):
        x, z = cx + px * s, cz + pz * s
        W.set(x, G + 5, z, f"stripped_dark_oak_log[axis={axis}]")
        if abs(s) == 2:
            W.set(x, G + 4, z, "lantern[hanging=true]")
    side = {(0, -1): "norte", (0, 1): "sur", (1, 0): "este", (-1, 0): "oeste"}[(dx, dz)]
    holo(cx, G + 7.2, cz, f"<color:#7EB8D4>Salida {side}</color>", "<gray>A la naturaleza")


# ================================================================== edificios

def box(cx, cz, facing, w, d, floors=2):
    along_front = facing in ("north", "south")
    hw, hd = (w // 2, d // 2) if along_front else (d // 2, w // 2)
    return cx - hw, cz - hd, cx + hw, cz + hd


def building(cx, cz, facing, w, d, roof, floors=2):
    x1, z1, x2, z2 = box(cx, cz, facing, w, d)
    BUILDINGS.append((x1 - 3, z1 - 3, x2 + 3, z2 + 3))
    peak = lg.house(cx, cz, facing, w, d, floors, roof)
    if floors >= 2 and w >= 9:
        dormer_support(cx, cz, facing, x1, z1, x2, z2)
    BOXES.append({"module": MODULES[CURRENT[0]], "x1": x1, "z1": z1, "x2": x2, "z2": z2, "floors": floors,
                  "facing": facing, "peak": peak})
    # la casa del lobby deja un hueco de un bloque bajo las paredes (entre el cimiento y el muro): se tapa
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if (x in (x1, x2) or z in (z1, z2)) and W.is_air(x, G + 1, z):
                W.set(x, G + 1, z, texture(x, G + 1, z, lg.STONE_BASE, 1.5, 12))
    # la casa del lobby trae un barril de adorno: en el pueblo no hay cofres que saquear
    W.set(x1 + 1, G + 2, z1 + 1, "air")
    # si la puerta cae en la columna de una ventana, la casa del lobby deja la jardinera (trampilla y maceta)
    # justo delante de la puerta y no se puede entrar: se quita
    fx, fz = FACE[facing]
    dx_, dz_ = front_of(x1, z1, x2, z2, facing, 1)
    for y in (G + 2, G + 3):
        b = W.get(dx_, y, dz_)
        if "_trapdoor" in b or "potted_" in b:
            W.set(dx_, y, dz_, "air")
    return x1, z1, x2, z2, peak


def dormer_support(cx, cz, facing, x1, z1, x2, z2):
    """
    La buhardilla de la casa del lobby pone su tejadito un bloque por delante del marco, sin nada debajo.
    Se convierte en un mirador de un bloque de fondo: postes de tronco bajo cada escalón y ventana en el centro.
    """
    along_front = facing in ("north", "south")
    fx, fz = FACE[facing]
    top = G + 10
    if along_front:
        bx, bz = cx, (z2 + 1 if facing == "south" else z1 - 1)
    else:
        bx, bz = (x2 + 1 if facing == "east" else x1 - 1), cz
    for o in (-2, -1, 0, 1, 2):
        px, pz = (bx + o, bz + fz) if along_front else (bx + fx, bz + o)
        height = {2: 2, 1: 3, 0: 4}[abs(o)]
        for k in range(1, height + 1):
            y = top + k
            if o == 0 and k <= 2:
                W.set(px, y, pz, "glass_pane")
            elif o == 0 and k == 4:
                W.set(px, y, pz, "dark_oak_planks")
            else:
                W.set(px, y, pz, "stripped_dark_oak_log[axis=y]")


LIGHTS = []       # bloques de luz invisibles (solo donde un farolillo no queda bien)
LAMPS = []        # farolillos de jardín añadidos por iluminación
LADDERS = []      # escaleras de mano a la planta alta: (módulo, x, z)


def solid_cube(state):
    """Bloque entero que sostiene una escalera de mano por el lado (no vidrio, ni hojas, ni medio bloque)."""
    import check
    n = state.split("[")[0].replace("minecraft:", "")
    return check.full(n) and not n.endswith(("_leaves", "glass")) and n not in ("glass", "air", "structure_void")


def upstairs(x1, z1, x2, z2, facing):
    """
    La casa del lobby deja la planta alta cerrada (sin escalera) y a oscuras. Se abre un hueco en una esquina
    con escalera de mano pegada a la pared, y se amuebla poco: cama, alfombra, farol y una maceta.
    """
    fl = G + 6                      # suelo de la planta alta (se pisa en G + 7)
    along_front = facing in ("north", "south")
    door = front_of(x1, z1, x2, z2, facing, -1)   # celda de dentro, detrás de la puerta
    best = None
    for x in range(x1 + 1, x2):
        for z in range(z1 + 1, z2):
            # pegada a una pared que siga siendo pared arriba (en la fachada y la trasera la planta alta sale
            # un bloque hacia fuera): paredes laterales
            if along_front:
                if x not in (x1 + 1, x2 - 1):
                    continue
                wall = (x1, z) if x == x1 + 1 else (x2, z)
                face = "east" if x == x1 + 1 else "west"
            else:
                if z not in (z1 + 1, z2 - 1):
                    continue
                wall = (x, z1) if z == z1 + 1 else (x, z2)
                face = "south" if z == z1 + 1 else "north"
            ok = all(W.is_air(x, y, z) for y in range(G + 2, fl)) and all(W.is_air(x, y, z) for y in (fl + 1, fl + 2))
            ok = ok and all(solid_cube(W.get(wall[0], y, wall[1])) for y in range(G + 2, fl + 1))
            if not ok:
                continue
            dist = abs(x - door[0]) + abs(z - door[1])
            if best is None or dist > best[0]:
                best = (dist, x, z, face)
    if best is None:
        raise RuntimeError(f"{MODULES[CURRENT[0]]}: no hay sitio para la escalera de mano")
    _, lx, lz, face = best
    for y in range(G + 2, fl + 1):
        W.set(lx, y, lz, f"ladder[facing={face},waterlogged=false]")
    LADDERS.append((MODULES[CURRENT[0]], lx, lz))
    # muebles arriba, lejos del hueco
    cx, cz = (x1 + x2) // 2, (z1 + z2) // 2
    ox, oz = (x1 + x2) - lx, (z1 + z2) - lz          # esquina opuesta a la escalera
    sx = 1 if ox < cx else -1
    sz = 1 if oz < cz else -1
    # cama pegada a la pared, con la cabecera hacia la pared
    if along_front:
        hx, hz, fx_, fz_, bf = ox, oz, ox, oz + sz, ("north" if sz == 1 else "south")
    else:
        hx, hz, fx_, fz_, bf = ox, oz, ox + sx, oz, ("west" if sx == 1 else "east")
    W.set(hx, fl + 1, hz, f"red_bed[facing={bf},occupied=false,part=head]")
    W.set(fx_, fl + 1, fz_, f"red_bed[facing={bf},occupied=false,part=foot]")
    for (ax, az) in ((cx - 1, cz), (cx, cz), (cx + 1, cz), (cx - 1, cz + 1), (cx, cz + 1), (cx + 1, cz + 1)):
        if W.is_air(ax, fl + 1, az):
            W.set(ax, fl + 1, az, "green_carpet" if (ax + az) % 2 else "lime_carpet")
    # farol de pie en una esquina libre y una maceta en otra
    corners = [(x1 + 1, z1 + 1), (x2 - 1, z1 + 1), (x1 + 1, z2 - 1), (x2 - 1, z2 - 1)]
    free = [c for c in corners if W.is_air(c[0], fl + 1, c[1]) and abs(c[0] - lx) + abs(c[1] - lz) > 1
            and abs(c[0] - fx_) + abs(c[1] - fz_) > 0]
    if free:
        W.set(free[0][0], fl + 1, free[0][1], "lantern[hanging=false,waterlogged=false]")
    if len(free) > 1:
        W.set(free[-1][0], fl + 1, free[-1][1], "potted_azalea_bush")


def ranking_board(x, z):
    """Podio de los rankings junto a la plaza: tres bloques de altura distinta y un cartel flotante que el plugin
    va cambiando (misiones, racha, minerales, monstruos)."""
    W.set(x - 1, G + 1, z, "polished_andesite")
    W.set(x, G + 1, z, "gold_block")
    W.set(x, G + 2, z, "smooth_quartz_slab[type=bottom,waterlogged=false]")
    W.set(x + 1, G + 1, z, "polished_andesite_slab[type=bottom,waterlogged=false]")
    for dx in (-2, 2):
        W.set(x + dx, G + 1, z, "potted_flowering_azalea_bush")
    HOLOS.append({"pos": [x + 0.5, G + 4.6, z + 0.5], "lines": [
        "<gold><bold>🏆 Rankings</bold></gold>", "<gray>/top"], "id": "ranking"})


def notice_board(x, z):
    """Tablón de anuncios mirando a la plaza; el texto lo pone el plugin (village.announcements)."""
    for y in range(G + 1, G + 4):
        W.set(x - 2, y, z, "stripped_dark_oak_log[axis=y]")
        W.set(x + 2, y, z, "stripped_dark_oak_log[axis=y]")
    for dx in (-1, 0, 1):
        W.set(x + dx, G + 1, z, "spruce_slab[type=top,waterlogged=false]")
        W.set(x + dx, G + 2, z, "spruce_planks")
        W.set(x + dx, G + 3, z, "spruce_planks")
    for dx in range(-2, 3):
        W.set(x + dx, G + 4, z, "dark_oak_slab[type=bottom,waterlogged=false]")
    W.set(x, G, z - 1, "stone_bricks")
    HOLOS.append({"pos": [x + 0.5, G + 3.9, z - 0.2], "lines": [
        "<gold><bold>Tablón de anuncios</bold></gold>",
        "<gray>Novedades del servidor"], "id": "anuncios"})


def garden_lamps(max_lamps=24):
    """
    Iluminación de noche: farolillos de jardín (dos postes de valla con un farol encima) en el césped del pueblo,
    cada uno donde más suelo transitable sin luz ilumina. Fuera del seto (franja de 3 bloques hasta el borde
    del pueblo) no se ponen farolillos: ahí se usan bloques de luz invisibles encima del seto.
    """
    import audit
    sp = (0, G + 1, 10)

    def dark_cells():
        T = audit.tables(W)
        level = audit.luz(W, T)
        reach = audit.navegacion(W, T, sp)
        ys, zs, xs = np.nonzero(audit.spawnable(W, T, level) & reach)
        return np.array([xs + W.ox, ys + W.oy, zs + W.oz]).T if len(xs) else np.zeros((0, 3), int)

    def clear_around(x, z):
        if not all(W.is_air(x, y, z) for y in (G + 1, G + 2, G + 3)):
            return False      # el poste no pisa flores ni plantas de otro módulo
        return all(W.is_air(x + dx, y, z + dz) or W.get(x + dx, y, z + dz).split("[")[0].replace("minecraft:", "")
                   in audit.PASS for dx in (-1, 0, 1) for dz in (-1, 0, 1) for y in (G + 1, G + 2, G + 3))

    # lejos de las paredes de las casas (2 bloques) y de puestos, pozo y granja (1 bloque)
    houses = {(b["x1"] - 3, b["z1"] - 3, b["x2"] + 3, b["z2"] + 3) for b in BOXES}
    keep_out = [(b["x1"], b["z1"], b["x2"], b["z2"], 2) for b in BOXES] + \
               [(x1, z1, x2, z2, 1) for (x1, z1, x2, z2) in BUILDINGS if (x1, z1, x2, z2) not in houses]
    cand = [(x, z) for x in range(-44, 45) for z in range(-44, 45)
            if 13 <= math.hypot(x, z) <= 44 and W.get(x, G, z).endswith(("grass_block", "moss_block"))
            and not any(x1 - m <= x <= x2 + m and z1 - m <= z <= z2 + m for (x1, z1, x2, z2, m) in keep_out)
            and not (FARM[0] - 2 <= x <= FARM[2] + 2 and FARM[1] - 2 <= z <= FARM[3] + 2)]
    placed = []
    allcand = list(cand)
    for _ in range(max_lamps):
        cells = dark_cells()
        if not len(cells):
            break
        cells = cells[np.hypot(cells[:, 0], cells[:, 2]) <= 45]
        best = None
        for (x, z) in cand:
            # luz >= 1 a distancia (por caras) <= 14 del farol en G+3; se cuenta hasta 12 por si algo la tapa
            gain = int((np.abs(cells[:, 0] - x) + np.abs(cells[:, 1] - (G + 3)) + np.abs(cells[:, 2] - z) <= 12).sum())
            if gain and (best is None or gain > best[0]) and clear_around(x, z):
                best = (gain, x, z)
        if best is None and len(cells):
            # huecos pequeños entre farolillos: se permite uno más cerca de los demás (a más de 3 bloques)
            for (x, z) in allcand:
                if all(abs(x - a) + abs(z - b) > 3 for (a, b) in placed):
                    gain = int((np.abs(cells[:, 0] - x) + np.abs(cells[:, 1] - (G + 3)) + np.abs(cells[:, 2] - z) <= 12).sum())
                    if gain and (best is None or gain > best[0]) and clear_around(x, z):
                        best = (gain, x, z)
        if best is None:
            break
        _, x, z = best
        post = "spruce_fence[north=false,south=false,east=false,west=false,waterlogged=false]"
        W.set(x, G + 1, z, post)
        W.set(x, G + 2, z, post)
        W.set(x, G + 3, z, "lantern[hanging=false,waterlogged=false]")
        placed.append((x, z))
        cand = [(a, b) for (a, b) in cand if abs(a - x) + abs(b - z) > 6]
    # franja de fuera del seto y lo que quede: bloques de luz invisibles en el aire, encima del seto
    for _ in range(40):
        cells = dark_cells()
        cells = cells[np.hypot(cells[:, 0], cells[:, 2]) >= 43] if len(cells) else cells
        if not len(cells):
            break
        x, y, z = (int(v) for v in cells[0])
        best = None
        for (hx, hz) in ((hx, hz) for hx in range(x - 6, x + 7) for hz in range(z - 6, z + 7)):
            if not 44 <= math.hypot(hx, hz) <= R_IN - 1 or not W.is_air(hx, G + 3, hz) or not W.is_air(hx, G + 4, hz):
                continue
            if W.is_air(hx, G + 2, hz) and W.is_air(hx, G + 1, hz):
                continue          # solo encima de algo (seto, poste): nunca en medio del paso
            gain = int((np.abs(cells[:, 0] - hx) + np.abs(cells[:, 1] - (G + 3)) + np.abs(cells[:, 2] - hz) <= 12).sum())
            if best is None or gain > best[0]:
                best = (gain, hx, hz)
        if best is None:
            break
        W.set(best[1], G + 3, best[2], "light[level=15,waterlogged=false]")
        LIGHTS.append((best[1], best[2]))
    return placed


def front_of(x1, z1, x2, z2, facing, out=3):
    cx, cz = (x1 + x2) // 2, (z1 + z2) // 2
    if facing == "north":
        return cx, z1 - out
    if facing == "south":
        return cx, z2 + out
    if facing == "east":
        return x2 + out, cz
    return x1 - out, cz


def town_hall():
    f = "east"
    x1, z1, x2, z2, peak = building(-15, -28, f, 13, 9, ("deepslate_tile", "dark_oak", "deepslate_tile"))
    y = G + 2
    # mostrador, atril con el libro de reglas, bandera
    for z in range(z1 + 3, z2 - 2):
        W.set(x1 + 3, y, z, "spruce_planks" if z != (z1 + z2) // 2 else "lectern[facing=east,has_book=false]")
    W.set(x1 + 1, y, z2 - 1, "green_banner[rotation=4]")
    W.set(x2 - 1, y, z1 + 1, "potted_flowering_azalea_bush")
    W.set(x2 - 1, y, z2 - 1, "potted_flowering_azalea_bush")
    cz = (z1 + z2) // 2
    # alfombra roja desde la puerta hasta el mostrador, velas en el mostrador, silla del alcalde
    for x in range(x1 + 4, x2):
        W.set(x, y, cz, "red_carpet")
    for z in (z1 + 3, z2 - 3):
        W.set(x1 + 3, y + 1, z, "candle[candles=3,lit=true,waterlogged=false]")
    W.set(x1 + 2, y, cz, st("spruce", "west"))
    # estanterías detrás del mostrador y bancos para los visitantes mirando al mostrador
    for z in range(cz - 2, cz + 3):
        if z != cz:
            W.set(x1 + 1, y, z, "bookshelf", only_air=True)
    for z in (cz - 3, cz - 2, cz + 2, cz + 3):
        W.set(x2 - 2, y, z, st("spruce", "east"), only_air=True)
    furnish_upstairs(x1, z1, x2, z2, f)
    hx, hz = front_of(x1, z1, x2, z2, f, 2)
    holo(hx, G + 4.6, hz, "<gold><bold>Ayuntamiento</bold></gold>", "<gray>Reglas: <yellow>/rules</yellow>",
         "<gray>Ayuda: <yellow>/help</yellow>")


def library():
    f = "west"
    x1, z1, x2, z2, peak = building(15, -28, f, 13, 9, ("dark_oak", "spruce", "dark_oak"))
    y = G + 2
    cx, cz = (x1 + x2) // 2, (z1 + z2) // 2
    # estanterías alrededor de la mesa de encantamientos (15 para el nivel máximo)
    W.set(cx, y, cz, "enchanting_table")
    for x in range(cx - 2, cx + 3):
        for z in range(cz - 2, cz + 3):
            if max(abs(x - cx), abs(z - cz)) == 2 and not (x == cx - 2 and z == cz) and not (x == cx and z in (cz - 2, cz + 2)):
                W.set(x, y, z, "bookshelf")
                W.set(x, y + 1, z, "bookshelf" if (x + z) % 2 == 0 else "chiseled_bookshelf[facing=north]" if False else "bookshelf")
    W.set(x2 - 1, y, z1 + 1, "lectern[facing=west,has_book=false]")
    W.set(x2 - 1, y, z2 - 1, "cartography_table")
    # alfombra morada dentro del círculo de estanterías, mesas de lectura con velas y más estanterías al fondo
    for x in range(cx - 1, cx + 2):
        for z in range(cz - 1, cz + 2):
            W.set(x, y, z, "purple_carpet", only_air=True)
    for (tx, tz) in ((cx - 2, z1 + 2), (cx + 2, z2 - 2)):
        W.set(tx, y, tz, slab("spruce", "top"))
        W.set(tx, y + 1, tz, "candle[candles=2,lit=true,waterlogged=false]")
        W.set(tx - 1, y, tz, st("spruce", "west"), only_air=True)
    for z in range(z1 + 3, z2 - 2):
        W.set(x2 - 1, y, z, "bookshelf", only_air=True)
    W.set(x1 + 1, y, z1 + 1, "potted_fern", only_air=True)
    W.set(x1 + 1, y, z2 - 1, "potted_fern", only_air=True)
    furnish_upstairs(x1, z1, x2, z2, f)
    hx, hz = front_of(x1, z1, x2, z2, f, 2)
    holo(hx, G + 4.6, hz, "<light_purple><bold>Biblioteca</bold></light_purple>", "<gray>Mesa de encantamientos gratis")


def smithy():
    f = "south"
    x1, z1, x2, z2, peak = building(30, -12, f, 11, 7, ("spruce", "dark_oak", "spruce"), floors=1)
    y = G + 2
    W.set(x1 + 1, y, z1 + 1, "blast_furnace[facing=south]")
    W.set(x1 + 2, y, z1 + 1, "smithing_table")
    W.set(x2 - 2, y, z1 + 1, "anvil[facing=east]")
    W.set(x2 - 1, y, z1 + 1, "grindstone[face=floor,facing=north]")
    W.set(x2 - 1, y, z2 - 1, "stonecutter[facing=north]")
    W.set(x1 + 1, y, z2 - 1, "crafting_table")
    # horno, caldero, montón de carbón y leña junto a la pared
    W.set(x1 + 3, y, z1 + 1, "furnace[facing=south,lit=false]", only_air=True)
    W.set(x1 + 1, y, z1 + 3, "cauldron", only_air=True)
    W.set(x2 - 3, y, z1 + 1, "coal_block", only_air=True)
    W.set(x2 - 1, y, z1 + 2, "stripped_spruce_log[axis=z]", only_air=True)
    # leña apilada fuera, junto a la pared oeste
    for z in range(z1 + 1, z1 + 4):
        W.set(x1 - 2, G + 1, z, "stripped_spruce_log[axis=z]")
    W.set(x1 - 2, G + 2, z1 + 2, "stripped_spruce_log[axis=z]")
    # patio con yunque y caldero
    W.set(x2 + 2, G + 1, z2 + 1, "anvil[facing=north]")
    W.set(x2 + 2, G + 1, z2 - 1, "water_cauldron[level=3]")
    hx, hz = front_of(x1, z1, x2, z2, f, 2)
    holo(hx, G + 4.6, hz, "<gray><bold>Herrería</bold>", "<gray>Yunques y mesas de herrería gratis")


def market():
    for (cx, cloth) in ((19, "yellow"), (26, "light_blue"), (33, "lime")):
        lg.stall(cx, 7, "north", cloth)
        # los postes de atrás suben un bloque más para sostener la fila alta del toldo
        for sx in (cx - 2, cx + 2):
            W.set(sx, G + 4, 9, "spruce_fence")
        BUILDINGS.append((cx - 3, 6, cx + 3, 11))
    # cambia los barriles de los puestos por toneles decorativos que no se abren
    for x in range(16, 37):
        for z in range(6, 11):
            if W.get(x, G + 1, z).startswith("minecraft:barrel"):
                W.set(x, G + 1, z, "hay_block[axis=y]")
    holo(26, G + 6.4, 7, "<green><bold>Mercado</bold></green>", "<gray>Compra y vende minerales",
         "<gray>Habla con el comerciante o usa <yellow>/tienda</yellow>")
    NPCS.append({"type": "shop", "pos": [26.5, G + 1, 8.5, 180, 0]})


def homes():
    for (name, cx, cz, f, w, d, roof) in (
            ("casa-noroeste", -30, -13, "south", 9, 7, ("dark_oak", "spruce", "dark_oak")),
            ("casa-suroeste", -28, 15, "north", 11, 7, ("spruce", "dark_oak", "spruce")),
            ("casa-sur", 12, 31, "west", 9, 7, ("deepslate_tile", "dark_oak", "dark_oak"))):
        with module(name):
            x1, z1, x2, z2, _ = building(cx, cz, f, w, d, roof)
            home_interior(x1, z1, x2, z2, f)
            furnish_upstairs(x1, z1, x2, z2, f)


def home_interior(x1, z1, x2, z2, facing):
    """Planta baja de una casa: cocina al fondo, mesa con dos sillas, alfombra, estantería y plantas."""
    y = G + 2
    cx, cz = (x1 + x2) // 2, (z1 + z2) // 2
    along_front = facing in ("north", "south")
    # fila del fondo (lejos de la puerta)
    if facing == "south":
        back = [(x, z1 + 1) for x in range(x1 + 2, x2 - 1)]
    elif facing == "north":
        back = [(x, z2 - 1) for x in range(x1 + 2, x2 - 1)]
    elif facing == "east":
        back = [(x1 + 1, z) for z in range(z1 + 2, z2 - 1)]
    else:
        back = [(x2 - 1, z) for z in range(z1 + 2, z2 - 1)]
    kitchen = [f"furnace[facing={facing},lit=false]", f"smoker[facing={facing},lit=false]", "bookshelf",
               "potted_red_tulip", "bookshelf"]
    for (bx, bz), b in zip(back, kitchen):
        W.set(bx, y, bz, b, only_air=True)
    # mesa en el centro con dos sillas a los lados (no en la línea de la puerta)
    if along_front:
        tx, tz = cx - 2, cz
        chairs = [((tx, tz - 1), "north"), ((tx, tz + 1), "south")]
    else:
        tx, tz = cx, cz - 2
        chairs = [((tx - 1, tz), "west"), ((tx + 1, tz), "east")]
    W.set(tx, y, tz, slab("spruce", "top"), only_air=True)
    W.set(tx, y + 1, tz, "candle[candles=1,lit=true,waterlogged=false]", only_air=True)
    for (px, pz), back_side in chairs:
        W.set(px, y, pz, st("spruce", back_side), only_air=True)
    # alfombra al otro lado
    rx, rz = (cx + 2, cz) if along_front else (cx, cz + 2)
    for dx in (-1, 0, 1) if along_front else (0,):
        for dz in (0,) if along_front else (-1, 0, 1):
            W.set(rx + dx, y, rz + dz, "brown_carpet", only_air=True)


def furnish_upstairs(x1, z1, x2, z2, facing):
    """Después de amueblar la planta baja: escalera de mano a la planta alta y sus muebles."""
    upstairs(x1, z1, x2, z2, facing)
    fl = G + 6
    cx, cz = (x1 + x2) // 2, (z1 + z2) // 2
    # una estantería y un baúl de adorno (barril cerrado no; mejor bloques sin inventario) junto a las paredes
    for (x, z) in ((x1 + 1, cz + 1), (x2 - 1, cz - 1)):
        if W.is_air(x, fl + 1, z) and W.is_air(x, fl + 2, z):
            W.set(x, fl + 1, z, "bookshelf")
            break


def mine_hut():
    """Caseta de la mina: el pozo con escalera de mano baja a la mina pública (la construye el plugin)."""
    f = "north"
    x1, z1, x2, z2, peak = building(28, 24, f, 9, 7, ("deepslate_tile", "dark_oak", "deepslate_tile"), floors=1)
    sx, sz = 30, 24
    # interior: barandilla alrededor del pozo, carriles y vagoneta de adorno, picos en la pared
    for (x, z) in ((sx - 1, sz), (sx + 1, sz), (sx - 1, sz + 1), (sx, sz + 1), (sx + 1, sz + 1)):
        W.set(x, G + 2, z, "air")
    W.set(sx - 1, G + 2, sz, "cobblestone_wall[up=true]")
    W.set(sx + 1, G + 2, sz, "cobblestone_wall[up=true]")
    W.set(x1 + 1, G + 2, z2 - 1, "rail[shape=east_west]")
    W.set(x1 + 2, G + 2, z2 - 1, "rail[shape=east_west]")
    W.set(x1 + 1, G + 2, z1 + 1, "chiseled_stone_bricks")
    W.set(x1 + 1, G + 3, z1 + 1, "lantern[hanging=false]")
    MINE.update({"shaft": [sx, sz]})
    hx, hz = front_of(x1, z1, x2, z2, f, 2)
    holo(hx, G + 4.6, hz, "<aqua><bold>Mina pública</bold></aqua>", "<gray>Minerales gratis que se reinician solos",
         "<gray>Baja por la escalera de la caseta")


def well(cx, cz):
    for x in range(cx - 1, cx + 2):
        for z in range(cz - 1, cz + 2):
            for y in range(G + 1, G + 6):
                W.set(x, y, z, "air")
            if (x, z) == (cx, cz):
                for y in range(G - 6, G + 1):
                    W.set(x, y, z, "water")
            else:
                W.set(x, G, z, "cobblestone")
                W.set(x, G + 1, z, "cobblestone_wall[up=true]" if (x != cx and z != cz) else "mossy_cobblestone")
    for (x, z) in ((cx - 1, cz - 1), (cx + 1, cz - 1), (cx - 1, cz + 1), (cx + 1, cz + 1)):
        W.set(x, G + 2, z, "spruce_fence")
        W.set(x, G + 3, z, "spruce_fence")
    for x in range(cx - 1, cx + 2):
        for z in range(cz - 1, cz + 2):
            W.set(x, G + 4, z, "spruce_slab[type=bottom]")
    W.set(cx, G + 3, cz, "lantern[hanging=true]")
    BUILDINGS.append((cx - 2, cz - 2, cx + 2, cz + 2))


FARM = (-21, 23, -9, 37)    # x1, z1, x2, z2 (interior de cultivo)


def farm():
    x1, z1, x2, z2 = FARM
    for x in range(x1 - 1, x2 + 2):
        for z in range(z1 - 1, z2 + 2):
            for y in range(G + 1, G + 6):
                W.set(x, y, z, "air")
            edge = x in (x1 - 1, x2 + 1) or z in (z1 - 1, z2 + 1)
            if edge:
                W.set(x, G, z, "grass_block")
                W.set(x, G + 1, z, "oak_fence")
            elif (x - x1) % 5 == 2:
                W.set(x, G, z, "water")
                W.set(x, G - 1, z, "dirt")
            else:
                W.set(x, G, z, "farmland[moisture=7]")
                crop = "carrots[age=7]" if z > z2 - 4 else "potatoes[age=7]" if z < z1 + 3 else "wheat[age=7]"
                W.set(x, G + 1, z, crop)
    # puerta hacia el camino sur y otra hacia la plaza
    W.set(x2 + 1, G + 1, z1 + 4, "oak_fence_gate[facing=east,open=false]")
    W.set((x1 + x2) // 2, G + 1, z1 - 1, "oak_fence_gate[facing=north,open=false]")
    # espantapájaros y compostador
    sx, sz = x1 - 3, (z1 + z2) // 2
    W.set(sx, G + 1, sz, "spruce_fence")
    W.set(sx, G + 2, sz, "hay_block[axis=y]")
    W.set(sx, G + 3, sz, "carved_pumpkin[facing=east]")
    W.set(sx, G + 2, sz - 1, "spruce_fence[south=true]")
    W.set(sx, G + 2, sz + 1, "spruce_fence[north=true]")
    W.set(x2 + 2, G + 1, z2, "composter[level=0]")
    BUILDINGS.append((x1 - 4, z1 - 2, x2 + 3, z2 + 2))
    holo(x2 + 3, G + 3.2, z1 + 4, "<yellow><bold>Granja comunal</bold></yellow>",
         "<gray>Cosecha lo que esté maduro:", "<gray>se vuelve a plantar solo")


# ================================================================== naturaleza

PATH_BLOCKS = ("dirt_path", "coarse_dirt", "packed_mud", "rooted_dirt", "gravel")


def decorate_outside():
    """
    Detalles de fuera: flores al borde de los caminos, bancos mirando al camino, pacas de heno junto a la granja,
    cajas y calabazas junto al mercado y macizos de flores delante de las casas. Solo sobre césped libre.
    """
    def grass(x, z):
        return W.get(x, G, z).endswith(("grass_block", "moss_block")) and W.is_air(x, G + 1, z)

    def near_door(x, z):
        for b in BOXES:
            dx, dz = front_of(b["x1"], b["z1"], b["x2"], b["z2"], b["facing"], 2)
            if abs(x - dx) <= 1 and abs(z - dz) <= 2 or abs(x - dx) <= 2 and abs(z - dz) <= 1:
                return True
        return False

    flowers = [("poppy", 2), ("dandelion", 2), ("cornflower", 2), ("oxeye_daisy", 2), ("azure_bluet", 1),
               ("allium", 1), ("pink_tulip", 1), ("lily_of_the_valley", 1)]
    # flores al borde de los caminos
    for x in range(-45, 46):
        for z in range(-45, 46):
            d = math.hypot(x, z)
            if d < 14 or d > 44 or not grass(x, z) or near_door(x, z):
                continue
            touches = any(W.get(x + a, G, z + b).split("[")[0].replace("minecraft:", "") in PATH_BLOCKS
                          for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))
            if touches and hash3(x, 7, z, 140) < 0.3:
                W.set(x, G + 1, z, lg.pick(flowers))
    # bancos junto a los caminos, mirando al camino
    for (dx, dz), f in (((0, -1), "north"), ((0, 1), "south"), ((1, 0), "east"), ((-1, 0), "west")):
        for dist in (24, 38):
            side = 6 if dist == 24 else -6
            px, pz = abs(dz) * side, abs(dx) * side           # a un lado del camino
            bx, bz = dx * dist + px, dz * dist + pz
            look = ("east" if side < 0 else "west") if dz else ("south" if side < 0 else "north")
            along = (0, 1) if dz else (1, 0)
            cells = [(bx + along[0] * k, bz + along[1] * k) for k in (-1, 0, 1)]
            if all(grass(cx_, cz_) and free(cx_, cz_, 1) for cx_, cz_ in cells):
                # el respaldo mira al lado contrario del camino
                W.set(cells[1][0], G + 1, cells[1][1], st("spruce", OPP[look]))
                lf = "north" if along == (0, 1) else "west"
                W.set(cells[0][0], G + 1, cells[0][1], f"spruce_trapdoor[facing={lf},half=bottom,open=true]")
                W.set(cells[2][0], G + 1, cells[2][1], f"spruce_trapdoor[facing={OPP[lf]},half=bottom,open=true]")
    # junto a la granja: pacas de heno y un barril de agua (caldero)
    x1, z1, x2, z2 = FARM
    for (x, z, b) in ((x1 - 3, z1, "hay_block[axis=y]"), (x1 - 3, z1 + 1, "hay_block[axis=x]"),
                      (x1 - 4, z1, "hay_block[axis=z]"), (x1 - 3, z2, "water_cauldron[level=3]")):
        if grass(x, z):
            W.set(x, G + 1, z, b)
    if W.get(x1 - 3, G + 1, z1).endswith("[axis=y]"):
        W.set(x1 - 3, G + 2, z1, "hay_block[axis=x]")
    # junto al mercado: calabazas, melones y heno
    for (x, z, b) in ((15, 12, "pumpkin"), (16, 12, "hay_block[axis=x]"), (15, 13, "melon"),
                      (37, 12, "hay_block[axis=y]"), (37, 13, "carved_pumpkin[facing=south]")):
        if grass(x, z):
            W.set(x, G + 1, z, b)
    # macizos de flores pegados a la fachada de cada casa (a los lados de la puerta)
    for b in BOXES:
        f = b["facing"]
        fx, fz = FACE[f]
        dx_, dz_ = front_of(b["x1"], b["z1"], b["x2"], b["z2"], f, 1)
        for o in (-3, -2, 2, 3):
            x, z = (dx_ + o, dz_) if f in ("north", "south") else (dx_, dz_ + o)
            if grass(x, z):
                W.set(x, G + 1, z, lg.pick(flowers))


def free(x, z, m=3):
    if math.hypot(x, z) < 22 or math.hypot(x, z) > 43:
        return False
    if abs(x) <= 5 + m or abs(z) <= 5 + m:
        return False
    return not any(x1 - m <= x <= x2 + m and z1 - m <= z <= z2 + m for (x1, z1, x2, z2) in BUILDINGS)


def trees():
    placed = []
    tries = 0
    while len(placed) < 22 and tries < 4000:
        tries += 1
        a = rnd.uniform(0, math.tau)
        d = rnd.uniform(22, 43)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        if not free(x, z, 4) or any(abs(x - tx) + abs(z - tz) < 9 for (tx, tz) in placed):
            continue
        if not W.get(x, G, z).endswith(("grass_block", "moss_block")):
            continue
        placed.append((x, z))
        r = rnd.random()
        if r < 0.5:
            lg.apple_tree(x, G + 1, z, rnd.uniform(0.85, 1.1))
        elif r < 0.75:
            lg.oak(x, G + 1, z, rnd.uniform(0.9, 1.2))
        else:
            lg.birch(x, G + 1, z)
    for _ in range(220):
        x, z = rnd.randint(-R_IN, R_IN), rnd.randint(-R_IN, R_IN)
        if math.hypot(x, z) > 45 or not free(x, z, 1):
            continue
        if W.get(x, G, z).endswith("grass_block") and W.is_air(x, G + 1, z):
            W.set(x, G + 1, z, lg.pick([("short_grass", 6), ("fern", 1), ("dandelion", 1), ("poppy", 1),
                                         ("bush", 1), ("wildflowers[flower_amount=3,facing=east]", 1)]))


def spawn_board():
    """Cartel flotante de bienvenida delante del punto de aparición."""
    holo(0, G + 3.4, 6, "<white><bold>¡Bienvenido!</bold></white>",
         "<gray>Guarda tu casa con <yellow>/sethome</yellow>, vuelve con <yellow>/home</yellow>",
         "<gray>Protege tu terreno con una <gold>pala de oro</gold>",
         "<gray>Visita a un amigo con <yellow>/tpa nombre</yellow>",
         "<gray>Premio diario: <yellow>/diario</yellow> · Misiones: <yellow>/misiones</yellow>",
         "<gray>Sal por cualquier camino para explorar")


def polish():
    """Arreglos finales para que nada se caiga ni se rompa con la primera actualización de bloques."""
    def name(x, y, z):
        return W.get(x, y, z).replace("minecraft:", "")

    for y in range(W.oy, W.oy + W.sy):
        for z in range(W.oz, W.oz + W.sz):
            for x in range(W.ox, W.ox + W.sx):
                b = name(x, y, z)
                if b == "air" or b == KEEP:
                    continue
                if b == "lantern[hanging=true]":
                    up = name(x, y + 1, z)
                    down = name(x, y - 1, z)
                    if "_stairs[" in up and (down.endswith("[type=top]") or down in ("stone_bricks", "spruce_planks")):
                        W.set(x, y, z, "lantern[hanging=false]")   # bajo un alero: mejor apoyado abajo
                    elif "_stairs[" in up:
                        W.set(x, y, z, "air")                      # sin apoyo seguro: mejor sin farol
                    elif "_trapdoor[" in up and "half=top" in up:
                        W.set(x, y + 1, z, up.replace("half=top", "half=bottom"))      # la trampilla baja sí lo sostiene
                    elif up.endswith("_slab[type=top]"):
                        W.set(x, y + 1, z, up.replace("type=top", "type=bottom"))
                    elif up == "air":
                        W.set(x, y + 1, z, "iron_chain[axis=y]")
                    elif up.endswith("_carpet"):
                        W.set(x, y + 1, z, up.replace("_carpet", "_wool"))
                elif b.endswith("_carpet") and name(x, y - 1, z) == "air":
                    W.set(x, y, z, "air")       # toldo del mercado: la alfombra en el aire se caería
                elif "_door[" in b and "half=lower" in b:
                    if name(x, y - 1, z) == "air":
                        W.set(x, y - 1, z, "stone_bricks")
                    # escalón de entrada: el piso está un bloque más alto que el camino
                    f = b.split("facing=")[1].split(",")[0]
                    dx, dz = FACE[f]
                    if W.is_air(x + dx, y - 1, z + dz):
                        W.set(x + dx, y - 1, z + dz, st("stone_brick", OPP[f]))
                        W.set(x + dx, y - 2, z + dz, "stone_bricks")
    # dinteles: el muro de la casa del lobby deja aire sobre las puertas
    for y in range(W.oy, W.oy + W.sy):
        for z in range(W.oz, W.oz + W.sz):
            for x in range(W.ox, W.ox + W.sx):
                b = name(x, y, z)
                if "_door[" in b and "half=upper" in b and W.is_air(x, y + 1, z):
                    f = b.split("facing=")[1].split(",")[0]
                    axis = "x" if f in ("north", "south") else "z"
                    W.set(x, y + 1, z, f"stripped_dark_oak_log[axis={axis}]")
    # conexiones de vallas, paneles y muros, y forma de las escaleras, como las dejaría el juego
    def get(x, y, z):
        return rules.parse(W.get(x, y, z))

    changes = []
    for y in range(W.oy, W.oy + W.sy):
        for z in range(W.oz, W.oz + W.sz):
            for x in range(W.ox, W.ox + W.sx):
                b = W.get(x, y, z)
                if b == "minecraft:air":
                    continue
                want = rules.connections(get, x, y, z) or rules.stair_shape(get, x, y, z)
                if want and "minecraft:" + want != b:
                    changes.append((x, y, z, want))
    for (x, y, z, want) in changes:
        W.set(x, y, z, want)
    # el anillo exterior siempre queda "no tocar" (los caminos no deben pisarlo)
    keep = W.pid(KEEP)
    for x in range(-R_OUT, R_OUT + 1):
        for z in range(-R_OUT, R_OUT + 1):
            if math.hypot(x, z) > R_IN:
                col = W.grid[:, z - W.oz, x - W.ox]
                for iy in np.flatnonzero(col != keep).tolist():
                    RING_SPILL.setdefault(MODULES[OWNER[iy, z - W.oz, x - W.ox]], []).append((x, iy + W.oy, z))
                col[:] = keep


def main():
    with module("suelo"):
        ground()
    with module("plaza"):
        plaza()
    with module("caminos"):
        roads()
    with module("ayuntamiento"):
        town_hall()
    with module("biblioteca"):
        library()
    with module("herreria"):
        smithy()
    with module("mercado"):
        market()
    homes()
    with module("pozo"):
        well(9, 18)
    with module("caseta-mina"):
        mine_hut()
    with module("granja"):
        farm()
    with module("seto"):
        hedge()
    with module("tablon"):
        notice_board(5, 14)
    with module("podio"):
        ranking_board(-5, 14)
    with module("arboles"):
        trees()
    with module("decoracion"):
        decorate_outside()
    spawn_board()
    with module("pulido"):
        polish()
    # al final: la luz se mide con todo ya colocado y pulido (el pulido quita algún farol sin apoyo)
    with module("farolillos"):
        LAMPS[:] = garden_lamps()
    W.markers = {
        "ground": G,
        "radius": R_IN,
        "blend": R_OUT,
        # mirando al norte, hacia la fuente
        "spawn": [0.5, G + 1, 10.5, 180, 0],
        "farm": list(FARM),
        "mine": MINE,
        "npcs": NPCS,
        "holograms": HOLOS,
    }
    out = os.path.join(HERE, "..", "..", "plugins", "networksurvival", "src", "main", "resources", "map")
    os.makedirs(out, exist_ok=True)
    p = os.path.join(out, "village.mcnmap")
    W.export(p)
    print("bloques:", W.count(), "paleta:", len(W.palette), "archivo:", os.path.getsize(p), "bytes")
    return W


if __name__ == "__main__":
    main()
