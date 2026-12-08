"""
Genera el mapa del lobby de Botánica Network: isla flotante (el jardín) con plaza, fuente, salón principal,
pabellones de Survival y SkyWars, mercado, árboles, cascadas, islas pequeñas y un parkour sobre el vacío.

Uso:  python tools/lobbygen/gen.py   -> escribe plugins/networklobby/src/main/resources/map/lobby.mcnmap
"""
import math
import os
import random
import sys

sys.path.insert(0, os.path.dirname(__file__))
from world import World, fbm, noise2  # noqa: E402

SEED = 2612
rnd = random.Random(SEED)
W = World(ox=-80, oy=28, oz=-80, sx=161, sy=112, sz=196)   # x -80..80, y 28..139, z -80..115
GROUND = 100          # bloque del suelo; los jugadores pisan en y=101

FACE = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}
OPP = {"north": "south", "south": "north", "east": "west", "west": "east"}


def full_of(mat):
    return {"purpur": "purpur_block", "waxed_oxidized_cut_copper": "waxed_oxidized_cut_copper",
            "red_nether_brick": "red_nether_bricks"}.get(mat, mat + "_planks")


def leaves(kind="oak"):
    return f"{kind}_leaves[persistent=true]"


def stairs(mat, facing, half="bottom"):
    return f"{mat}_stairs[facing={facing},half={half},shape=straight]"


def pick(options):
    r = rnd.random() * sum(w for _, w in options)
    for b, w in options:
        r -= w
        if r <= 0:
            return b
    return options[-1][0]


# ============================================================ isla principal

def radius(theta):
    return 54 + 5 * math.sin(3 * theta + 1.1) + 3.5 * math.sin(5 * theta + 2.3) + 2 * math.sin(9 * theta)


HILLS = [  # (x, z, radio, altura) colinas rocosas con terrazas que enmarcan el lobby
    (36, -40, 19, 24),
    (-38, -36, 17, 19),
    (-36, 36, 12, 10),
    (46, 30, 11, 9),
    (0, -66, 10, 12),
]
FLAT = []  # zonas que deben quedar planas (plaza, caminos, edificios)


def flat_zone(x, z):
    for (x1, z1, x2, z2) in FLAT:
        if x1 <= x <= x2 and z1 <= z <= z2:
            return True
    return math.hypot(x, z) <= 19


def surface(x, z):
    d = math.hypot(x, z)
    if flat_zone(x, z):
        return GROUND
    h = GROUND
    for (hx, hz, r, ht) in HILLS:
        dd = math.hypot(x - hx, z - hz) / (r * (0.85 + 0.3 * noise2(x, z, 9, 5)))
        if dd < 1:
            raw = ht * (1 - dd ** 2.2)
            h = max(h, GROUND + int(raw / 3) * 3 + (1 if raw % 3 > 2 else 0))
    if h == GROUND and d > 24:
        h += int(fbm(x, z, 14, 11) * 2.4 - 0.6)
    return h


def build_island():
    tops = {}
    for x in range(-75, 76):
        for z in range(-75, 76):
            d = math.hypot(x, z)
            th = math.atan2(z, x)
            R = radius(th)
            if d > R:
                continue
            top = surface(x, z)
            if d > R - 2.5:
                top = min(top, GROUND)
            edge = d / R
            depth = 6 + 58 * (1 - edge) ** 0.75 * (0.6 + 0.55 * fbm(x, z, 10, 3))
            spike = fbm(x, z, 3, 9)
            if spike > 0.66:
                depth += 14 * (spike - 0.66) / 0.34 * (1 - edge * 0.6)   # puntas colgantes
            bottom = int(GROUND - depth)
            tops[(x, z)] = top
            for y in range(bottom, top + 1):
                below = top - y
                if below == 0:
                    b = "grass_block"
                elif below <= 3:
                    b = "coarse_dirt" if noise2(x + y, z, 3, 21) > 0.75 else "dirt"
                else:
                    n = noise2(x * 1.3 + y * 0.7, z * 1.3 - y * 0.5, 5, 33)
                    if y < bottom + 3:
                        b = "deepslate" if n > 0.55 else "tuff"
                    elif n < 0.25:
                        b = "andesite"
                    elif n < 0.33:
                        b = "cobblestone"
                    elif n > 0.85:
                        b = "moss_block"
                    elif n > 0.7:
                        b = "tuff"
                    else:
                        b = "stone"
                W.set(x, y, z, b)
    # Acantilados de las colinas: roca donde la pendiente es fuerte.
    for (x, z), top in tops.items():
        nbr = [tops.get((x + dx, z + dz), GROUND - 30) for dx, dz in FACE.values()]
        drop = top - min(nbr)
        if drop >= 2 and top > GROUND:
            for y in range(top - drop + 1, top + 1):
                n = noise2(x + y * 2, z - y, 3, 41)
                W.set(x, y, z, "mossy_cobblestone" if n > 0.7 else ("andesite" if n > 0.4 else "stone"))
            if rnd.random() < 0.55:
                W.set(x, top, z, "grass_block")
    return tops


# ============================================================ piezas

def lantern_post(x, z, y=GROUND + 1, h=3):
    W.fill(x, y, z, x, y + h - 1, z, "spruce_fence")
    W.set(x, y + h, z, "lantern[hanging=false]")


def path(x1, z1, x2, z2, width=5):
    length = max(abs(x2 - x1), abs(z2 - z1))
    half = width // 2
    for i in range(length + 1):
        t = i / max(1, length)
        cx = round(x1 + (x2 - x1) * t)
        cz = round(z1 + (z2 - z1) * t)
        horizontal = abs(x2 - x1) > abs(z2 - z1)
        for o in range(-half - 1, half + 2):
            x, z = (cx, cz + o) if horizontal else (cx + o, cz)
            edge = abs(o) > half
            if edge:
                if rnd.random() < 0.5:
                    W.set(x, GROUND, z, pick([("gravel", 2), ("coarse_dirt", 3), ("packed_mud", 1)]))
            else:
                W.set(x, GROUND, z, pick([("dirt_path", 7), ("coarse_dirt", 1), ("packed_mud", 1), ("mud_bricks", 1)]))
            for y in range(GROUND + 1, GROUND + 6):
                W.set(x, y, z, "air")
        if i % 8 == 4:
            if horizontal:
                lantern_post(cx, cz - half - 2)
                lantern_post(cx, cz + half + 2)
            else:
                lantern_post(cx - half - 2, cz)
                lantern_post(cx + half + 2, cz)


