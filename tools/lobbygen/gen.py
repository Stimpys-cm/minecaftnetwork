"""
Lobby de Botánica Network (versión 2, nivel detalle).

Isla flotante con un parque infantil de madera en el centro (toboganes amarillo y morado), el gran manzano,
casas con entramado y voladizos, la Casa Botánica, la granja de Survival, el mirador de SkyWars, río, estanque,
cascadas, colinas con estratos y un parkour sobre el vacío. Todo texturizado con degradados de bloques.

python tools/lobbygen/gen.py   -> plugins/networklobby/src/main/resources/map/lobby.mcnmap
"""
import math
import os
import random
import sys

sys.path.insert(0, os.path.dirname(__file__))
from world import World, fbm, noise2, noise3, texture, hash3  # noqa: E402

SEED = 7
rnd = random.Random(SEED)
W = World(ox=-84, oy=24, oz=-84, sx=169, sy=120, sz=204)   # x -84..84, y 24..143, z -84..119
G = 100   # suelo; los jugadores pisan en y=101

FACE = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}
OPP = {"north": "south", "south": "north", "east": "west", "west": "east"}
LEFT = {"north": "west", "south": "east", "east": "north", "west": "south"}


def L(kind):
    return f"{kind}_leaves[persistent=true]"


def st(mat, facing, half="bottom", shape="straight"):
    return f"{mat}_stairs[facing={facing},half={half},shape={shape}]"


def slab(mat, t="bottom"):
    return f"{mat}_slab[type={t}]"


def pick(opts):
    r = rnd.random() * sum(w for _, w in opts)
    for b, w in opts:
        r -= w
        if r <= 0:
            return b
    return opts[-1][0]


# ------------------------------------------------------------------ paletas (degradados)
GRASS_TOP = ["grass_block"] * 9 + ["moss_block"]
CLIFF = ["stone", "andesite", "stone", "tuff", "andesite", "cobblestone", "stone", "mossy_cobblestone"]
DEEP = ["tuff", "deepslate", "cobbled_deepslate", "tuff", "deepslate", "dripstone_block"]
PATH_CENTER = ["dirt_path"] * 6 + ["coarse_dirt", "packed_mud", "rooted_dirt"]
PATH_EDGE = ["coarse_dirt", "gravel", "rooted_dirt", "moss_block", "packed_mud", "grass_block"]
STONE_BASE = ["stone_bricks", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "cobblestone",
              "mossy_cobblestone", "andesite"]
PLASTER = ["white_terracotta", "white_terracotta", "white_terracotta", "smooth_sandstone", "calcite"]
CREAM_PAVE = ["smooth_sandstone", "smooth_sandstone", "cut_sandstone", "sandstone", "birch_planks", "smooth_sandstone"]


# ================================================================== terreno

def radius(theta):
    return 57 + 5 * math.sin(3 * theta + 0.6) + 3 * math.sin(5 * theta + 2.1) + 2 * math.sin(8 * theta + 1.0)


HILLS = [(30, -46, 20, 22), (-34, -42, 17, 17), (0, -64, 15, 15), (48, 24, 11, 9), (-46, 30, 12, 11)]
FLAT = []          # rectángulos que quedan planos (x1, z1, x2, z2)
RIVER = []         # puntos (x, z) del río


def in_flat(x, z, m=0):
    if math.hypot(x, z) <= 19 + m:
        return True
    return any(x1 - m <= x <= x2 + m and z1 - m <= z <= z2 + m for (x1, z1, x2, z2) in FLAT)


def height(x, z):
    if in_flat(x, z):
        return G
    h = G
    for (hx, hz, r, ht) in HILLS:
        rr = r * (0.8 + 0.4 * noise2(x * 1.7, z * 1.7, 11, 5))
        dd = math.hypot(x - hx, z - hz) / rr
        if dd < 1:
            raw = ht * (1 - dd ** 1.8)
            step = 4 if ht > 12 else 3
            h = max(h, G + int(raw / step) * step + int(noise2(x, z, 3, 9) * 1.6))
    if h == G:
        d = math.hypot(x, z)
        if d > 22:
            h += int((fbm(x, z, 16, 13) - 0.4) * 3.2)
    # cerca de las zonas planas, suaviza
    if h > G and in_flat(x, z, 3):
        h = G + min(h - G, 1)
    return max(G - 1, h)


