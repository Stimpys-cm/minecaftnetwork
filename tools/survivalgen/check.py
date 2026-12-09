"""
Revisor del pueblo: busca lo que se rompe al construirse o con la primera actualización de bloques.

- Bloques y propiedades que no existen en Minecraft 26.1.2 (el plugin los cambiaría por piedra).
- Bloques que necesitan apoyo y no lo tienen (puertas, faroles colgantes, alfombras, flores, cultivos...).
- Bloques con gravedad sobre aire (arena, grava, yunques).
- Agua que se puede escapar y tierra de cultivo sin agua cerca.
- Hojas que se secarían (sin persistent=true).
- Que el punto de aparición tenga suelo y dos bloques libres.
- Vallas, paneles y muros conectados y escaleras con la forma que les daría el juego (rules.py).
- Bloques flotantes: todo debe estar unido por caras con el suelo del mapa.
- Edificios: paredes de la planta baja sin huecos y tejado que cubra todo el interior.
- Módulos: ningún módulo pisa bloques de otro, ni escribe fuera del mapa o fuera del pueblo.

python tools/survivalgen/check.py      (sale con código 1 si encuentra problemas)
"""
import json
import os
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, ".blocks-26.1.2.json")
URL = "https://raw.githubusercontent.com/misode/mcmeta/26.1.2-summary/blocks/data.min.json"


def load_blocks():
    if not os.path.exists(CACHE):
        with urllib.request.urlopen(URL, timeout=30) as r, open(CACHE, "wb") as f:
            f.write(r.read())
    with open(CACHE, encoding="utf-8") as f:
        return json.load(f)


def parse(state):
    name = state.split("[")[0].replace("minecraft:", "")
    props = {}
    if "[" in state:
        for kv in state[state.index("[") + 1:-1].split(","):
            k, v = kv.split("=")
            props[k] = v
    return name, props


NONFULL_SUFFIX = ("_fence", "_fence_gate", "_wall", "_slab", "_stairs", "_trapdoor", "_door", "_carpet", "_pane", "lantern",
                  "torch", "_banner", "_sign", "_button", "_pressure_plate", "_bed", "chain", "_rod", "candle", "_pot",
                  "potted_" , "_sapling", "_tulip")
NONFULL = {"air", "water", "lava", "structure_void", "lectern", "campfire", "composter", "cauldron", "water_cauldron",
           "anvil", "grindstone", "stonecutter", "enchanting_table", "cake", "decorated_pot", "farmland", "dirt_path",
           "chest", "leaf_litter", "moss_carpet", "flowering_azalea", "azalea", "hay_block_x"}


def full(name):
    """Bloque completo (cara de arriba y de abajo enteras). Las hojas cuentan como completas."""
    if name in NONFULL or name.startswith("potted_"):
        return False
    if name in PLANTS or name in ("wheat", "carrots", "potatoes", "beetroots"):
        return False
    return not name.endswith(NONFULL_SUFFIX)


def supports_top(name, props):
    """El bloque de abajo sostiene algo puesto encima (flores, alfombras, puertas)."""
    if name in ("air", "water", "lava", "structure_void"):
        return False
    if name.endswith("_slab"):
        return props.get("type") in ("top", "double")
    if name.endswith("_stairs"):
        return props.get("half") == "top"
    if name.endswith("_trapdoor"):
        return props.get("half") == "top" and props.get("open") == "false"
    return full(name) or name in ("farmland", "dirt_path")


def supports_hanging(name, props):
    """El bloque de arriba sostiene un farol colgante (centro de la cara de abajo)."""
    if name in ("air", "water", "lava", "structure_void"):
        return False
    if name.endswith(("_fence", "_wall", "chain")) or name == "iron_chain":
        return True
    if name.endswith("_slab"):
        return props.get("type") in ("bottom", "double")
    if name.endswith("_stairs"):
        return props.get("half") == "bottom"
    if name.endswith("_trapdoor"):
        return props.get("half") == "bottom" and props.get("open") == "false"
    return full(name)