def pane(axis):
    return "glass_pane[east=true,west=true]" if axis == "x" else "glass_pane[north=true,south=true]"


def gable_roof_x(x1, x2, z1, z2, y0, mat, full, trim):
    """Tejado a dos aguas con cumbrera a lo largo de X (aleros de 1 bloque)."""
    za, zb = z1 - 1, z2 + 1
    k = 0
    while za + k <= zb - k:
        y = y0 + k
        for x in range(x1 - 1, x2 + 2):
            m = trim if x in (x1 - 1, x2 + 1) else mat
            if za + k == zb - k:
                W.set(x, y, za + k, full if m == mat else trim + "_planks" if False else full)
            else:
                W.set(x, y, za + k, stairs(m, "south"))
                W.set(x, y, zb - k, stairs(m, "north"))
        # relleno del triángulo de los hastiales
        for z in range(za + k + 1, zb - k):
            for x in (x1, x2):
                W.set(x, y, z, "white_terracotta" if (z - za) % 4 else "stripped_spruce_log[axis=y]")
        k += 1
    return y0 + k


def gable_roof_z(x1, x2, z1, z2, y0, mat, full, trim):
    """Tejado a dos aguas con cumbrera a lo largo de Z."""
    xa, xb = x1 - 1, x2 + 1
    k = 0
    while xa + k <= xb - k:
        y = y0 + k
        for z in range(z1 - 1, z2 + 2):
            m = trim if z in (z1 - 1, z2 + 1) else mat
            if xa + k == xb - k:
                W.set(xa + k, y, z, full)
            else:
                W.set(xa + k, y, z, stairs(m, "east"))
                W.set(xb - k, y, z, stairs(m, "west"))
        for x in range(xa + k + 1, xb - k):
            for z in (z1, z2):
                W.set(x, y, z, "white_terracotta" if (x - xa) % 4 else "stripped_spruce_log[axis=y]")
        k += 1
    return y0 + k