def build_terrain():
    tops = {}
    for x in range(-80, 81):
        for z in range(-80, 81):
            d = math.hypot(x, z)
            th = math.atan2(z, x)
            R = radius(th)
            if d > R:
                continue
            top = height(x, z)
            edge = d / R
            if edge > 0.94:
                top = min(top, G)
            depth = 8 + 62 * (1 - edge) ** 0.7 * (0.55 + 0.6 * fbm(x, z, 12, 3))
            sp = fbm(x, z, 3.5, 21)
            if sp > 0.62:
                depth += 22 * (sp - 0.62) / 0.38 * (1 - edge * 0.5)
            bottom = int(G - depth)
            tops[(x, z)] = top
            for y in range(bottom, top + 1):
                below = top - y
                if below == 0:
                    b = texture(x, y, z, GRASS_TOP, 5, 3, 0.05)
                elif below <= 2:
                    b = texture(x, y, z, ["dirt", "dirt", "coarse_dirt", "rooted_dirt"], 3, 4)
                elif y > G - 14:
                    b = texture(x, y // 2, z, CLIFF, 3.5, 5)
                elif y > bottom + 6:
                    band = int((y + noise2(x, z, 6, 2) * 4) / 3) % 4
                    b = texture(x, y, z, [CLIFF, CLIFF, ["andesite", "tuff", "stone"], ["stone", "calcite", "andesite"]][band], 3, 6)
                else:
                    b = texture(x, y, z, DEEP, 2.5, 7)
                W.set(x, y, z, b)
    # acantilados de colinas: roca y salientes
    for (x, z), top in tops.items():
        nb = [tops.get((x + dx, z + dz), G - 40) for dx, dz in FACE.values()]
        drop = top - min(nb)
        if drop >= 2 and top > G:
            for y in range(top - drop + 1, top + 1):
                W.set(x, y, z, texture(x, y, z, CLIFF + ["moss_block"], 2.5, 8))
            if hash3(x, top, z, 3) < 0.6:
                W.set(x, top, z, "grass_block")
    return tops


def river(tops, pts, width=2):
    """Río poco profundo con orillas de arcilla, grava y nenúfares."""
    for i in range(len(pts) - 1):
        (x1, z1), (x2, z2) = pts[i], pts[i + 1]
        n = int(max(abs(x2 - x1), abs(z2 - z1)) * 2) + 1
        for k in range(n + 1):
            t = k / n
            cx, cz = x1 + (x2 - x1) * t, z1 + (z2 - z1) * t
            w = width + noise2(cx, cz, 5, 31) * 1.2
            for x in range(int(cx - w - 2), int(cx + w + 3)):
                for z in range(int(cz - w - 2), int(cz + w + 3)):
                    if (x, z) not in tops:
                        continue
                    d = math.hypot(x - cx, z - cz)
                    top = tops[(x, z)]
                    if d <= w:
                        W.set(x, G - 2, z, texture(x, 0, z, ["gravel", "clay", "sand", "gravel"], 2, 41))
                        W.set(x, G - 1, z, "water")
                        W.set(x, G, z, "water")
                        for y in range(G + 1, top + 3):
                            W.set(x, y, z, "air")
                        tops[(x, z)] = G - 1
                        RIVER.append((x, z))
                    elif d <= w + 1.6 and top <= G + 1:
                        W.set(x, G, z, texture(x, 0, z, ["mud", "clay", "gravel", "moss_block", "grass_block"], 2, 43))
                        for y in range(G + 1, top + 2):
                            W.set(x, y, z, "air")
                        tops[(x, z)] = G
    for (x, z) in RIVER[::7]:
        if hash3(x, 1, z, 9) < 0.25 and W.get(x, G + 1, z) == "minecraft:air":
            W.set(x, G + 1, z, "lily_pad")


# ================================================================== caminos

def path(points, width=3.2, tops=None, lanterns=True):
    for i in range(len(points) - 1):
        (x1, z1), (x2, z2) = points[i], points[i + 1]
        n = int(max(abs(x2 - x1), abs(z2 - z1)) * 2) + 1
        for k in range(n + 1):
            t = k / n
            cx, cz = x1 + (x2 - x1) * t, z1 + (z2 - z1) * t
            w = width + noise2(cx, cz, 4, 61) * 0.8
            for x in range(int(cx - w - 1), int(cx + w + 2)):
                for z in range(int(cz - w - 1), int(cz + w + 2)):
                    d = math.hypot(x - cx, z - cz)
                    if d > w + 0.8:
                        continue
                    if W.get(x, G, z) in ("minecraft:water",):
                        continue
                    if d <= w - 1:
                        b = texture(x, 0, z, PATH_CENTER, 2, 62)
                    elif d <= w:
                        b = texture(x, 0, z, PATH_EDGE, 1.5, 63)
                    else:
                        if hash3(x, 0, z, 64) > 0.5:
                            continue
                        b = texture(x, 0, z, PATH_EDGE + ["grass_block"] * 2, 1.5, 65)
                    W.set(x, G, z, b)
                    for y in range(G + 1, G + 4):
                        if not W.get(x, y, z).endswith("_log[axis=y]"):
                            W.set(x, y, z, "air")
        if lanterns:
            seg = math.hypot(x2 - x1, z2 - z1)
            nx, nz = (z2 - z1) / max(seg, 1), -(x2 - x1) / max(seg, 1)
            for s in range(6, int(seg), 11):
                t = s / seg
                cx, cz = x1 + (x2 - x1) * t, z1 + (z2 - z1) * t
                side = 1 if (s // 11) % 2 == 0 else -1
                lamp_post(round(cx + nx * (width + 1.5) * side), round(cz + nz * (width + 1.5) * side))


def lamp_post(x, z):
    if W.get(x, G, z) == "minecraft:water":
        return
    W.set(x, G, z, "cobblestone")
    W.set(x, G + 1, z, "cobblestone_wall[up=true]")
    W.set(x, G + 2, z, "dark_oak_fence")
    W.set(x, G + 3, z, "dark_oak_fence")
    W.set(x, G + 4, z, "stripped_dark_oak_log[axis=y]")
    for (fx, fz), f in (((1, 0), "east"), ((-1, 0), "west")):
        W.set(x + fx, G + 4, z + fz, f"dark_oak_trapdoor[facing={f},half=top,open=false]")
    W.set(x, G + 3, z, "dark_oak_fence")
    W.set(x + 1, G + 3, z, "lantern[hanging=true]")


# ================================================================== árboles

def blob(cx, cy, cz, rx, ry, rz, mix, seed, apples=0.0, only_air=True):
    for x in range(int(cx - rx - 1), int(cx + rx + 2)):
        for y in range(int(cy - ry - 1), int(cy + ry + 2)):
            for z in range(int(cz - rz - 1), int(cz + rz + 2)):
                d = ((x + 0.5 - cx) / rx) ** 2 + ((y + 0.5 - cy) / ry) ** 2 + ((z + 0.5 - cz) / rz) ** 2
                lim = 0.75 + 0.45 * noise3(x, y, z, 2.2, seed)
                if d <= lim:
                    if apples and d > lim - 0.35 and hash3(x, y, z, seed + 5) < apples:
                        W.set(x, y, z, "red_concrete", only_air)
                    else:
                        W.set(x, y, z, texture(x, y, z, mix, 2.5, seed), only_air)


def log_line(x1, y1, z1, x2, y2, z2, wood):
    n = int(max(abs(x2 - x1), abs(y2 - y1), abs(z2 - z1))) + 1
    for k in range(n + 1):
        t = k / n
        x, y, z = x1 + (x2 - x1) * t, y1 + (y2 - y1) * t, z1 + (z2 - z1) * t
        dx, dy, dz = abs(x2 - x1), abs(y2 - y1), abs(z2 - z1)
        axis = "y" if dy >= max(dx, dz) else ("x" if dx >= dz else "z")
        W.set(round(x), round(y), round(z), f"{wood}[axis={axis}]")


def oak(x, y, z, size=1.0, apples=0.0, wood="oak_log", mix=None, seed=None):
    """Árbol con tronco grueso, raíces, ramas diagonales y varias copas."""
    seed = seed if seed is not None else rnd.randint(0, 9999)
    r = random.Random(seed)
    mix = mix or [L("oak"), L("oak"), L("oak"), L("dark_oak"), L("azalea"), L("oak"), L("flowering_azalea")]
    h = int((6 + r.randint(0, 3)) * size)
    thick = size >= 1.4
    for i in range(h):
        W.set(x, y + i, z, f"{wood}[axis=y]")
        if thick and i < h - 2:
            for (ox, oz) in ((1, 0), (0, 1), (1, 1)):
                W.set(x + ox, y + i, z + oz, f"{wood}[axis=y]")
    # raíces
    for (dx, dz) in FACE.values():
        if r.random() < 0.8:
            ln = r.randint(1, 2 + int(size))
            for k in range(1, ln + 1):
                W.set(x + dx * k + (1 if thick and dx > 0 else 0), y - (1 if k > 1 else 0), z + dz * k + (1 if thick and dz > 0 else 0),
                      f"{wood}[axis={'x' if dx else 'z'}]")
    crowns = [(x + 0.5 + (0.5 if thick else 0), y + h + 0.5, z + 0.5 + (0.5 if thick else 0), 3.6 * size, 2.6 * size)]
    nb = r.randint(3, 5)
    for b in range(nb):
        a = b / nb * math.tau + r.uniform(-0.4, 0.4)
        ln = r.uniform(2.5, 4.5) * size
        by = y + int(h * r.uniform(0.5, 0.85))
        ex, ez = x + math.cos(a) * ln, z + math.sin(a) * ln
        ey = by + ln * 0.6
        log_line(x, by, z, ex, ey, ez, wood)
        crowns.append((ex + 0.5, ey + 1.0, ez + 0.5, r.uniform(2.4, 3.2) * size, r.uniform(1.8, 2.4) * size))
    for (cx, cy, cz, rr, ry) in crowns:
        blob(cx, cy, cz, rr, ry, rr, mix, seed, apples)
    # hojarasca y manzanas caídas
    for _ in range(int(14 * size)):
        lx, lz = x + r.randint(-5, 5), z + r.randint(-5, 5)
        if W.is_air(lx, y, lz) and W.get(lx, y - 1, lz).endswith("grass_block"):
            if apples and r.random() < 0.25:
                W.set(lx, y, lz, "red_carpet")
            else:
                W.set(lx, y, lz, f"leaf_litter[segment_amount={r.randint(1, 4)},facing={r.choice(list(FACE))}]")


def apple_tree(x, y, z, size=1.0):
    oak(x, y, z, size, apples=0.16, mix=[L("oak"), L("oak"), L("azalea"), L("oak"), L("flowering_azalea")])


def birch(x, y, z):
    h = rnd.randint(7, 10)
    W.column(x, z, y, y + h - 1, "birch_log[axis=y]")
    s = rnd.randint(0, 999)
    blob(x + 0.5, y + h - 1, z + 0.5, 2.4, 3.2, 2.4, [L("birch"), L("birch"), L("oak")], s)
    if rnd.random() < 0.6:
        d = rnd.choice(list(FACE.values()))
        log_line(x, y + h // 2, z, x + d[0] * 2, y + h // 2 + 2, z + d[1] * 2, "birch_log")
        blob(x + d[0] * 2 + 0.5, y + h // 2 + 3, z + d[1] * 2 + 0.5, 1.6, 1.4, 1.6, [L("birch")], s + 1)


def bush(x, y, z, r=1.4, mix=None):
    mix = mix or [L("oak"), L("azalea"), L("flowering_azalea"), L("dark_oak")]
    blob(x + 0.5, y + 0.3, z + 0.5, r, r * 0.8, r, mix, rnd.randint(0, 9999))


# ================================================================== edificios

def clear(x1, z1, x2, z2, y2=G + 30, ground=None):
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if ground:
                W.set(x, G, z, ground(x, z) if callable(ground) else ground)
            for y in range(G + 1, y2):
                W.set(x, y, z, "air")


def foundation(x1, z1, x2, z2, h=2):
    for x in range(x1 - 1, x2 + 2):
        for z in range(z1 - 1, z2 + 2):
            edge = x in (x1 - 1, x2 + 1) or z in (z1 - 1, z2 + 1)
            for y in range(G - 2, G + h):
                if edge and y == G + h - 1:
                    continue
                W.set(x, y, z, texture(x, y, z, STONE_BASE, 1.8, 71))
            if edge:
                f = "north" if z == z1 - 1 else "south" if z == z2 + 1 else "west" if x == x1 - 1 else "east"
                if (x in (x1 - 1, x2 + 1)) and (z in (z1 - 1, z2 + 1)):
                    W.set(x, G + h - 1, z, texture(x, 0, z, STONE_BASE, 1.8, 72))
                else:
                    W.set(x, G + h - 1, z, st("stone_brick", OPP[f]))


def walls(x1, z1, x2, z2, y1, y2, frame="stripped_dark_oak_log", plaster=None, bay=4, win_rows=None, door=None,
          shutters="spruce"):
    """Muro de entramado: postes, vigas, relleno hundido un bloque y ventanas con contraventanas y jardinera."""
    plaster = plaster or PLASTER
    win_rows = win_rows or [(y1 + 1, y1 + 2)]
    for y in range(y1, y2 + 1):
        for x in range(x1, x2 + 1):
            for z in range(z1, z2 + 1):
                if x not in (x1, x2) and z not in (z1, z2):
                    continue
                along_x = z in (z1, z2)
                pos = (x - x1) if along_x else (z - z1)
                length = (x2 - x1) if along_x else (z2 - z1)
                corner = x in (x1, x2) and z in (z1, z2)
                post = corner or (pos % bay == 0 and 0 < pos < length)
                if post:
                    W.set(x, y, z, f"{frame}[axis=y]")
                elif y in (y1, y2):
                    W.set(x, y, z, f"{frame}[axis={'x' if along_x else 'z'}]")
                else:
                    win = any(a <= y <= b for (a, b) in win_rows) and pos % bay in (bay // 2, bay // 2 + (bay % 2 == 0 and bay > 3 and 0))
                    if win:
                        W.set(x, y, z, "glass_pane[east=true,west=true]" if along_x else "glass_pane[north=true,south=true]")
                    else:
                        W.set(x, y, z, texture(x, y, z, plaster, 2.0, 73))
    # contraventanas y jardineras por fuera
    for (a, b) in win_rows:
        for x in range(x1, x2 + 1):
            for z in range(z1, z2 + 1):
                if x not in (x1, x2) and z not in (z1, z2):
                    continue
                if not W.get(x, a, z).startswith("minecraft:glass_pane"):
                    continue
                along_x = z in (z1, z2)
                out = ("north" if z == z1 else "south") if along_x else ("west" if x == x1 else "east")
                ox, oz = FACE[out]
                for s in (-1, 1):
                    sx, sz = (x + s, z) if along_x else (x, z + s)
                    if not W.get(sx, a, sz).startswith("minecraft:glass_pane"):
                        for y in range(a, b + 1):
                            W.set(sx + ox, y, sz + oz, f"{shutters}_trapdoor[facing={out},half=bottom,open=true]", only_air=True)
                W.set(x + ox, a - 1, z + oz, f"{shutters}_trapdoor[facing={out},half=top,open=false]", only_air=True)
                if hash3(x, a, z, 74) < 0.7:
                    W.set(x + ox, a, z + oz, pick([("potted_red_tulip", 1), ("potted_azure_bluet", 1), ("potted_allium", 1),
                                                   ("potted_azalea_bush", 1), ("potted_flowering_azalea_bush", 1)]), only_air=True)
    if door:
        side, c = door
        if side in ("north", "south"):
            zz = z1 if side == "north" else z2
            for y in range(y1, y1 + 3):
                W.set(c, y, zz, "air")
            W.set(c, y1, zz, f"spruce_door[facing={side},half=lower,hinge=left,open=false]")
            W.set(c, y1 + 1, zz, f"spruce_door[facing={side},half=upper,hinge=left,open=false]")
            W.set(c, y1 + 3, zz + (-1 if side == "north" else 1), "lantern[hanging=true]", only_air=True)
            for o in (-1, 1):
                W.set(c + o, y1 + 2, zz + (-1 if side == "north" else 1), "spruce_trapdoor[facing=" + side + ",half=top,open=false]", only_air=True)
            W.set(c, y1 + 2, zz + (-1 if side == "north" else 1), slab("spruce", "top"), only_air=True)
        else:
            xx = x1 if side == "west" else x2
            for y in range(y1, y1 + 3):
                W.set(xx, y, c, "air")
            W.set(xx, y1, c, f"spruce_door[facing={side},half=lower,hinge=left,open=false]")
            W.set(xx, y1 + 1, c, f"spruce_door[facing={side},half=upper,hinge=left,open=false]")
            W.set(xx + (-1 if side == "west" else 1), y1 + 3, c, "lantern[hanging=true]", only_air=True)
            W.set(xx + (-1 if side == "west" else 1), y1 + 2, c, slab("spruce", "top"), only_air=True)


def roof_gable(x1, z1, x2, z2, y0, along, mats, trim="spruce", hang=1):
    """
    Tejado a dos aguas empinado, de dos capas, con degradado entre materiales `mats`,
    borde de losas en los hastiales y cumbrera. along='x' -> cumbrera a lo largo de X.
    """
    if along == "x":
        a, b, lo, hi = z1 - hang, z2 + hang, x1 - hang, x2 + hang
    else:
        a, b, lo, hi = x1 - hang, x2 + hang, z1 - hang, z2 + hang
    k = 0
    top = y0
    while a + k <= b - k:
        y = y0 + k
        for u in range(lo, hi + 1):
            gable_edge = u in (lo, hi)
            for side, v, face in ((0, a + k, "south" if along == "x" else "east"), (1, b - k, "north" if along == "x" else "west")):
                px, pz = (u, v) if along == "x" else (v, u)
                if a + k == b - k:
                    W.set(px, y, pz, texture(px, y, pz, [m + ("_planks" if m in ("spruce", "dark_oak", "oak") else "s" if m.endswith("brick") else "") for m in mats], 2, 75) if False else full_block(mats[0]))
                    if gable_edge:
                        W.set(px, y + 1, pz, slab(trim))
                    continue
                m = trim if gable_edge else texture(px, y, pz, mats, 2.2, 76)
                W.set(px, y, pz, st(m, face))
                # segunda capa por dentro (grosor del tejado)
                ix, iz = (px, pz + (1 if face == "south" else -1)) if along == "x" else (px + (1 if face == "east" else -1), pz)
                if a + k + 1 <= b - k - 1:
                    W.set(ix, y, iz, st(m, OPP[face], "top"))
        # hastiales rellenos
        for v in range(a + k + 1, b - k):
            for u in (lo + hang, hi - hang):
                px, pz = (u, v) if along == "x" else (v, u)
                mid = (a + b) / 2
                W.set(px, y, pz, "stripped_dark_oak_log[axis=y]" if abs(v - mid) < 0.6 else texture(px, y, pz, PLASTER, 2, 77))
        top = y
        k += 1
    return top


def full_block(m):
    return {"dark_oak": "dark_oak_planks", "spruce": "spruce_planks", "oak": "oak_planks",
            "deepslate_tile": "deepslate_tiles", "mud_brick": "mud_bricks", "purpur": "purpur_block",
            "mangrove": "mangrove_planks", "cobbled_deepslate": "cobbled_deepslate", "stone_brick": "stone_bricks",
            "waxed_oxidized_cut_copper": "waxed_oxidized_cut_copper", "acacia": "acacia_planks"}.get(m, m + "_planks")


def chimney(x, z, y1, y2):
    for y in range(y1, y2 + 1):
        W.set(x, y, z, texture(x, y, z, ["bricks", "bricks", "mud_bricks", "stone_bricks"], 1.5, 78))
    W.set(x, y2 + 1, z, "campfire[lit=true,signal_fire=false,facing=north]")


def house(cx, cz, facing, w, d, floors=2, roof=("dark_oak", "spruce", "dark_oak"), frame="stripped_dark_oak_log",
          seed=0, interior=True):
    """Casa de entramado: planta baja de piedra/yeso, planta alta en voladizo, tejado empinado, chimenea."""
    along_front = facing in ("north", "south")
    hw, hd = (w // 2, d // 2) if along_front else (d // 2, w // 2)
    x1, x2, z1, z2 = cx - hw, cx + hw, cz - hd, cz + hd
    clear(x1 - 4, z1 - 4, x2 + 4, z2 + 4, ground=lambda x, z: texture(x, 0, z, GRASS_TOP, 4, 79))
    foundation(x1, z1, x2, z2, 1)
    W.fill(x1 + 1, G + 1, z1 + 1, x2 - 1, G + 1, z2 - 1, "spruce_planks")
    y1 = G + 2
    # planta baja: piedra abajo, yeso arriba
    walls(x1, z1, x2, z2, y1, y1 + 4, frame, bay=4, win_rows=[(y1 + 1, y1 + 2)], door=(facing, cx if along_front else cz))
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if (x in (x1, x2) or z in (z1, z2)) and not W.get(x, y1, z).endswith("[axis=y]") and "door" not in W.get(x, y1, z):
                W.set(x, y1, z, texture(x, y1, z, STONE_BASE, 1.5, 80))
    top = y1 + 4
    if floors >= 2:
        # voladizo: la planta alta sale un bloque por delante y por detrás
        ox1, ox2, oz1, oz2 = (x1, x2, z1 - 1, z2 + 1) if along_front else (x1 - 1, x2 + 1, z1, z2)
        for x in range(ox1, ox2 + 1):
            for z in range(oz1, oz2 + 1):
                if (z in (z1 - 1, z2 + 1) and along_front) or (x in (x1 - 1, x2 + 1) and not along_front):
                    f = ("north" if z == z1 - 1 else "south") if along_front else ("west" if x == x1 - 1 else "east")
                    W.set(x, top, z, st("dark_oak", OPP[f], "top"))
        walls(ox1, oz1, ox2, oz2, top + 1, top + 4, frame, bay=3, win_rows=[(top + 2, top + 3)])
        W.fill(x1, top, z1, x2, top, z2, "dark_oak_planks")
        top = top + 4
    along = "x" if along_front else "z"
    if floors >= 2:
        rx1, rz1, rx2, rz2 = (x1, z1 - 1, x2, z2 + 1) if along_front else (x1 - 1, z1, x2 + 1, z2)
    else:
        rx1, rz1, rx2, rz2 = x1, z1, x2, z2
    # cumbrera paralela a la fachada
    peak = roof_gable(rx1, rz1, rx2, rz2, top + 1, along, list(roof))
    # buhardilla en la fachada
    if floors >= 2 and w >= 9:
        fx, fz = FACE[facing]
        bx, bz = (cx, (rz2 if facing == "south" else rz1)) if along_front else ((rx2 if facing == "east" else rx1), cz)
        for y in range(top + 1, top + 4):
            for o in (-1, 0, 1):
                px, pz = (bx + o, bz) if along_front else (bx, bz + o)
                W.set(px, y, pz, "glass_pane[east=true,west=true]" if (o == 0 and y < top + 3 and along_front) else
                      "glass_pane[north=true,south=true]" if (o == 0 and y < top + 3) else "stripped_dark_oak_log[axis=y]")
        for o in (-2, -1, 0, 1, 2):
            px, pz = (bx + o, bz + fz) if along_front else (bx + fx, bz + o)
            f1 = LEFT[facing] if o < 0 else OPP[LEFT[facing]]
            if o == 0:
                W.set(px, top + 5, pz, full_block(roof[0]))
            else:
                W.set(px, top + 3 + (2 - abs(o)), pz, st(roof[0], OPP[f1]))
    # chimenea
    chx, chz = (x2 - 1, cz) if along_front else (cx, z2 - 1)
    chimney(chx, chz, G + 2, peak + 2)
    if interior:
        W.set(x1 + 1, G + 2, z1 + 1, "barrel[facing=up,open=false]")
        W.set(x2 - 1, G + 2, z1 + 1, "crafting_table")
        W.set(x1 + 1, G + 5, z2 - 1, "lantern[hanging=true]")
    # jardín alrededor
    for _ in range(6):
        gx = rnd.randint(x1 - 3, x2 + 3)
        gz = rnd.randint(z1 - 3, z2 + 3)
        if (gx < x1 - 1 or gx > x2 + 1 or gz < z1 - 1 or gz > z2 + 1) and W.is_air(gx, G + 1, gz) \
                and W.get(gx, G, gz).endswith(("grass_block", "moss_block")):
            bush(gx, G + 1, gz, rnd.uniform(0.9, 1.4))
    return peak


# ================================================================== Casa Botánica (salón principal)

def casa_botanica():
    x1, x2, z1, z2 = -16, 16, -56, -38
    FLAT.append((x1 - 6, z1 - 6, x2 + 6, z2 + 12))
    clear(x1 - 6, z1 - 6, x2 + 6, z2 + 12, ground=lambda x, z: texture(x, 0, z, GRASS_TOP, 4, 81))
    foundation(x1, z1, x2, z2, 2)
    W.fill(x1 + 1, G + 2, z1 + 1, x2 - 1, G + 2, z2 - 1, "dark_oak_planks")
    y1 = G + 3
    walls(x1, z1, x2, z2, y1, y1 + 5, "stripped_dark_oak_log", bay=4, win_rows=[(y1 + 1, y1 + 3)])
    walls(x1, z1, x2, z2, y1 + 6, y1 + 10, "stripped_dark_oak_log", bay=4, win_rows=[(y1 + 7, y1 + 8)])
    for x in range(x1 + 1, x2):
        for z in range(z1 + 1, z2):
            W.set(x, y1 + 5, z, "dark_oak_planks")
    # gran entrada con arco y escalinata
    for y in range(y1, y1 + 5):
        for x in range(-2, 3):
            W.set(x, y, z2, "air")
    for x in (-3, 3):
        for y in range(y1, y1 + 6):
            W.set(x, y, z2, "polished_andesite" if y < y1 + 5 else "chiseled_stone_bricks")
            W.set(x, y, z2 + 1, "stripped_dark_oak_log[axis=y]" if y < y1 + 5 else "air")
    for x in range(-2, 3):
        W.set(x, y1 + 5, z2 + 1, st("dark_oak", "south", "top"))
        W.set(x, y1 + 4, z2, st("polished_andesite", "south", "top") if abs(x) == 2 else "air")
    for k, z in enumerate(range(z2 + 1, z2 + 4)):
        for x in range(-4 + 0, 5):
            W.set(x, G + 2 - k, z, st("stone_brick", "north"))
    W.fill(-2, y1, z2 - 1, 2, y1, z2 - 1, "purple_carpet")
    for z in range(z1 + 2, z2 - 1):
        W.set(0, y1, z, "purple_carpet")
    # estandartes morados y amarillos en la fachada
    for (x, col) in ((-7, "purple"), (-11, "yellow"), (7, "yellow"), (11, "purple")):
        W.set(x, y1 + 9, z2 + 1, f"{col}_wall_banner[facing=south]")
    # torreones en las esquinas delanteras
    for tx in (x1 - 1, x2 + 1):
        turret(tx, z2 + 1, y1 - 1, y1 + 14)
    peak = roof_gable(x1, z1, x2, z2, y1 + 11, "x", ["dark_oak", "dark_oak", "spruce", "deepslate_tile"])
    # buhardillas en el tejado frontal
    for bx in (-9, 0, 9):
        dormer(bx, z2 + 1, y1 + 11, "south")
    chimney(10, z1 + 3, y1 + 2, peak + 3)
    chimney(-10, z1 + 3, y1 + 2, peak + 2)
    # interior
    for z in range(z1 + 3, z2 - 1, 4):
        for x in (x1 + 2, x2 - 2):
            W.set(x, y1 + 4, z, "lantern[hanging=true]")
    W.fill(-5, y1, z1 + 1, 5, y1 + 3, z1 + 1, "bookshelf")
    W.set(0, y1, z1 + 3, "lectern[facing=south]")
    # jardín delantero con setos
    for x in range(x1, x2 + 1):
        if abs(x) > 5:
            for z in (z2 + 3, z2 + 4):
                if hash3(x, 0, z, 82) < 0.85:
                    W.set(x, G + 1, z, L("oak") if hash3(x, 1, z, 83) < 0.8 else L("flowering_azalea"))
    return (0.5, G + 1, z2 + 9.5)


def turret(x, z, y1, y2):
    for y in range(G - 2, y2 + 1):
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                W.set(x + dx, y, z + dz, texture(x + dx, y, z + dz, STONE_BASE, 1.6, 84))
    for (dx, dz) in ((0, 1), (1, 0), (-1, 0)):
        W.set(x + dx, y2 - 3, z + dz, "glass_pane[north=true,south=true]" if dx else "glass_pane[east=true,west=true]")
    for k in range(5):
        r = 2 - k * 0.5
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                if max(abs(dx), abs(dz)) <= r + 0.01 and max(abs(dx), abs(dz)) > r - 1:
                    if k == 0:
                        f = "south" if dz == 2 else "north" if dz == -2 else "east" if dx == 2 else "west"
                        if abs(dx) == 2 and abs(dz) == 2:
                            W.set(x + dx, y2 + 1, z + dz, "purpur_block")
                        else:
                            W.set(x + dx, y2 + 1, z + dz, st("purpur", OPP[f]))
                    else:
                        W.set(x + dx, y2 + 1 + k, z + dz, "purpur_block" if k % 2 else "purple_terracotta")
    W.set(x, y2 + 5, z, "lightning_rod")


def dormer(cx, z, y, facing):
    for o in (-2, -1, 0, 1, 2):
        for k in range(3):
            if abs(o) == 2:
                W.set(cx + o, y + k, z, "stripped_dark_oak_log[axis=y]")
            elif k < 2:
                W.set(cx + o, y + k, z, "glass_pane[east=true,west=true]")
            else:
                W.set(cx + o, y + k, z, texture(cx + o, y + k, z, PLASTER, 2, 85))
        for dz in range(0, 4):
            W.set(cx + o, y + 3 + (2 - abs(o)) if abs(o) < 3 else y + 3, z - dz,
                  st("dark_oak", "west" if o < 0 else "east") if o != 0 else "dark_oak_planks")


# ================================================================== el parque (centro)

def park():
    # anillo de piedra crema + interior de pasto, arenero y corteza
    for x in range(-19, 20):
        for z in range(-19, 20):
            d = math.hypot(x, z)
            if d > 18.5:
                continue
            for y in range(G + 1, G + 25):
                W.set(x, y, z, "air")
            if d > 16:
                W.set(x, G, z, texture(x, 0, z, CREAM_PAVE, 1.6, 91))
            elif d > 15.2:
                W.set(x, G, z, "stripped_dark_oak_log[axis=y]")
                W.set(x, G + 1, z, slab("dark_oak") if hash3(x, 0, z, 92) < 0.0 else "air")
            else:
                inner = (x / 11.5) ** 2 + (z / 9.5) ** 2 <= 1
                W.set(x, G, z, texture(x, 0, z, ["sand", "sand", "sandstone", "sand"], 2, 93) if inner
                      else texture(x, 0, z, GRASS_TOP, 4, 94))
    # borde del arenero con troncos tumbados
    for a in range(0, 360, 3):
        x, z = round(12.3 * math.cos(math.radians(a))), round(10.3 * math.sin(math.radians(a)))
        if W.get(x, G, z) != "minecraft:sand":
            W.set(x, G + 1, z, "stripped_oak_log[axis=" + ("x" if abs(z) > abs(x) * 0.8 else "z") + "]")
    for (x, z) in ((-12, 0), (12, 0), (0, 10), (0, -10)):
        W.set(x, G + 1, z, "air")   # entradas
    play_structure()
    # columpios (este)
    swings(10, -6)
    # sube y baja (oeste)
    W.fill(-10, G + 1, -6, -6, G + 1, -6, slab("dark_oak"))
    W.set(-8, G + 1, -6, "dark_oak_fence")
    W.set(-10, G + 1, -6, slab("yellow_concrete") if False else "yellow_carpet")
    W.set(-6, G + 2, -6, "purple_carpet")
    # bancos en el anillo, mirando al parque
    for k in range(12):
        a = math.radians(15 + k * 30)
        if abs(math.cos(a)) > 0.97 or abs(math.sin(a)) > 0.97:
            continue
        bx, bz = round(17 * math.cos(a)), round(17 * math.sin(a))
        f = ("east" if bx > 0 else "west") if abs(bx) > abs(bz) else ("south" if bz > 0 else "north")
        W.set(bx, G + 1, bz, st("dark_oak", f))
        lx, lz = FACE[LEFT[f]]
        W.set(bx + lx, G + 1, bz + lz, f"dark_oak_trapdoor[facing={LEFT[f]},half=bottom,open=true]")
        W.set(bx - lx, G + 1, bz - lz, f"dark_oak_trapdoor[facing={OPP[LEFT[f]]},half=bottom,open=true]")
    # faroles del anillo
    for k in range(8):
        a = math.radians(k * 45 + 22.5)
        lamp_post(round(18.3 * math.cos(a)), round(18.3 * math.sin(a)))
    # macizos de flores
    for (x, z) in ((13, 11), (-13, 11), (13, -11), (-13, -11)):
        for dx in range(-2, 3):
            for dz in range(-1, 2):
                if W.get(x + dx, G, z + dz).endswith(("grass_block", "moss_block")):
                    W.set(x + dx, G, z + dz, "moss_block")
                    W.set(x + dx, G + 1, z + dz, pick([("pink_tulip", 1), ("allium", 1), ("cornflower", 1), ("oxeye_daisy", 1),
                                                       ("wildflowers[flower_amount=4,facing=north]", 2)]))


def play_structure():
    """Estructura de madera de dos torres unidas por un puente, techos, tobogán amarillo y tobogán morado."""
    P = G + 4
    towers = [(-4, 0), (4, 0)]
    for (tx, tz) in towers:
        for (px, pz) in ((tx - 2, tz - 2), (tx + 2, tz - 2), (tx - 2, tz + 2), (tx + 2, tz + 2)):
            W.fill(px, G + 1, pz, px, P + 4, pz, "stripped_dark_oak_log[axis=y]")
        W.fill(tx - 2, P, tz - 2, tx + 2, P, tz + 2, "spruce_planks")
        for x in range(tx - 2, tx + 3):
            for z in range(tz - 2, tz + 3):
                if x in (tx - 2, tx + 2) or z in (tz - 2, tz + 2):
                    if not (x in (tx - 2, tx + 2) and z in (tz - 2, tz + 2)):
                        ew = z in (tz - 2, tz + 2)
                        W.set(x, P + 1, z, "dark_oak_fence[east=true,west=true]" if ew else "dark_oak_fence[north=true,south=true]")
        # techo de cuatro aguas con remate
        k = 0
        for k in range(3):
            for x in range(tx - 3 + k, tx + 4 - k):
                for z in range(tz - 3 + k, tz + 4 - k):
                    edge = x in (tx - 3 + k, tx + 3 - k) or z in (tz - 3 + k, tz + 3 - k)
                    if not edge:
                        continue
                    f = "south" if z == tz - 3 + k else "north" if z == tz + 3 - k else "east" if x == tx - 3 + k else "west"
                    corner = x in (tx - 3 + k, tx + 3 - k) and z in (tz - 3 + k, tz + 3 - k)
                    W.set(x, P + 5 + k, z, "spruce_planks" if corner else st(texture(x, k, z, ["spruce", "spruce", "dark_oak"], 2, 95), f))
        W.set(tx, P + 8, tz, "yellow_concrete" if tx < 0 else "purple_concrete")
        W.set(tx, P + 9, tz, "lightning_rod")
        W.set(tx, P + 4, tz, "lantern[hanging=true]")
    # puente colgante entre torres
    for x in range(-1, 2):
        W.set(x, P, 0, slab("spruce", "top"))
        W.set(x, P + 1, -1, "iron_chain[axis=x]")
        W.set(x, P + 1, 1, "iron_chain[axis=x]")
    for z in (-1, 0, 1):
        W.set(-2, P + 1, z, "air") if z == 0 else None
        W.set(2, P + 1, z, "air") if z == 0 else None
    # escalera de mano y muro de escalada (sur)
    for (tx, _) in towers:
        W.set(tx, P + 1, 2, "air")
        for y in range(G + 1, P + 1):
            W.set(tx, y, 3, "ladder[facing=south]")
            W.set(tx, y, 2, "spruce_planks")
    for y in range(G + 1, P):
        for x in (-6, -5):
            W.set(x, y, 3, "spruce_planks" if (x + y) % 2 else "yellow_terracotta")
    # tobogán amarillo (torre este hacia el este, recto y ancho)
    W.set(6, P + 1, 0, "air")
    for i in range(5):
        y = P - i
        x = 7 + i
        for z in (-1, 0, 1):
            W.set(x, y, z, "yellow_concrete" if z == 0 else "yellow_terracotta")
        W.set(x, y + 1, -1, slab("smooth_sandstone")) if False else None
        W.set(x, y + 1, -1, "yellow_concrete")
        W.set(x, y + 1, 1, "yellow_concrete")
        if i < 4:
            W.set(x, y - 1, 0, "air")
    W.set(12, G + 1, 0, slab("smooth_sandstone"))
    for y in range(G + 1, P - 1):
        W.set(8, y, -1, "stripped_dark_oak_log[axis=y]") if y < P - 2 else None
    # tobogán morado en espiral (torre oeste, gira hacia el norte)
    W.set(-6, P + 1, 0, "air")
    spiral = [(-7, 0), (-8, 0), (-9, -1), (-9, -2), (-8, -3), (-7, -4), (-6, -4), (-5, -4)]
    for i, (sx, sz) in enumerate(spiral):
        y = P - min(i * 0.6, 3.5)
        y = int(round(y))
        W.set(sx, y, sz, "purple_concrete")
        for (dx, dz) in FACE.values():
            nx_, nz_ = sx + dx, sz + dz
            if (nx_, nz_) not in spiral and not (-6 <= nx_ <= -2 and -2 <= nz_ <= 2):
                W.set(nx_, y + 1, nz_, "purple_stained_glass", only_air=True)
        if y - 1 > G:
            W.set(sx, y - 1, sz, "air")
    W.fill(-8, G + 1, -2, -8, G + 3, -2, "stripped_dark_oak_log[axis=y]")


def swings(cx, cz):
    W.fill(cx - 3, G + 1, cz, cx - 3, G + 5, cz, "stripped_dark_oak_log[axis=y]")
    W.fill(cx + 3, G + 1, cz, cx + 3, G + 5, cz, "stripped_dark_oak_log[axis=y]")
    W.set(cx - 3, G + 1, cz - 1, "stripped_dark_oak_log[axis=z]")
    W.set(cx + 3, G + 1, cz - 1, "stripped_dark_oak_log[axis=z]")
    W.fill(cx - 3, G + 6, cz, cx + 3, G + 6, cz, "stripped_dark_oak_log[axis=x]")
    for s, col in ((cx - 1, "purple"), (cx + 1, "yellow")):
        W.fill(s, G + 3, cz, s, G + 5, cz, "iron_chain[axis=y]")
        W.set(s, G + 2, cz, slab("dark_oak", "top"))
        W.set(s, G + 3, cz, f"{col}_carpet") if False else None


def giant_apple_tree(x, z):
    """El Árbol de Manzanas: tronco grueso, copa enorme y banco circular."""
    FLAT.append((x - 7, z - 7, x + 7, z + 7))
    clear(x - 9, z - 9, x + 9, z + 9, y2=G + 40, ground=lambda a, b: texture(a, 0, b, GRASS_TOP, 4, 96))
    for k in range(0, 360, 10):
        bx, bz = round(x + 0.5 + 4.2 * math.cos(math.radians(k))), round(z + 0.5 + 4.2 * math.sin(math.radians(k)))
        W.set(bx, G + 1, bz, slab("dark_oak"))
    oak(x, G + 1, z, 2.2, apples=0.14, mix=[L("oak"), L("oak"), L("azalea"), L("oak"), L("flowering_azalea"), L("dark_oak")], seed=4242)


# ================================================================== granja (Survival) y mirador (SkyWars)

def granja():
    cx, cz = 42, 0
    FLAT.append((cx - 8, cz - 14, cx + 12, cz + 14))
    clear(cx - 8, cz - 14, cx + 12, cz + 14, ground=lambda x, z: texture(x, 0, z, GRASS_TOP, 4, 101))
    x1, x2, z1, z2 = cx + 1, cx + 9, cz - 6, cz + 6
    foundation(x1, z1, x2, z2, 1)
    W.fill(x1 + 1, G + 1, z1 + 1, x2 - 1, G + 1, z2 - 1, "spruce_planks")
    walls(x1, z1, x2, z2, G + 2, G + 6, "stripped_spruce_log", plaster=["red_terracotta", "terracotta", "red_terracotta"],
          bay=3, win_rows=[(G + 4, G + 4)], shutters="dark_oak")
    for y in range(G + 2, G + 6):
        for z in range(-2, 3):
            W.set(x1, y, cz + z, "air")
    for y in range(G + 2, G + 6):
        W.set(x1, y, cz - 3, "white_terracotta")
        W.set(x1, y, cz + 3, "white_terracotta")
    peak = roof_gable(x1, z1, x2, z2, G + 7, "z", ["dark_oak", "spruce", "dark_oak"], "spruce")
    W.set(x1 - 1, G + 8, cz, "hay_block[axis=y]")
    # NPC frente a la granja, campos de trigo y zanahoria con cerca
    for fx in range(cx - 8, cx - 1):
        for fz in list(range(cz - 12, cz - 5)) + list(range(cz + 6, cz + 13)):
            if fx % 3 == 0:
                W.set(fx, G, fz, "water")
            else:
                W.set(fx, G, fz, "farmland[moisture=7]")
                W.set(fx, G + 1, fz, "wheat[age=7]" if fz < cz else "carrots[age=7]")
    for (bx, bz) in ((cx - 2, cz - 3), (cx - 2, cz + 3), (cx + 0, cz - 4)):
        W.set(bx, G + 1, bz, "hay_block[axis=y]")
    W.set(cx, G + 1, cz + 4, "barrel[facing=up,open=false]")
    W.set(cx - 1, G + 1, cz + 4, "composter[level=4]")
    W.set(cx + 0, G + 1, cz - 5, "crafting_table")
    return (cx - 3.5, G + 1, cz + 0.5, 90)


def mirador():
    cx, cz = -44, 0
    FLAT.append((cx - 10, cz - 10, cx + 10, cz + 10))
    clear(cx - 10, cz - 10, cx + 10, cz + 10, y2=G + 40, ground=lambda x, z: texture(x, 0, z, GRASS_TOP, 4, 111))
    # plataforma circular de piedra con barandas, y torre-mirador
    for x in range(cx - 7, cx + 8):
        for z in range(cz - 7, cz + 8):
            d = math.hypot(x - cx, z - cz)
            if d <= 6.5:
                W.set(x, G + 1, z, texture(x, 0, z, ["polished_andesite", "smooth_stone", "polished_diorite", "smooth_stone"], 2, 112))
            elif d <= 7.4 and not (x > cx and abs(z - cz) <= 1):
                W.set(x, G + 2, z, "dark_oak_fence")
                W.set(x, G + 1, z, texture(x, 0, z, STONE_BASE, 1.5, 113))
    tx, tz = cx - 3, cz
    for y in range(G + 2, G + 16):
        for dx in (-2, 2):
            for dz in (-2, 2):
                W.set(tx + dx, y, tz + dz, "stripped_spruce_log[axis=y]")
    for y in (G + 8, G + 15):
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                W.set(tx + dx, y, tz + dz, "spruce_planks")
    k = 0
    for k in range(4):
        for dx in range(-3 + k, 4 - k):
            for dz in range(-3 + k, 4 - k):
                edge = abs(dx) == 3 - k or abs(dz) == 3 - k
                if edge:
                    f = "south" if dz == -(3 - k) else "north" if dz == 3 - k else "east" if dx == -(3 - k) else "west"
                    corner = abs(dx) == 3 - k and abs(dz) == 3 - k
                    W.set(tx + dx, G + 16 + k, tz + dz, "waxed_oxidized_cut_copper" if corner else st("waxed_oxidized_cut_copper", f))
    W.set(tx, G + 20, tz, "lightning_rod")
    for y in range(G + 2, G + 15):
        W.set(tx, y, tz + 1, "ladder[facing=south]")
        W.set(tx, y, tz, "spruce_planks")
    # mini islas flotando (cofres de SkyWars)
    for (ix, iy, iz, r) in ((cx - 14, G + 10, cz - 10, 3), (cx - 16, G + 14, cz + 8, 2), (cx - 6, G + 16, cz - 14, 2)):
        mini_island(ix, iy, iz, r, chest=True)
    return (cx + 2.5, G + 2, cz + 0.5, -90)


def mini_island(cx, cy, cz, r, chest=False, tree=False):
    for x in range(cx - r - 1, cx + r + 2):
        for z in range(cz - r - 1, cz + r + 2):
            d = math.hypot(x - cx, z - cz)
            if d > r + 0.4:
                continue
            depth = max(1, int((r + 1 - d) * 1.8 + noise2(x, z, 2, 7) * 2))
            for y in range(cy - depth, cy + 1):
                W.set(x, y, z, "grass_block" if y == cy else ("dirt" if y >= cy - 1 else texture(x, y, z, CLIFF, 2, 120)))
    if chest:
        W.set(cx, cy + 1, cz, "chest[facing=east,type=single]")
    if tree:
        apple_tree(cx, cy + 1, cz, 0.8)
    for _ in range(r * 3):
        x, z = cx + rnd.randint(-r, r), cz + rnd.randint(-r, r)
        if W.get(x, cy, z) == "minecraft:grass_block" and W.is_air(x, cy + 1, z):
            W.set(x, cy + 1, z, pick([("short_grass", 4), ("fern", 1), ("wildflowers[flower_amount=3,facing=east]", 1)]))


# ================================================================== mercado

def stall(cx, cz, facing, cloth):
    dx, dz = FACE[facing]
    cells = []
    for a in range(-2, 3):
        for b in range(0, 3):
            x = cx + (a if dz else -b * dx)
            z = cz + (a if dx else -b * dz)
            cells.append((x, z, a, b))
    for (x, z, a, b) in cells:
        W.set(x, G, z, texture(x, 0, z, ["spruce_planks", "dark_oak_planks"], 1.5, 130))
        for y in range(G + 1, G + 6):
            W.set(x, y, z, "air")
        if b == 0:
            if a in (-2, 2):
                W.set(x, G + 1, z, "barrel[facing=up,open=false]")
            else:
                W.set(x, G + 1, z, slab("spruce", "top"))
                W.set(x, G + 2, z, pick([("melon", 1), ("pumpkin", 1), ("hay_block[axis=y]", 1), ("potted_red_tulip", 1),
                                         ("cake", 1), ("decorated_pot", 1)]))
        if a in (-2, 2) and b in (0, 2):
            W.fill(x, G + 1 + (1 if b == 0 else 0), z, x, G + 3, z, "spruce_fence")
        y = G + 4 + (1 if b == 2 else 0)
        W.set(x, y, z, f"{cloth}_wool" if a % 2 == 0 else "white_wool")
    for (x, z, a, b) in cells:
        if b == 0:
            W.set(x + dx, G + 4, z + dz, f"{cloth}_carpet" if a % 2 == 0 else "white_carpet", only_air=True)
    W.set(cx + dx * 1, G + 3, cz + dz * 1, "lantern[hanging=true]", only_air=True)


# ================================================================== detalles

def decorate(tops):
    for (x, z), top in tops.items():
        if top < G or not W.get(x, top, z).endswith(("grass_block", "moss_block")) or not W.is_air(x, top + 1, z):
            continue
        n = noise2(x, z, 7, 141)
        r = hash3(x, top, z, 142)
        if n > 0.62 and r < 0.35:
            W.set(x, top + 1, z, f"wildflowers[flower_amount={1 + int(r * 10) % 4},facing={['north','south','east','west'][int(r * 40) % 4]}]")
        elif n < 0.3 and r < 0.12:
            W.set(x, top + 1, z, f"pink_petals[flower_amount={1 + int(r * 30) % 4},facing=north]")
        elif r < 0.24:
            W.set(x, top + 1, z, "short_grass")
        elif r < 0.27:
            W.set(x, top + 1, z, "fern")
        elif r < 0.285:
            W.set(x, top + 1, z, "tall_grass[half=lower]")
            W.set(x, top + 2, z, "tall_grass[half=upper]")
        elif r < 0.292:
            W.set(x, top + 1, z, pick([("poppy", 1), ("oxeye_daisy", 1), ("azure_bluet", 1), ("cornflower", 1), ("allium", 1)]))
        elif r < 0.296:
            W.set(x, top + 1, z, "sunflower[half=lower]")
            W.set(x, top + 2, z, "sunflower[half=upper]")
        elif r < 0.302:
            W.set(x, top + 1, z, "bush")
        elif r < 0.305:
            W.set(x, top + 1, z, "firefly_bush")


def underside(tops):
    """Raíces colgantes, enredaderas, liquen y estalactitas bajo la isla."""
    for (x, z), top in tops.items():
        # buscar el bloque más bajo de la columna
        y = W.oy
        while y < top and W.is_air(x, y, z):
            y += 1
        if y >= top:
            continue
        r = hash3(x, y, z, 151)
        if r < 0.05:
            ln = 1 + int(hash3(x, y, z, 152) * 5)
            for k in range(1, ln + 1):
                W.set(x, y - k, z, "pointed_dripstone[vertical_direction=down,thickness=" +
                      ("tip" if k == ln else "frustum" if k == ln - 1 else "middle" if k < ln - 1 and k > 1 else "base") + "]")
        elif r < 0.12:
            W.set(x, y - 1, z, "hanging_roots")
        elif r < 0.16:
            W.set(x, y - 1, z, "glow_lichen[up=true]")
        elif r < 0.175:
            W.set(x, y - 1, z, "spore_blossom")
    # enredaderas en los bordes
    for (x, z), top in tops.items():
        for name, (dx, dz) in FACE.items():
            nx, nz = x + dx, z + dz
            if (nx, nz) in tops or hash3(x, 7, z, 153) > 0.35:
                continue
            ln = 2 + int(hash3(x, 8, z, 154) * 9)
            for i in range(ln):
                y = top - 1 - i
                if not W.is_air(nx, y, nz) or W.is_air(x, y, z):
                    break
                W.set(nx, y, nz, f"vine[{OPP[name]}=true]")


def waterfall(x, z, tops):
    """Cascada que cae desde el borde (el río termina aquí)."""
    for y in range(G - 70, G + 1):
        if W.is_air(x, y, z):
            W.set(x, y, z, "water[level=8]")


def rock(x, y, z, r):
    blob(x + 0.5, y, z + 0.5, r, r * 0.8, r, CLIFF + ["moss_block", "mossy_cobblestone"], rnd.randint(0, 9999), only_air=False)
    for _ in range(int(r * 3)):
        mx, mz = x + rnd.randint(-int(r), int(r)), z + rnd.randint(-int(r), int(r))
        for yy in range(y + int(r) + 1, y - 2, -1):
            if not W.is_air(mx, yy, mz):
                W.set(mx, yy + 1, mz, "moss_carpet", only_air=True)
                break


# ================================================================== letrero BOTANICA

FONT = {
    "B": ["1110", "1001", "1001", "1110", "1001", "1001", "1110"],
    "O": ["0110", "1001", "1001", "1001", "1001", "1001", "0110"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
    "A": ["0110", "1001", "1001", "1111", "1001", "1001", "1001"],
    "N": ["1001", "1101", "1101", "1011", "1011", "1001", "1001"],
    "I": ["111", "010", "010", "010", "010", "010", "111"],
    "C": ["0111", "1000", "1000", "1000", "1000", "1000", "0111"],
}


def sign(text, cz, base_y, colors, tops, scale=2):
    widths = [len(FONT[c][0]) for c in text]
    total = sum(w + 1 for w in widths) - 1
    x = -(total * scale) // 2
    for i, c in enumerate(text):
        rows = FONT[c]
        col = colors[i % len(colors)]
        for r, row in enumerate(rows):
            for k, bit in enumerate(row):
                if bit == "1":
                    for a in range(scale):
                        for b in range(scale):
                            X, Y = x + k * scale + a, base_y + (6 - r) * scale + b
                            W.set(X, Y, cz, col)
                            W.set(X, Y, cz - 1, "dark_oak_planks")
        for lx in (x + 1, x + len(rows[0]) * scale - 2):
            y = base_y - 1
            while y > G - 2 and W.is_air(lx, y, cz - 1):
                y -= 1
            if y > G - 2:
                W.fill(lx, y + 1, cz - 1, lx, base_y - 1, cz - 1, "dark_oak_fence")
        x += (len(rows[0]) + 1) * scale


# ================================================================== parkour "El tobogán"

def parkour():
    th = math.pi / 2
    sz = int(radius(th)) - 3
    sx = 0
    W.fill(sx - 2, G, sz - 2, sx + 2, G, sz + 2, "polished_andesite")
    for x in range(sx - 2, sx + 3):
        for z in range(sz - 2, sz + 3):
            if x in (sx - 2, sx + 2) or z in (sz - 2, sz + 2):
                W.set(x, G, z, "stripped_dark_oak_log[axis=y]")
    W.fill(sx - 2, G + 1, sz - 2, sx + 2, G + 5, sz + 2, "air")
    W.set(sx, G + 1, sz, "heavy_weighted_pressure_plate")
    # arco de entrada
    for y in range(G + 1, G + 5):
        W.set(sx - 2, y, sz - 2, "stripped_dark_oak_log[axis=y]")
        W.set(sx + 2, y, sz - 2, "stripped_dark_oak_log[axis=y]")
    for x in range(sx - 2, sx + 3):
        W.set(x, G + 5, sz - 2, "stripped_dark_oak_log[axis=x]")
    W.set(sx - 1, G + 5, sz - 3, "yellow_wall_banner[facing=north]")
    W.set(sx + 1, G + 5, sz - 3, "purple_wall_banner[facing=north]")
    W.set(sx, G + 4, sz - 2, "lantern[hanging=true]")
    start = [sx, G + 1, sz, 0]
    jumps = ["yellow_concrete", "spruce_planks", "purple_concrete", "oak_leaves[persistent=true]", "light_blue_concrete",
             "stripped_dark_oak_log[axis=y]", "green_concrete", "moss_block"]
    segments = [
        [(0, 0, 3), (0, 1, 3), (1, 0, 3), (0, 1, 3), (-1, 0, 3)],
        [(3, 0, 1), (3, 1, 0), (3, 0, -1), (2, 1, 2), (3, 0, 0)],
        [(2, 1, -2), (0, 0, -3), (-1, 1, -3), (1, 0, -3), (2, 1, -2), (3, 0, 0)],
        [(3, 1, 1), (2, 0, 3), (0, 1, 3), (-2, 0, 2)],
    ]
    x, y, z = sx, G, sz + 2
    cps, end, ci = [], None, 0
    for si, seg in enumerate(segments):
        for (dx, dy, dz) in seg:
            x, y, z = x + dx, y + dy, z + dz
            W.set(x, y, z, jumps[ci % len(jumps)])
            if ci % 3 == 1:
                W.set(x, y - 1, z, "hanging_roots" if jumps[ci % len(jumps)].startswith(("oak", "moss")) else "air", only_air=True)
            ci += 1
        x, z = x + (3 if si % 2 else 0), z + (0 if si % 2 else 3)
        last = si == len(segments) - 1
        r = 2 if last else 1
        for xx in range(x - r, x + r + 1):
            for zz in range(z - r, z + r + 1):
                border = abs(xx - x) == r or abs(zz - z) == r
                W.set(xx, y, zz, ("gold_block" if border else "yellow_concrete") if last else
                      ("stripped_dark_oak_log[axis=y]" if border else "spruce_planks"))
                # base de tierra flotante bajo cada plataforma
                for k in range(1, 3 if not last else 4):
                    if abs(xx - x) + abs(zz - z) <= r * 2 - k:
                        W.set(xx, y - k, zz, "dirt" if k == 1 else texture(xx, y - k, zz, CLIFF, 2, 160), only_air=True)
        W.set(x, y + 1, z, "heavy_weighted_pressure_plate")
        if last:
            for (ox, oz) in ((-2, -2), (2, -2), (-2, 2), (2, 2)):
                W.set(x + ox, y + 1, z + oz, "end_rod[facing=up]")
            end = [x, y + 1, z, 0]
        else:
            cps.append([x, y + 1, z, 0])
            W.set(x + 1, y + 1, z + 1, "lantern[hanging=false]")
    return start, cps, end, [sx + 4.5, G + 4.3, sz + 0.5]


# ================================================================== todo

def main():
    # reservas de zonas planas antes del terreno
    FLAT.extend([(-4, -40, 4, -17), (17, -4, 34, 4), (-36, -4, -17, 4), (-4, 17, 4, 54)])
    HOUSES = [(-14, -28, "east", 11, 7, ("dark_oak", "spruce", "dark_oak")),
              (15, -28, "west", 9, 7, ("spruce", "dark_oak", "spruce")),
              (24, -15, "south", 11, 7, ("dark_oak", "deepslate_tile", "dark_oak")),
              (25, 16, "north", 9, 7, ("spruce", "spruce", "dark_oak")),
              (-28, -15, "south", 9, 7, ("deepslate_tile", "dark_oak", "dark_oak")),
              (-27, 16, "north", 11, 7, ("dark_oak", "spruce", "spruce")),
              (14, 30, "west", 9, 7, ("spruce", "dark_oak", "dark_oak"))]
    for (cx, cz, f, w, d, _) in HOUSES:
        FLAT.append((cx - 8, cz - 8, cx + 8, cz + 8))
    FLAT.append((-28, 24, -12, 40))    # manzano gigante
    tops = build_terrain()
    river(tops, [(26, -50), (38, -30), (52, -14), (54, 8), (60, 22)], 1.8)
    park()
    giant_apple_tree(-20, 32)
    spawn_front = casa_botanica()
    for (cx, cz, f, w, d, roof) in HOUSES:
        house(cx, cz, f, w, d, 2, roof)
    surv = granja()
    sky = mirador()
    path([(0, -19), (0, -30), (0, -36)], 3.0, tops)
    path([(19, 0), (26, 0), (32, 1)], 2.6, tops)
    path([(-19, 0), (-26, 0), (-34, 0)], 2.6, tops)
    path([(0, 19), (2, 30), (0, 42), (0, int(radius(math.pi / 2)) - 5)], 2.6, tops)
    path([(13, 13), (20, 20), (28, 26)], 1.8, tops, lanterns=False)
    path([(-13, -13), (-22, -20), (-28, -26)], 1.8, tops, lanterns=False)
    path([(-14, 14), (-18, 26)], 1.8, tops, lanterns=False)
    for (cx, cz, f, c) in ((22, -22, "west", "yellow"), (-22, 22, "east", "purple"), (24, 32, "north", "light_blue")):
        stall(cx, cz, f, c)
    # puente sobre el río en el camino este
    # launch pads hacia los edificios
    for (x, z) in ((20, 0), (-20, 0)):
        W.set(x, G, z, "slime_block")
        W.set(x, G + 1, z, "light_weighted_pressure_plate")
    # árboles
    trees = []
    attempts = 0
    while len(trees) < 46 and attempts < 6000:
        attempts += 1
        a = rnd.uniform(0, math.tau)
        d = rnd.uniform(26, radius(a) - 3)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        top = tops.get((x, z))
        if not top or not W.get(x, top, z).endswith(("grass_block", "moss_block")) or not W.is_air(x, top + 2, z):
            continue
        if in_flat(x, z, 5) or any(abs(x - tx) + abs(z - tz) < 8 for (tx, tz) in trees):
            continue
        trees.append((x, z))
        r = rnd.random()
        if r < 0.45:
            apple_tree(x, top + 1, z, rnd.uniform(0.9, 1.25))
        elif r < 0.75:
            oak(x, top + 1, z, rnd.uniform(1.0, 1.5))
        else:
            birch(x, top + 1, z)
    for _ in range(40):
        a = rnd.uniform(0, math.tau)
        d = rnd.uniform(20, radius(a) - 2)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        top = tops.get((x, z))
        if top and not in_flat(x, z, 1) and W.is_air(x, top + 1, z):
            bush(x, top + 1, z, rnd.uniform(1.0, 1.8))
    for _ in range(18):
        a = rnd.uniform(0, math.tau)
        d = radius(a) - rnd.uniform(1, 6)
        x, z = round(d * math.cos(a)), round(d * math.sin(a))
        top = tops.get((x, z))
        if top and not in_flat(x, z, 3):
            rock(x, top + 1, z, rnd.uniform(1.6, 3.2))
    decorate(tops)
    underside(tops)
    # cascadas: final del río y dos desde las colinas
    waterfall(61, 23, tops)
    for (x, y, z, r) in ((70, 106, -38, 6), (-68, 98, -36, 5), (-64, 112, 44, 6), (68, 94, 46, 5)):
        mini_island(x, y, z, r, tree=True)
    sign("BOTANICA", -66, G + 18, ["light_blue_concrete", "green_concrete", "yellow_concrete", "purple_concrete"], tops)
    start, cps, end, board = parkour()
    W.markers = {
        "spawn": [0.5, G + 1, 21.5, 180],
        "npcs": [{"mode": "survival", "pos": list(surv)}, {"mode": "skywars", "pos": list(sky)}],
        "parkour": {"start": start, "checkpoints": cps, "end": end, "leaderboard": board},
    }
    out = os.path.join(os.path.dirname(__file__), "..", "..", "plugins", "networklobby", "src", "main", "resources", "map")
    os.makedirs(out, exist_ok=True)
    p = os.path.join(out, "lobby.mcnmap")
    W.export(p)
    print("bloques:", W.count(), "paleta:", len(W.palette), "archivo:", os.path.getsize(p), "bytes")
    return W


if __name__ == "__main__":
    main()