SOIL = ("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "moss_block", "podzol", "mud", "farmland", "muddy_mangrove_roots")
PLANTS = ("short_grass", "fern", "dandelion", "poppy", "pink_tulip", "allium", "cornflower", "oxeye_daisy", "azure_bluet",
          "bush", "wildflowers", "flowering_azalea", "azalea", "red_tulip", "orange_tulip", "white_tulip", "lily_of_the_valley",
          "tall_grass", "large_fern", "pink_petals", "sunflower", "rose_bush", "peony", "lilac")
NEEDS_TOP = ("_carpet", "_door", "_pressure_plate", "_banner", "cake", "leaf_litter", "lantern", "candle", "rail")
GRAVITY = ("sand", "red_sand", "gravel", "anvil", "chipped_anvil", "damaged_anvil", "dragon_egg", "scaffolding",
           "pointed_dripstone", "suspicious_sand", "suspicious_gravel")


def check(W, spawn=None, verbose=True, boxes=None, report=None):
    blocks = load_blocks()
    problems = []
    states = [parse(p) for p in W.palette]
    # 1. nombres y propiedades
    for (name, props), raw in zip(states, W.palette):
        if name not in blocks:
            problems.append(f"no existe en 26.1.2: {raw}")
            continue
        valid = blocks[name][0]
        for k, v in props.items():
            if k not in valid:
                problems.append(f"propiedad {k} no existe: {raw}")
            elif v not in valid[k]:
                problems.append(f"valor {k}={v} no válido: {raw}")
        if name.endswith("_leaves") and props.get("persistent") != "true":
            problems.append(f"hojas sin persistent=true (se secan): {raw}")
    import numpy as np
    g = W.grid
    sy, sz, sx = g.shape
    names = [n for n, _ in states]

    def at(x, y, z):
        if 0 <= x < sx and 0 <= y < sy and 0 <= z < sz:
            return states[g[y, z, x]]
        return ("air", {})

    issues = {}
    ys, zs, xs = np.nonzero(g)
    for y, z, x in zip(ys.tolist(), zs.tolist(), xs.tolist()):
        name, props = states[g[y, z, x]]
        if name in ("air", "structure_void"):
            continue
        below = at(x, y - 1, z)
        wx, wy, wz = x + W.ox, y + W.oy, z + W.oz
        kind = None
        if name == "lantern":
            if props.get("hanging") == "true":
                if not supports_hanging(*at(x, y + 1, z)):
                    kind = "farol colgante sin apoyo arriba"
            elif not supports_top(*below):
                kind = "farol sin apoyo abajo"
        elif name in PLANTS:
            if below[0] not in SOIL:
                kind = f"planta sobre {below[0]}"
        elif name in ("wheat", "carrots", "potatoes", "beetroots"):
            if below[0] != "farmland":
                kind = "cultivo sin tierra de cultivo"
        elif name.endswith("_door"):
            if props.get("half") == "lower" and not supports_top(*below):
                kind = f"puerta sobre {below[0]}"
            if props.get("half") == "lower" and at(x, y + 1, z)[0] != name:
                kind = "puerta sin mitad de arriba"
        elif any(name.endswith(s) or name == s.strip("_") for s in NEEDS_TOP):
            if not supports_top(*below) and not (name.endswith("_carpet") and below[0] not in ("air", "water", "structure_void")):
                kind = f"{name} sin apoyo (abajo {below[0]})"
        elif name in GRAVITY:
            if below[0] in ("air", "water", "structure_void") or below[0].endswith(("_carpet", "torch", "lantern")) or below[0] in PLANTS:
                kind = "bloque con gravedad sobre aire"
        elif name == "water":
            for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1), (0, -1, 0)):
                n = at(x + dx, y + dy, z + dz)[0]
                if n in ("air", "structure_void") or n in PLANTS or n.endswith(("_carpet", "torch")) or n in ("wheat", "carrots", "potatoes"):
                    kind = f"agua que se escapa hacia {n}"
                    break
        elif name == "farmland":
            wet = False
            for dx in range(-4, 5):
                for dz in range(-4, 5):
                    for dy in (0, 1):
                        if at(x + dx, y + dy, z + dz)[0] == "water":
                            wet = True
            if not wet:
                kind = "tierra de cultivo sin agua (se seca)"
            if at(x, y + 1, z)[0] not in ("air", "wheat", "carrots", "potatoes", "beetroots"):
                kind = f"tierra de cultivo tapada por {at(x, y + 1, z)[0]} (se vuelve tierra)"
        if kind:
            issues.setdefault(kind, []).append((wx, wy, wz))
    for k, v in sorted(issues.items()):
        problems.append(f"{k}: {len(v)} (ej. {v[:3]})")
    # ---- conexiones de vallas, paneles y muros, y forma de escaleras (como las calcula el juego)
    import rules

    def getrule(x, y, z):
        return rules.parse(W.get(x, y, z))

    wrong = {}
    for y, z, x in zip(ys.tolist(), zs.tolist(), xs.tolist()):
        wx, wy, wz = x + W.ox, y + W.oy, z + W.oz
        cur = W.get(wx, wy, wz).replace("minecraft:", "")
        want = rules.connections(getrule, wx, wy, wz) or rules.stair_shape(getrule, wx, wy, wz)
        if want and want != cur:
            k = "escalera con forma incorrecta" if cur.split("[")[0].endswith("_stairs") else "valla/panel/muro mal conectado"
            wrong.setdefault(k, []).append((wx, wy, wz))
    for k, v in sorted(wrong.items()):
        problems.append(f"{k}: {len(v)} (ej. {v[:3]})")

    # ---- bloques flotantes: todo debe tocar (por caras) algo que llegue al fondo del mapa
    from collections import deque
    solid = (g != 0)
    keep = W.index.get("minecraft:structure_void")
    if keep is not None:
        solid &= (g != keep)
    seen = np.zeros_like(solid)
    q = deque()
    for zz, xx in zip(*np.nonzero(solid[0])):
        seen[0, zz, xx] = True
        q.append((0, zz, xx))
    while q:
        y, z, x = q.popleft()
        for dy, dz, dx in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
            ny, nz, nx = y + dy, z + dz, x + dx
            if 0 <= ny < sy and 0 <= nz < sz and 0 <= nx < sx and solid[ny, nz, nx] and not seen[ny, nz, nx]:
                seen[ny, nz, nx] = True
                q.append((ny, nz, nx))
    floating = np.argwhere(solid & ~seen)
    if len(floating):
        ex = [(int(x) + W.ox, int(y) + W.oy, int(z) + W.oz) for y, z, x in floating[:3]]
        problems.append(f"bloques flotantes (sin unión con el suelo): {len(floating)} (ej. {ex})")

    # ---- edificios: paredes sin huecos y tejado que cubra todo el interior
    for b in boxes or []:
        x1, z1, x2, z2, G = b["x1"], b["z1"], b["x2"], b["z2"], b["ground"]
        holes = []
        for y in range(G + 1, G + 7):
            for x in range(x1, x2 + 1):
                for z in range(z1, z2 + 1):
                    if (x in (x1, x2) or z in (z1, z2)) and at(x - W.ox, y - W.oy, z - W.oz)[0] == "air":
                        holes.append((x, y, z))
        if holes:
            problems.append(f"{b['module']}: hueco en la pared de la planta baja: {len(holes)} (ej. {holes[:3]})")
        wall_top = G + (10 if b["floors"] >= 2 else 6)
        sky = []
        for x in range(x1 + 1, x2):
            for z in range(z1 + 1, z2):
                if not any(at(x - W.ox, y - W.oy, z - W.oz)[0] != "air" for y in range(wall_top + 1, b["peak"] + 3)):
                    sky.append((x, z))
        if sky:
            problems.append(f"{b['module']}: tejado con huecos (se ve el cielo): {len(sky)} (ej. {sky[:3]})")

    # ---- módulos: choques entre ellos y bloques fuera de los límites
    for (a, b2), v in sorted((report or {}).get("conflicts", {}).items()):
        problems.append(f"choque: '{b2}' pisa bloques de '{a}': {len(v)} (ej. {v[:3]})")
    for m, v in sorted((report or {}).get("outside", {}).items()):
        problems.append(f"'{m}' intentó poner bloques fuera del mapa: {len(v)} (ej. {v[:3]})")
    for m, v in sorted((report or {}).get("ring", {}).items()):
        problems.append(f"'{m}' puso bloques fuera del pueblo (anillo del terreno): {len(v)} (ej. {v[:3]})")

    if spawn:
        x, y, z = int(spawn[0] // 1) - W.ox, int(spawn[1]) - W.oy, int(spawn[2] // 1) - W.oz
        if at(x, y, z)[0] != "air" or at(x, y + 1, z)[0] != "air" or not supports_top(*at(x, y - 1, z)):
            problems.append(f"el spawn no es seguro: pies {at(x, y, z)[0]}, cabeza {at(x, y + 1, z)[0]}, suelo {at(x, y - 1, z)[0]}")
    if verbose:
        print("revisión:", "sin problemas" if not problems else f"{len(problems)} problemas")
        for p in problems:
            print("  -", p)
    return problems


if __name__ == "__main__":
    import importlib.util
    sys.path.insert(0, os.path.join(HERE, "..", "lobbygen"))
    spec = importlib.util.spec_from_file_location("survivalgen", os.path.join(HERE, "gen.py"))
    sg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(sg)
    W = sg.main()
    boxes = [dict(b, ground=sg.G) for b in sg.BOXES]
    report = {"conflicts": sg.CONFLICTS, "outside": sg.OUTSIDE, "ring": sg.RING_SPILL}
    sys.exit(1 if check(W, W.markers.get("spawn"), boxes=boxes, report=report) else 0)