def hip_roof(x1, x2, z1, z2, y0, mat, full, cap):
    k = 0
    while x1 - 1 + k <= x2 + 1 - k and z1 - 1 + k <= z2 + 1 - k:
        y = y0 + k
        xa, xb, za, zb = x1 - 1 + k, x2 + 1 - k, z1 - 1 + k, z2 + 1 - k
        if xa == xb or za == zb:
            W.fill(xa, y, za, xb, y, zb, full)
            break
        for x in range(xa, xb + 1):
            W.set(x, y, za, stairs(mat, "south"))
            W.set(x, y, zb, stairs(mat, "north"))
        for z in range(za, zb + 1):
            W.set(xa, y, z, stairs(mat, "east"))
            W.set(xb, y, z, stairs(mat, "west"))
        for (cx, cz) in ((xa, za), (xa, zb), (xb, za), (xb, zb)):
            W.set(cx, y, cz, full)
        k += 1
    W.set((x1 + x2) // 2, y0 + k, (z1 + z2) // 2, cap)


def timber_walls(x1, x2, z1, z2, y1, y2, door=None, plaster="white_terracotta"):
    """Muros con entramado de madera y ventanas. door = (lado, centro, ancho, alto)."""
    for y in range(y1, y2 + 1):
        for x in range(x1, x2 + 1):
            for z in range(z1, z2 + 1):
                if x not in (x1, x2) and z not in (z1, z2):
                    continue
                along_x = z in (z1, z2)
                pos = (x - x1) if along_x else (z - z1)
                corner = x in (x1, x2) and z in (z1, z2)
                post = corner or pos % 5 == 0
                if y in (y1, y2) and not post:
                    W.set(x, y, z, f"stripped_spruce_log[axis={'x' if along_x else 'z'}]")
                elif post:
                    W.set(x, y, z, "stripped_spruce_log[axis=y]")
                else:
                    bay = pos % 5
                    win = bay in (2, 3) and y1 + 2 <= y <= y1 + 3
                    W.set(x, y, z, pane("x" if along_x else "z") if win else plaster)
    if door:
        side, c, w, h = door
        for y in range(y1, y1 + h):
            for o in range(-(w // 2), w // 2 + 1):
                if side == "south":
                    W.set(c + o, y, z2, "air")
                elif side == "north":
                    W.set(c + o, y, z1, "air")
                elif side == "east":
                    W.set(x2, y, c + o, "air")
                else:
                    W.set(x1, y, c + o, "air")


# ============================================================ edificios

def main_hall():
    x1, x2, z1, z2 = -15, 15, -54, -36
    FLAT.append((x1 - 4, z1 - 4, x2 + 4, z2 + 8))
    for x in range(x1 - 3, x2 + 4):
        for z in range(z1 - 3, z2 + 9):
            W.set(x, GROUND, z, "grass_block")
            for y in range(GROUND + 1, GROUND + 30):
                W.set(x, y, z, "air")
    # base de piedra
    for x in range(x1 - 1, x2 + 2):
        for z in range(z1 - 1, z2 + 2):
            W.set(x, GROUND, z, pick([("stone_bricks", 6), ("mossy_stone_bricks", 2), ("cracked_stone_bricks", 1)]))
            W.set(x, GROUND + 1, z, pick([("stone_bricks", 6), ("mossy_stone_bricks", 2)]))
    W.fill(x1 + 1, GROUND + 1, z1 + 1, x2 - 1, GROUND + 1, z2 - 1, "spruce_planks")
    # muros
    timber_walls(x1, x2, z1, z2, GROUND + 2, GROUND + 8, door=("south", 0, 5, 5))
    for x in range(x1, x2 + 1):
        for z in (z1, z2):
            if W.get(x, GROUND + 2, z) != "minecraft:air":
                W.set(x, GROUND + 2, z, pick([("stone_bricks", 3), ("mossy_stone_bricks", 1)]))
    # escalones de entrada
    for o in range(-3, 4):
        W.set(o, GROUND + 1, z2 + 1, stairs("stone_brick", "north"))
    # marco de la puerta
    for y in range(GROUND + 2, GROUND + 7):
        W.set(-3, y, z2, "chiseled_stone_bricks" if y == GROUND + 6 else "stone_bricks")
        W.set(3, y, z2, "chiseled_stone_bricks" if y == GROUND + 6 else "stone_bricks")
    for o in range(-2, 3):
        W.set(o, GROUND + 7, z2, stairs("stone_brick", "south", "top"))
    # interior: alfombra, faroles y mesas
    W.fill(-2, GROUND + 2, z1 + 2, 2, GROUND + 2, z2 - 1, "red_carpet")
    for z in range(z1 + 3, z2 - 1, 4):
        for x in (x1 + 2, x2 - 2):
            W.set(x, GROUND + 8, z, "lantern[hanging=true]")
            W.set(x, GROUND + 2, z, "barrel[facing=up]")
    W.fill(-4, GROUND + 2, z1 + 1, 4, GROUND + 4, z1 + 1, "bookshelf")
    # tejado principal y tejado del porche
    gable_roof_x(x1, x2, z1, z2, GROUND + 9, "dark_oak", "dark_oak_planks", "spruce")
    px1, px2 = -5, 5
    for (px, pz) in ((px1, z2 + 4), (px2, z2 + 4)):
        W.fill(px, GROUND + 1, pz, px, GROUND + 7, pz, "stripped_spruce_log[axis=y]")
    W.fill(px1, GROUND + 1, z2 + 1, px2, GROUND + 1, z2 + 4, "stone_bricks")
    for o in range(px1, px2 + 1):
        W.set(o, GROUND + 1, z2 + 5, stairs("stone_brick", "north"))
    gable_roof_z(px1, px2, z2 - 2, z2 + 4, GROUND + 8, "dark_oak", "dark_oak_planks", "spruce")
    W.set(px1, GROUND + 7, z2 + 4, "lantern[hanging=false]")
    W.set(0, GROUND + 7, z2 + 3, "lantern[hanging=true]")
    W.set(0, GROUND + 8, z2 + 3, "iron_chain[axis=y]")
    # chimenea
    W.fill(9, GROUND + 9, z1 + 3, 10, GROUND + 22, z1 + 4, "bricks")
    W.set(9, GROUND + 23, z1 + 3, "campfire[lit=true]")
    # torre redonda junto al salón
    tower(-21, -50, 4, GROUND + 26)
    # macetas y flores al frente
    for x in range(x1, x2 + 1, 3):
        if abs(x) > 5:
            W.set(x, GROUND + 2, z2 + 1, "spruce_trapdoor[facing=south,half=top,open=false]")
            W.set(x, GROUND + 1, z2 + 1, "moss_block")
            W.set(x, GROUND + 2, z2 + 1, pick([("red_tulip", 1), ("poppy", 1), ("azure_bluet", 1), ("allium", 1)]))
    return (0.5, GROUND + 1, z2 + 6.5)


def tower(cx, cz, r, top):
    FLAT.append((cx - r - 1, cz - r - 1, cx + r + 1, cz + r + 1))
    for y in range(GROUND - 2, top + 1):
        for x in range(cx - r, cx + r + 1):
            for z in range(cz - r, cz + r + 1):
                d = math.hypot(x - cx, z - cz)
                if d <= r + 0.3:
                    ring = d > r - 1.0
                    if ring:
                        win = (y - GROUND) % 7 == 4 and (abs(x - cx) < 1 or abs(z - cz) < 1)
                        W.set(x, y, z, "air" if win else pick([("stone_bricks", 5), ("mossy_stone_bricks", 2), ("andesite", 1)]))
                    else:
                        W.set(x, y, z, "air")
    # techo cónico
    for k in range(0, r + 6):
        rr = r + 1.2 - k * 0.75
        if rr < 0.3:
            W.set(cx, top + 1 + k, cz, "lightning_rod")
            break
        for x in range(cx - r - 2, cx + r + 3):
            for z in range(cz - r - 2, cz + r + 3):
                d = math.hypot(x - cx, z - cz)
                if rr - 1 < d <= rr:
                    W.set(x, top + 1 + k, z, "purpur_block" if k % 2 == 0 else "purple_terracotta")
    W.set(cx, top - 1, cz, "lantern[hanging=true]")


def pavilion(cx, cz, facing, floor, pillar, roof, roof_full, cap):
    x1, x2, z1, z2 = cx - 6, cx + 6, cz - 6, cz + 6
    FLAT.append((x1 - 3, z1 - 3, x2 + 3, z2 + 3))
    for x in range(x1 - 2, x2 + 3):
        for z in range(z1 - 2, z2 + 3):
            W.set(x, GROUND, z, "grass_block")
            for y in range(GROUND + 1, GROUND + 25):
                W.set(x, y, z, "air")
    W.fill(x1, GROUND, z1, x2, GROUND + 1, z2, floor[0])
    for x in range(x1 + 1, x2):
        for z in range(z1 + 1, z2):
            if (x + z) % 2 == 0:
                W.set(x, GROUND + 1, z, floor[1])
    # escalones hacia la plaza
    dx, dz = FACE[facing]
    for o in range(-2, 3):
        if dx:
            W.set(cx + dx * 7, GROUND + 1, cz + o, stairs(floor[2], OPP[facing]))
        else:
            W.set(cx + o, GROUND + 1, cz + dz * 7, stairs(floor[2], OPP[facing]))
    for (px, pz) in ((x1, z1), (x1, z2), (x2, z1), (x2, z2), (cx, z1), (cx, z2), (x1, cz), (x2, cz)):
        if (px - cx) * dx + (pz - cz) * dz == 6 and (px == cx or pz == cz):
            continue  # entrada abierta
        W.fill(px, GROUND + 2, pz, px, GROUND + 6, pz, pillar)
    hip_roof(x1, x2, z1, z2, GROUND + 7, roof, roof_full, cap)
    for (px, pz) in ((x1 + 2, z1 + 2), (x2 - 2, z1 + 2), (x1 + 2, z2 - 2), (x2 - 2, z2 - 2)):
        W.set(px, GROUND + 8, pz, "lantern[hanging=true]")


def survival_pavilion():
    cx, cz = 40, 0
    pavilion(cx, cz, "west", ("mossy_stone_bricks", "stone_bricks", "stone_brick"),
             "stripped_oak_log[axis=y]", "spruce", "spruce_planks", "oak_leaves[persistent=true]")
    # pequeño huerto y mesa de trabajo detrás del NPC
    W.fill(cx + 2, GROUND + 1, cz - 3, cx + 4, GROUND + 1, cz - 1, "farmland[moisture=7]")
    W.fill(cx + 2, GROUND + 2, cz - 3, cx + 4, GROUND + 2, cz - 1, "wheat[age=7]")
    W.set(cx + 3, GROUND + 2, cz + 2, "crafting_table")
    W.set(cx + 4, GROUND + 2, cz + 2, "furnace[facing=west,lit=true]")
    W.set(cx + 4, GROUND + 2, cz + 3, "barrel[facing=up]")
    W.set(cx + 3, GROUND + 2, cz + 3, "hay_block[axis=y]")
    W.set(cx + 2, GROUND + 2, cz + 3, "composter")
    return (cx + 0.5, GROUND + 2, cz + 0.5, 90)


def skywars_pavilion():
    cx, cz = -40, 0
    pavilion(cx, cz, "east", ("smooth_quartz", "quartz_bricks", "quartz"),
             "quartz_pillar[axis=y]", "waxed_oxidized_cut_copper", "waxed_oxidized_cut_copper", "sea_lantern")
    # islas en miniatura flotando dentro y alrededor
    for (ix, iy, iz, r) in ((cx - 3, GROUND + 3, cz - 3, 1), (cx - 3, GROUND + 4, cz + 3, 1)):
        mini_island(ix, iy, iz, r, deco=False)
        W.set(ix, iy + 1, iz, "chest[facing=east]")
    W.set(cx - 4, GROUND + 2, cz, "end_rod[facing=up]")
    return (cx + 0.5, GROUND + 2, cz + 0.5, -90)


def mini_island(cx, cy, cz, r, deco=True):
    for x in range(cx - r - 1, cx + r + 2):
        for z in range(cz - r - 1, cz + r + 2):
            d = math.hypot(x - cx, z - cz)
            if d > r + 0.4:
                continue
            depth = max(1, int((r + 1 - d) * 1.6 + noise2(x, z, 2, 7) * 2))
            for y in range(cy - depth, cy + 1):
                W.set(x, y, z, "grass_block" if y == cy else ("dirt" if y >= cy - 1 else "stone"))
    if deco and r >= 4:
        apple_tree(cx, cy + 1, cz, small=True)
        for _ in range(r * 2):
            x, z = cx + rnd.randint(-r + 1, r - 1), cz + rnd.randint(-r + 1, r - 1)
            if W.get(x, cy, z) == "minecraft:grass_block" and W.is_air(x, cy + 1, z):
                W.set(x, cy + 1, z, pick([("short_grass", 5), ("fern", 2), ("dandelion", 1), ("poppy", 1)]))


# ============================================================ plaza

def plaza():
    for x in range(-18, 19):
        for z in range(-18, 19):
            d = math.hypot(x, z)
            if d > 17.5:
                continue
            ang = (math.degrees(math.atan2(z, x)) + 360) % 360
            if d > 15.5:
                b = pick([("stone_bricks", 4), ("mossy_stone_bricks", 2), ("cracked_stone_bricks", 1)])
            elif d > 13.5:
                b = pick([("smooth_sandstone", 5), ("cut_sandstone", 2), ("white_terracotta", 1)])   # Cream Nostalgia
            else:
                b = "grass_block"
            W.set(x, GROUND, z, b)
            for y in range(GROUND + 1, GROUND + 12):
                W.set(x, y, z, "air")
    playground()
    # faroles alrededor
    for k in range(8):
        a = math.radians(22.5 + 45 * k)
        lantern_post(round(15 * math.cos(a)), round(15 * math.sin(a)), h=3)
    # jardineras con flores y girasoles (el sol nostálgico)
    for (x, z) in ((12, 9), (-12, 9), (12, -9), (-12, -9)):
        W.fill(x - 1, GROUND, z - 1, x + 1, GROUND, z + 1, "moss_block")
        W.set(x, GROUND + 1, z, "flowering_azalea")
        for (ox, oz) in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            W.set(x + ox, GROUND + 1, z + oz, pick([("red_tulip", 1), ("pink_tulip", 1), ("cornflower", 1), ("oxeye_daisy", 1)]))


def fountain():
    for x in range(-6, 7):
        for z in range(-6, 7):
            d = math.hypot(x, z)
            if d <= 4.6:
                W.set(x, GROUND - 1, z, "sea_lantern" if (x * 3 + z) % 5 == 0 else "sand")
                W.set(x, GROUND, z, "water")
            elif d <= 5.7:
                W.set(x, GROUND, z, "chiseled_stone_bricks" if (x + z) % 3 == 0 else "stone_bricks")
                W.set(x, GROUND + 1, z, "smooth_stone_slab[type=bottom]")
    W.fill(0, GROUND, 0, 0, GROUND + 4, 0, "quartz_pillar[axis=y]")
    W.fill(-1, GROUND + 5, -1, 1, GROUND + 5, 1, "smooth_quartz")
    W.set(0, GROUND + 6, 0, "water")
    for (ox, oz) in ((2, 0), (-2, 0), (0, 2), (0, -2)):
        for y in range(GROUND + 1, GROUND + 6):
            W.set(ox, y, oz, "water[level=8]")
    for (ox, oz) in ((1, 1), (1, -1), (-1, 1), (-1, -1)):
        W.set(ox, GROUND + 6, oz, "lantern[hanging=false]")


def market_stall(cx, cz, facing, cloth):
    dx, dz = FACE[facing]
    # puesto de 5 x 3 orientado hacia la plaza
    cells = []
    for a in range(-2, 3):
        for b in range(0, 3):
            x = cx + (a if dz else -b * dx)
            z = cz + (a if dx else -b * dz)
            cells.append((x, z, a, b))
    for (x, z, a, b) in cells:
        W.set(x, GROUND, z, "spruce_planks")
        for y in range(GROUND + 1, GROUND + 6):
            W.set(x, y, z, "air")
        if b == 0:
            W.set(x, GROUND + 1, z, "barrel[facing=up]" if a in (-2, 2) else "spruce_slab[type=top]")
            if a in (-1, 0, 1):
                W.set(x, GROUND + 2, z, pick([("melon", 1), ("pumpkin", 1), ("hay_block[axis=y]", 1), ("cake", 1), ("flower_pot", 1)]))
        if a in (-2, 2) and b in (0, 2):
            W.fill(x, GROUND + 1 + (1 if b == 0 else 0), z, x, GROUND + 3, z, "spruce_fence")
        y = GROUND + 4 + (1 if b == 2 else 0)
        W.set(x, y, z, cloth if a % 2 == 0 else "white_wool")
    front = [(x, z) for (x, z, a, b) in cells if b == 0]
    for (x, z) in front:
        W.set(x + dx, GROUND + 4, z + dz, (cloth if (x + z) % 2 == 0 else "white_wool").replace("wool", "carpet"), only_air=True)


def cottage(cx, cz, facing, roof):
    """Casita de entramado con tejado a dos aguas, abierta hacia el camino."""
    along_x = facing in ("north", "south")
    hw, hd = (4, 3) if along_x else (3, 4)
    x1, x2, z1, z2 = cx - hw, cx + hw, cz - hd, cz + hd
    for x in range(x1 - 1, x2 + 2):
        for z in range(z1 - 1, z2 + 2):
            W.set(x, GROUND, z, pick([("stone_bricks", 3), ("mossy_stone_bricks", 1)]))
            for y in range(GROUND + 1, GROUND + 16):
                W.set(x, y, z, "air")
    W.fill(x1, GROUND + 1, z1, x2, GROUND + 1, z2, "cobblestone")
    W.fill(x1 + 1, GROUND + 1, z1 + 1, x2 - 1, GROUND + 1, z2 - 1, "spruce_planks")
    c = cx if along_x else cz
    timber_walls(x1, x2, z1, z2, GROUND + 2, GROUND + 6, door=(facing, c, 1, 3))
    if along_x:
        gable_roof_x(x1, x2, z1, z2, GROUND + 7, roof, full_of(roof), "spruce")
    else:
        gable_roof_z(x1, x2, z1, z2, GROUND + 7, roof, full_of(roof), "spruce")
    dx, dz = FACE[facing]
    door_x = cx + dx * (hw + 1) if not along_x else cx
    door_z = cz + dz * (hd + 1) if along_x else cz
    W.set(door_x, GROUND + 1, door_z, stairs("cobblestone", OPP[facing]))
    W.set(door_x + (1 if along_x else 0), GROUND + 4, door_z + (0 if along_x else 1), "lantern[hanging=false]", only_air=True)
    W.set(x1 + 1, GROUND + 2, z1 + 1, "barrel[facing=up]")
    W.set(x2 - 1, GROUND + 2, z2 - 1, "crafting_table")
    W.set(x2 - 1, GROUND + 6, z1 + 1, "lantern[hanging=true]")
    # chimenea
    W.fill(x2 - 1, GROUND + 7, z2 - 1, x2 - 1, GROUND + 13, z2 - 1, "bricks")


def rim_rocks(tops):
    """Rocas grandes en el borde de la isla, como las de las referencias."""
    for _ in range(26):
        a = rnd.uniform(0, math.tau)
        R = radius(a)
        d = R - rnd.uniform(1, 5)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        if any(x1 - 3 <= x <= x2 + 3 and z1 - 3 <= z <= z2 + 3 for (x1, z1, x2, z2) in FLAT):
            continue
        top = tops.get((x, z))
        if top:
            rock(x, top + 1, z, rnd.randint(2, 4))
            if rnd.random() < 0.4:
                rock(x + rnd.randint(-2, 2), top + 3, z + rnd.randint(-2, 2), rnd.randint(1, 2))


# ============================================================ vegetación

def palm(x, y, z, h):
    lean = rnd.choice(list(FACE.values()))
    bend = rnd.uniform(1.5, 3.2)
    cx, cz = x, z
    for i in range(h):
        t = i / h
        nx = x + round(lean[0] * bend * t * t)
        nz = z + round(lean[1] * bend * t * t)
        if (nx, nz) != (cx, cz):
            W.set(nx, y + i - 1, nz, "jungle_log[axis=y]")
        cx, cz = nx, nz
        W.set(cx, y + i, cz, "jungle_log[axis=y]")
    top = y + h
    W.set(cx, top, cz, leaves("jungle"))
    W.set(cx, top + 1, cz, leaves("jungle"))
    dirs = [(1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (1, -1), (-1, 1), (-1, -1)]
    for (ddx, ddz) in dirs:
        length = rnd.randint(4, 6) if 0 in (ddx, ddz) else rnd.randint(3, 4)
        for s in range(1, length + 1):
            dy = 0 if s <= 2 else (-1 if s <= 4 else -2)
            W.set(cx + ddx * s, top + dy, cz + ddz * s, leaves("jungle"))
            if s == 2 and 0 in (ddx, ddz):
                W.set(cx + ddx * s, top + 1, cz + ddz * s, leaves("jungle"))
    if rnd.random() < 0.6:
        for (ddx, ddz) in ((1, 0), (0, 1)):
            W.set(cx + ddx, top - 1, cz + ddz, "cocoa[age=2,facing=" + ("west" if ddx else "north") + "]", only_air=True)


def big_tree(x, y, z):
    h = rnd.randint(7, 10)
    for i in range(h):
        for (ox, oz) in ((0, 0), (1, 0), (0, 1), (1, 1)):
            W.set(x + ox, y + i, z + oz, "oak_log[axis=y]")
    for (ox, oz) in ((-1, 0), (2, 1), (0, -1), (1, 2)):
        W.set(x + ox, y, z + oz, "oak_log[axis=y]")
    blobs = [(x + 0.5, y + h, z + 0.5, 5.0)]
    for _ in range(4):
        blobs.append((x + 0.5 + rnd.uniform(-4, 4), y + h - rnd.uniform(0, 3), z + 0.5 + rnd.uniform(-4, 4), rnd.uniform(3, 4.2)))
    for (bx, by, bz, r) in blobs:
        for xx in range(int(bx - r - 1), int(bx + r + 2)):
            for yy in range(int(by - r * 0.7 - 1), int(by + r * 0.8 + 2)):
                for zz in range(int(bz - r - 1), int(bz + r + 2)):
                    d = math.sqrt((xx + 0.5 - bx) ** 2 + ((yy + 0.5 - by) / 0.75) ** 2 + (zz + 0.5 - bz) ** 2)
                    if d <= r * (0.85 + 0.25 * noise2(xx * 3 + yy, zz * 3, 2, 13)):
                        b = pick([(leaves("oak"), 7), (leaves("azalea"), 2), (leaves("flowering_azalea"), 1)])
                        W.set(xx, yy, zz, b, only_air=True)


def canopy(cx, cy, cz, r, mix, apples=0.0):
    for xx in range(int(cx - r - 1), int(cx + r + 2)):
        for yy in range(int(cy - r * 0.8 - 1), int(cy + r * 0.9 + 2)):
            for zz in range(int(cz - r - 1), int(cz + r + 2)):
                d = math.sqrt((xx + 0.5 - cx) ** 2 + ((yy + 0.5 - cy) / 0.8) ** 2 + (zz + 0.5 - cz) ** 2)
                lim = r * (0.85 + 0.25 * noise2(xx * 3 + yy, zz * 3, 2, 13))
                if d <= lim:
                    outer = d > lim - 1.2
                    if apples and outer and rnd.random() < apples:
                        W.set(xx, yy, zz, "red_concrete", only_air=True)   # manzanas
                    else:
                        W.set(xx, yy, zz, pick(mix), only_air=True)


def apple_tree(x, y, z, small=False):
    """Manzano: tronco corto y torcido, copa redonda con manzanas rojas."""
    h = rnd.randint(3, 4) if small else rnd.randint(4, 6)
    cx, cz = x, z
    for i in range(h):
        W.set(cx, y + i, cz, "oak_log[axis=y]")
        if i == h - 2 and not small:
            dx, dz = rnd.choice(list(FACE.values()))
            W.set(cx + dx, y + i, cz + dz, f"oak_log[axis={'x' if dx else 'z'}]")
    r = 2.6 if small else rnd.uniform(3.4, 4.3)
    mix = [(leaves("oak"), 6), (leaves("azalea"), 2), (leaves("flowering_azalea"), 1)]
    canopy(cx + 0.5, y + h + 0.5, cz + 0.5, r, mix, apples=0.12)
    for _ in range(rnd.randint(0, 3)):
        ax, az = x + rnd.randint(-3, 3), z + rnd.randint(-3, 3)
        if W.is_air(ax, y, az) and not W.is_air(ax, y - 1, az):
            W.set(ax, y, az, "red_carpet")    # manzanas caídas


def birch(x, y, z):
    h = rnd.randint(6, 8)
    W.column(x, z, y, y + h - 1, "birch_log[axis=y]")
    canopy(x + 0.5, y + h, z + 0.5, rnd.uniform(2.4, 3.0), [(leaves("birch"), 5), (leaves("oak"), 1)])


def playground():
    """El parque de la portada: estructura de madera, tobogán amarillo, tobogán morado, columpios y arenero."""
    # arenero / suelo del parque
    for x in range(-11, 12):
        for z in range(-9, 10):
            if (x / 11.5) ** 2 + (z / 9.5) ** 2 <= 1:
                W.set(x, GROUND, z, "sand" if noise2(x, z, 3, 51) > 0.25 else "suspicious_sand" if False else "sand")
    # torre central de madera (Wood Deep) con plataforma a 4 bloques
    P = GROUND + 4
    for (px, pz) in ((-3, -3), (3, -3), (-3, 3), (3, 3)):
        W.fill(px, GROUND + 1, pz, px, P + 4, pz, "stripped_dark_oak_log[axis=y]")
    W.fill(-3, P, -3, 3, P, 3, "dark_oak_planks")
    # barandas
    for x in range(-3, 4):
        for z in (-3, 3):
            if abs(x) < 3:
                W.set(x, P + 1, z, "dark_oak_fence[east=true,west=true]")
    for z in range(-2, 3):
        for x in (-3, 3):
            W.set(x, P + 1, z, "dark_oak_fence[north=true,south=true]")
    # techo de cuatro aguas de madera clara con remate amarillo (Yellow Slide)
    hip_roof(-2, 2, -2, 2, P + 5, "spruce", "spruce_planks", "yellow_concrete")
    W.set(0, P + 4, 0, "lantern[hanging=true]")
    # escalera de mano por el sur (lado del spawn)
    W.set(0, P, 3, "air")
    W.set(0, P + 1, 3, "air")
    for y in range(GROUND + 1, P + 1):
        W.set(0, y, 4, "ladder[facing=south]")
    W.set(0, GROUND, 4, "dark_oak_planks")
    W.fill(0, GROUND + 1, 3, 0, P, 3, "dark_oak_planks")
    # tobogán amarillo hacia el este (bajada de 4 en 4 bloques + salida plana)
    W.set(3, P + 1, 0, "air")
    for i in range(5):
        y = P - i
        for zz in (-1, 0, 1):
            W.set(4 + i, y, zz, "yellow_concrete" if zz == 0 else "yellow_terracotta")
        W.set(4 + i, y + 1, -1, "yellow_concrete")
        W.set(4 + i, y + 1, 1, "yellow_concrete")
        if i < 4:
            W.fill(4 + i, GROUND + 1, 1, 4 + i, y - 1, 1, "air")
    W.set(9, GROUND + 1, 0, "yellow_concrete")
    # tobogán morado hacia el oeste (en espiral simple)
    W.set(-3, P + 1, 0, "air")
    path_pts = [(-4, 0), (-5, 0), (-6, -1), (-6, -2), (-5, -3), (-4, -4)]
    for i, (sx, sz) in enumerate(path_pts):
        y = P - min(i, 4)
        W.set(sx, y, sz, "purple_concrete")
        for (ox, oz) in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            if (sx + ox, sz + oz) not in path_pts and not (abs(sx + ox) <= 3 and abs(sz + oz) <= 3):
                W.set(sx + ox, y + 1, sz + oz, "purple_terracotta", only_air=True)
    # columpios al noreste: marco de madera, cadenas y asientos
    sx, sz = 6, -8
    W.fill(sx - 3, GROUND + 1, sz, sx - 3, GROUND + 5, sz, "stripped_dark_oak_log[axis=y]")
    W.fill(sx + 3, GROUND + 1, sz, sx + 3, GROUND + 5, sz, "stripped_dark_oak_log[axis=y]")
    W.fill(sx - 3, GROUND + 6, sz, sx + 3, GROUND + 6, sz, "stripped_dark_oak_log[axis=x]")
    for seat in (sx - 1, sx + 1):
        W.fill(seat, GROUND + 3, sz, seat, GROUND + 5, sz, "iron_chain[axis=y]")
        W.set(seat, GROUND + 2, sz, "purple_wool" if seat < sx else "yellow_wool")
    # sube y baja (balancín) al suroeste
    W.fill(-8, GROUND + 1, 6, -4, GROUND + 1, 6, "dark_oak_slab[type=bottom]")
    W.set(-6, GROUND + 1, 6, "dark_oak_fence")
    W.set(-8, GROUND + 2, 6, "yellow_carpet")
    W.set(-4, GROUND + 2, 6, "purple_carpet")
    # banquitos alrededor del arenero
    for (bx, bz, f) in ((-10, -2, "west"), (-10, 2, "west"), (10, -4, "east"), (10, 4, "east")):
        W.set(bx, GROUND + 1, bz, stairs("dark_oak", f))


FONT = {
    "B": ["1110", "1001", "1001", "1110", "1001", "1001", "1110"],
    "O": ["0110", "1001", "1001", "1001", "1001", "1001", "0110"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
    "A": ["0110", "1001", "1001", "1111", "1001", "1001", "1001"],
    "N": ["1001", "1101", "1101", "1011", "1011", "1001", "1001"],
    "I": ["111", "010", "010", "010", "010", "010", "111"],
    "C": ["0111", "1000", "1000", "1000", "1000", "1000", "0111"],
}


def sign(text, cz, base_y, colors, scale=2):
    """Letras gigantes de bloques (como un cartel en la colina), vistas desde el spawn."""
    widths = [len(FONT[c][0]) for c in text]
    total = sum(w + 1 for w in widths) - 1
    x = -(total * scale) // 2
    for i, c in enumerate(text):
        rows = FONT[c]
        color = colors[i % len(colors)]
        for r, row in enumerate(rows):
            for col, bit in enumerate(row):
                if bit == "1":
                    for sx_ in range(scale):
                        for sy_ in range(scale):
                            W.set(x + col * scale + sx_, base_y + (6 - r) * scale + sy_, cz, color)
                            W.set(x + col * scale + sx_, base_y + (6 - r) * scale + sy_, cz - 1, "dark_oak_planks")
        # patas de madera hasta el suelo (solo si hay suelo debajo)
        for lx in (x + scale, x + (len(rows[0]) - 1) * scale):
            y = base_y - 1
            while y > GROUND - 5 and W.is_air(lx, y, cz - 1):
                y -= 1
            if y > GROUND - 5:
                W.fill(lx, y + 1, cz - 1, lx, base_y - 1, cz - 1, "dark_oak_fence")
        x += (len(rows[0]) + 1) * scale


def rock(x, y, z, r):
    for xx in range(x - r, x + r + 1):
        for yy in range(y - 1, y + r):
            for zz in range(z - r, z + r + 1):
                d = math.sqrt((xx - x) ** 2 + ((yy - y) * 1.3) ** 2 + (zz - z) ** 2)
                if d <= r * (0.8 + 0.4 * noise2(xx * 2, zz * 2 + yy, 2, 17)):
                    W.set(xx, yy, zz, pick([("stone", 4), ("andesite", 3), ("mossy_cobblestone", 2), ("cobblestone", 1)]))


def decorate(tops):
    for (x, z), top in tops.items():
        if W.get(x, top, z) != "minecraft:grass_block" or not W.is_air(x, top + 1, z):
            continue
        r = rnd.random()
        if r < 0.22:
            W.set(x, top + 1, z, "short_grass")
        elif r < 0.27:
            W.set(x, top + 1, z, "fern")
        elif r < 0.30:
            W.set(x, top + 1, z, pick([("poppy", 1), ("dandelion", 1), ("azure_bluet", 1), ("oxeye_daisy", 1),
                                       ("cornflower", 1), ("allium", 1), ("lily_of_the_valley", 1)]))
        elif r < 0.305:
            W.set(x, top + 1, z, "sunflower[half=lower]")
            W.set(x, top + 2, z, "sunflower[half=upper]")
        elif r < 0.31:
            W.set(x, top + 1, z, "tall_grass[half=lower]")
            W.set(x, top + 2, z, "tall_grass[half=upper]")
        elif r < 0.315:
            W.set(x, top + 1, z, leaves("azalea"))


def hanging_vines(tops):
    for (x, z), top in tops.items():
        for name, (dx, dz) in FACE.items():
            nx, nz = x + dx, z + dz
            if (nx, nz) in tops or rnd.random() > 0.3:
                continue
            # la enredadera cuelga en el aire y se apoya en el bloque de la isla (dirección opuesta)
            length = rnd.randint(2, 7)
            for i in range(length):
                y = top - 1 - i
                if not W.is_air(nx, y, nz) or W.is_air(x, y, z):
                    break
                W.set(nx, y, nz, f"vine[{OPP[name]}=true]")


def waterfall(theta, tops):
    R = radius(theta)
    best = None
    for dist in range(int(R) - 8, int(R) + 4):
        x, z = round(dist * math.cos(theta)), round(dist * math.sin(theta))
        if (x, z) in tops:
            best = (x, z, dist)
    if not best:
        return
    ex, ez, ed = best
    # estanque
    px, pz = round((ed - 6) * math.cos(theta)), round((ed - 6) * math.sin(theta))
    for x in range(px - 3, px + 4):
        for z in range(pz - 3, pz + 4):
            if math.hypot(x - px, z - pz) <= 2.8 and (x, z) in tops:
                W.set(x, tops[(x, z)], z, "water")
                W.set(x, tops[(x, z)] - 1, z, "clay")
    # arroyo hasta el borde
    steps = 12
    for i in range(steps + 1):
        t = i / steps
        x = round(px + (ex - px) * t)
        z = round(pz + (ez - pz) * t)
        if (x, z) in tops:
            W.set(x, tops[(x, z)], z, "water")
            W.set(x, tops[(x, z)] - 1, z, "gravel")
    # caída al vacío
    ox, oz = round((ed + 1) * math.cos(theta)), round((ed + 1) * math.sin(theta))
    for y in range(GROUND - 62, GROUND + 1):
        if W.is_air(ox, y, oz):
            W.set(ox, y, oz, "water[level=8]")


# ============================================================ parkour

def parkour():
    th = math.pi / 2  # sur
    R = radius(th)
    sz = int(R) - 3
    sx = 0
    # plataforma de salida
    W.fill(sx - 2, GROUND, sz - 2, sx + 2, GROUND, sz + 2, "polished_andesite")
    W.fill(sx - 2, GROUND + 1, sz - 2, sx + 2, GROUND + 4, sz + 2, "air")
    W.set(sx, GROUND + 1, sz, "heavy_weighted_pressure_plate")
    for (ox, oz) in ((-2, -2), (2, -2)):
        lantern_post(sx + ox, sz + oz, h=2)
    start = [sx, GROUND + 1, sz, 0]
    colors = ["yellow_concrete", "purple_concrete", "light_blue_concrete", "green_concrete", "white_concrete"]
    segments = [
        [(0, 0, 3), (0, 1, 3), (1, 0, 3), (0, 1, 3), (-1, 0, 3)],
        [(3, 0, 1), (3, 1, 0), (3, 0, -1), (2, 1, 2), (3, 0, 0)],
        [(2, 1, -2), (0, 0, -3), (-1, 1, -3), (1, 0, -3), (2, 1, -2), (3, 0, 0)],
        [(3, 1, 1), (2, 0, 3), (0, 1, 3), (-2, 0, 2)],
    ]
    x, y, z = sx, GROUND, sz + 2
    checkpoints = []
    end = None
    ci = 0
    for si, seg in enumerate(segments):
        for (dx, dy, dz) in seg:
            x, y, z = x + dx, y + dy, z + dz
            W.set(x, y, z, colors[ci % len(colors)])
            ci += 1
        # plataforma de checkpoint (o meta)
        x, z = x + (3 if si % 2 else 0), z + (0 if si % 2 else 3)
        last = si == len(segments) - 1
        r = 2 if last else 1
        for xx in range(x - r, x + r + 1):
            for zz in range(z - r, z + r + 1):
                border = abs(xx - x) == r or abs(zz - z) == r
                W.set(xx, y, zz, ("gold_block" if border else "diamond_block") if last else
                      ("polished_andesite" if border else "smooth_stone"))
        W.set(x, y + 1, z, "heavy_weighted_pressure_plate")
        if last:
            for (ox, oz) in ((-2, -2), (2, -2), (-2, 2), (2, 2)):
                W.set(x + ox, y + 1, z + oz, "end_rod[facing=up]")
            end = [x, y + 1, z, 0]
        else:
            checkpoints.append([x, y + 1, z, 0])
            W.set(x + 1, y + 1, z + 1, "lantern[hanging=false]")
    return start, checkpoints, end, [sx + 4.5, GROUND + 4.3, sz + 0.5]


# ============================================================ todo junto

def main():
    # zonas planas antes de modelar el terreno
    FLAT.extend([(-3, -36, 3, -17), (17, -3, 34, 3), (-34, -3, -17, 3), (-3, 17, 3, 52)])
    main_hall_bounds = (-19, -58, 19, -28)
    FLAT.append(main_hall_bounds)
    FLAT.append((31, -9, 49, 9))
    FLAT.append((-49, -9, -31, 9))
    for (x1, z1) in ((19, 19), (-19, 19), (19, -19), (-19, -19)):
        FLAT.append((x1 - 4, z1 - 4, x1 + 4, z1 + 4))
    COTTAGES = [(-12, -27, "east", "purpur"), (12, -27, "west", "dark_oak"),
                (27, -11, "south", "acacia"), (27, 11, "north", "purpur"),
                (-27, -11, "south", "dark_oak"), (-27, 11, "north", "acacia")]
    for (cx, cz, f, _) in COTTAGES:
        FLAT.append((cx - 6, cz - 6, cx + 6, cz + 6))
    tops = build_island()
    plaza()
    path(0, -17, 0, -30)
    path(17, 0, 33, 0)
    path(-17, 0, -33, 0)
    path(0, 17, 0, int(radius(math.pi / 2)) - 6)
    spawn_front = main_hall()
    surv = survival_pavilion()
    sky = skywars_pavilion()
    for (cx, cz, f, roof) in COTTAGES:
        cottage(cx, cz, f, roof)
    market_stall(20, 20, "north", "yellow_wool")
    market_stall(-20, 20, "north", "purple_wool")
    market_stall(20, -20, "south", "lime_wool")
    market_stall(-20, -20, "south", "light_blue_wool")
    # launch pads hacia los pabellones
    for (x, z) in ((19, 0), (-19, 0)):
        W.set(x, GROUND, z, "slime_block")
        W.set(x, GROUND + 1, z, "light_weighted_pressure_plate")
    # vegetación
    for (hx, hz, r, ht) in HILLS:
        for _ in range(3):
            a = rnd.uniform(0, math.tau)
            d = rnd.uniform(0, r * 0.6)
            x, z = round(hx + d * math.cos(a)), round(hz + d * math.sin(a))
            top = tops.get((x, z))
            if top and W.get(x, top, z) == "minecraft:grass_block":
                apple_tree(x, top + 1, z)
    placed = 0
    attempts = 0
    TREES = []
    while placed < 30 and attempts < 3000:
        attempts += 1
        a = rnd.uniform(0, math.tau)
        d = rnd.uniform(30, radius(a) - 4)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        if flat_zone(x, z) or any(abs(x - fx) < 4 and abs(z - fz) < 4 for (fx, fz) in []):
            continue
        top = tops.get((x, z))
        if not top or W.get(x, top, z) != "minecraft:grass_block" or not W.is_air(x, top + 2, z):
            continue
        if any(x1 - 2 <= x <= x2 + 2 and z1 - 2 <= z <= z2 + 2 for (x1, z1, x2, z2) in FLAT):
            continue
        if any(abs(x - px) + abs(z - pz) < 7 for (px, pz) in TREES):
            continue
        TREES.append((x, z))
        r = rnd.random()
        if r < 0.5:
            apple_tree(x, top + 1, z)
        elif r < 0.75:
            big_tree(x, top + 1, z)
        else:
            birch(x, top + 1, z)
        placed += 1
    for _ in range(26):
        a = rnd.uniform(0, math.tau)
        d = rnd.uniform(20, radius(a) - 3)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        top = tops.get((x, z))
        if top and not any(x1 <= x <= x2 and z1 <= z <= z2 for (x1, z1, x2, z2) in FLAT):
            rock(x, top + 1, z, rnd.randint(1, 3))
    rim_rocks(tops)
    decorate(tops)
    hanging_vines(tops)
    waterfall(math.radians(-20), tops)
    waterfall(math.radians(200), tops)
    waterfall(math.radians(320), tops)
    for (ix, iy, iz, r) in ((64, 104, -42, 6), (-63, 96, -40, 5), (-62, 110, 38, 6), (66, 94, 30, 5)):
        mini_island(ix, iy, iz, r)
    sign("BOTANICA", -58, GROUND + 21,
         ["light_blue_concrete", "green_concrete", "yellow_concrete", "purple_concrete"])
    start, cps, end, board = parkour()
    W.markers = {
        "spawn": [0.5, GROUND + 1, 15.5, 180],
        "npcs": [
            {"mode": "survival", "pos": [surv[0], surv[1], surv[2], surv[3]]},
            {"mode": "skywars", "pos": [sky[0], sky[1], sky[2], sky[3]]},
        ],
        "parkour": {"start": start, "checkpoints": cps, "end": end, "leaderboard": board},
    }
    out = os.path.join(os.path.dirname(__file__), "..", "..", "plugins", "networklobby", "src", "main", "resources", "map")
    os.makedirs(out, exist_ok=True)
    path_out = os.path.join(out, "lobby.mcnmap")
    W.export(path_out)
    print("bloques:", W.count(), "paleta:", len(W.palette), "archivo:", os.path.getsize(path_out), "bytes")
    return W


if __name__ == "__main__":
    main()
