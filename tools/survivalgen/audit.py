"""
Análisis de juego del pueblo sobre el mapa generado (lo usa check.py):

- luz(): nivel de luz de bloques (antorchas, faroles...) en cada celda, propagado como en Minecraft
  (baja 1 por bloque, los bloques opacos la paran; hojas y agua la bajan 1 más).
  Aproximación: los bloques no completos (losas, escaleras, vallas) dejan pasar la luz. La luz del cielo no
  se cuenta, así que es el caso de noche.
- navegacion(): por dónde puede andar un jugador desde el spawn (BFS): pasos de 1 bloque hacia arriba
  (escaleras, losas o saltando), caídas de hasta 3 bloques sin daño, escaleras de mano, puertas y puertas
  de valla (se abren), agua (se nada). Sin diagonales y sin saltos de parkour: es el caso más estricto.
"""
from collections import deque

import numpy as np

EMIT = {"lantern": 15, "sea_lantern": 15, "glowstone": 15, "shroomlight": 15, "jack_o_lantern": 15,
        "torch": 14, "wall_torch": 14, "end_rod": 14, "soul_lantern": 10, "soul_torch": 10, "ochre_froglight": 15,
        "verdant_froglight": 15, "pearlescent_froglight": 15, "beacon": 15, "enchanting_table": 7}
LIT = {"campfire": 15, "soul_campfire": 10, "furnace": 13, "blast_furnace": 13, "smoker": 13, "redstone_lamp": 15}

# no tapan el paso (el jugador pasa a través)
PASS_SUFFIX = ("_carpet", "_door", "_fence_gate", "_pressure_plate", "_button", "_sign", "_banner", "torch",
               "_sapling", "_tulip", "rail", "ladder", "vine", "_wall_sign", "_wall_banner")
PASS = {"air", "short_grass", "fern", "dandelion", "poppy", "allium", "cornflower", "oxeye_daisy", "azure_bluet",
        "wildflowers", "pink_petals", "leaf_litter", "bush", "lily_of_the_valley", "wheat", "carrots", "potatoes",
        "beetroots", "water", "tall_grass", "large_fern", "sunflower", "rose_bush", "peony", "lilac", "light",
        "redstone_wire", "tripwire", "snow", "moss_carpet", "ladder"}
# no se puede pisar encima (o es más alto de 1.25 y no se sube andando)
NOT_FLOOR_SUFFIX = ("_fence", "_wall", "_fence_gate", "_pane", "_door", "_carpet", "_sign", "_banner", "torch",
                    "_button", "_pressure_plate", "lantern", "chain", "_bars")


def name_of(state):
    return state.split("[")[0].replace("minecraft:", "")


def prop(state, key):
    if "[" not in state:
        return None
    for kv in state[state.index("[") + 1:-1].split(","):
        k, v = kv.split("=")
        if k == key:
            return v
    return None


def tables(W):
    """Propiedades por id de la paleta."""
    n = len(W.palette)
    passable = np.zeros(n, bool)
    floor = np.zeros(n, bool)
    opaque = np.zeros(n, bool)
    dim = np.zeros(n, np.int8)
    emit = np.zeros(n, np.int8)
    ladder = np.zeros(n, bool)
    water = np.zeros(n, bool)
    import check
    for i, raw in enumerate(W.palette):
        nm = name_of(raw)
        props = check.parse(raw)[1]
        passable[i] = nm in PASS or nm.endswith(PASS_SUFFIX)
        if nm.endswith("_trapdoor"):
            passable[i] = props.get("open") == "true" or props.get("half") == "bottom"
        if nm == "structure_void":
            passable[i] = False
        floor[i] = (not passable[i] and nm not in ("structure_void",) and not nm.endswith(NOT_FLOOR_SUFFIX)
                    and nm not in ("water", "lava"))
        if nm.endswith("_trapdoor") and props.get("half") == "bottom" and props.get("open") == "false":
            floor[i] = True   # se pisa por encima
        opaque[i] = check.full(nm) and not nm.endswith(("_leaves", "glass", "_glass")) and nm not in (
            "glass", "ice", "structure_void", "air", "water", "lava", "chiseled_bookshelf") and not nm.startswith("potted_")
        if nm.endswith("_leaves") or nm in ("water", "ice"):
            dim[i] = 1
        if nm in EMIT:
            emit[i] = EMIT[nm]
        if nm == "light":
            emit[i] = int(props.get("level", "15"))
        if nm in LIT and props.get("lit") == "true":
            emit[i] = LIT[nm]
        if nm in ("candle",) or nm.endswith("_candle"):
            if props.get("lit") == "true":
                emit[i] = 3 * int(props.get("candles", "1"))
        ladder[i] = nm == "ladder"
        water[i] = nm == "water"
    return dict(passable=passable, floor=floor, opaque=opaque, dim=dim, emit=emit, ladder=ladder, water=water)


def luz(W, T):
    g = W.grid
    level = T["emit"][g].astype(np.int8)
    opaque = T["opaque"][g]
    dim = T["dim"][g]
    sy, sz, sx = g.shape
    q = deque((int(y), int(z), int(x)) for y, z, x in np.argwhere(level > 0))
    while q:
        y, z, x = q.popleft()
        lv = level[y, z, x]
        if lv <= 1:
            continue
        for dy, dz, dx in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            ny, nz, nx = y + dy, z + dz, x + dx
            if not (0 <= ny < sy and 0 <= nz < sz and 0 <= nx < sx) or opaque[ny, nz, nx]:
                continue
            nl = lv - 1 - dim[ny, nz, nx]
            if nl > level[ny, nz, nx]:
                level[ny, nz, nx] = nl
                q.append((ny, nz, nx))
    return level


def standable(W, T):
    """Celdas donde un jugador puede estar de pie: pies y cabeza libres y algo que pisar (o escalera / agua)."""
    g = W.grid
    P = T["passable"][g]
    F = T["floor"][g]
    lad = T["ladder"][g]
    wat = T["water"][g]
    S = np.zeros_like(P)
    S[1:-1] = P[1:-1] & P[2:] & (F[:-2] | lad[1:-1] | wat[1:-1] | wat[:-2])
    return S, P


def navegacion(W, T, start):
    """BFS desde start (x, y, z en coordenadas del mundo) por celdas de pie. Devuelve la máscara alcanzable."""
    g = W.grid
    S, P = standable(W, T)
    lad = T["ladder"][g]
    wat = T["water"][g]
    sy, sz, sx = g.shape
    seen = np.zeros_like(S)
    x, y, z = start
    y0, z0, x0 = y - W.oy, z - W.oz, x - W.ox
    if not S[y0, z0, x0]:
        return seen
    seen[y0, z0, x0] = True
    q = deque([(y0, z0, x0)])
    while q:
        y, z, x = q.popleft()
        cand = []
        for dz, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nz, nx = z + dz, x + dx
            if not (0 <= nz < sz and 0 <= nx < sx):
                continue
            cand.append((y, nz, nx))
            # subir 1: hace falta sitio para la cabeza al saltar
            if y + 2 < sy and P[y + 2, z, x]:
                cand.append((y + 1, nz, nx))
            # bajar hasta 3 (sin daño): la columna por la que cae tiene que estar libre
            for k in (1, 2, 3):
                if y - k < 1 or not P[y - k + 1, nz, nx]:
                    break
                cand.append((y - k, nz, nx))
        if lad[y, z, x] or wat[y, z, x]:
            cand += [(y + 1, z, x), (y - 1, z, x)]
        elif y > 1 and (lad[y - 1, z, x] or wat[y - 1, z, x]):
            cand.append((y - 1, z, x))
        for (ny, nz, nx) in cand:
            if 1 <= ny < sy - 1 and S[ny, nz, nx] and not seen[ny, nz, nx]:
                if ny < y and not all(P[yy, nz, nx] for yy in range(ny, y + 1)):
                    continue
                seen[ny, nz, nx] = True
                q.append((ny, nz, nx))
    return seen


def spawnable(W, T, level):
    """Celdas donde podría aparecer un monstruo de noche: luz de bloques 0, suelo completo y opaco, 2 libres."""
    g = W.grid
    S, P = standable(W, T)
    opaque = T["opaque"][g]
    out = np.zeros_like(S)
    out[1:-1] = P[1:-1] & P[2:] & opaque[:-2] & (level[1:-1] == 0) & ~T["water"][g][1:-1]
    return out
