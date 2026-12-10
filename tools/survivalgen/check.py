"""
Revisor del pueblo: busca lo que se rompe al construirse, con la primera actualización de bloques, o al jugar.

Cada problema sale con ID, módulo, coordenadas (x, y, z del mapa; y = altura absoluta del mapa, el suelo es
y=64), tipo, categoría, gravedad, arreglo recomendado y estado. Categorías:

- COMP  compatibilidad: bloques y propiedades que no existen en Minecraft 26.1.2 (el plugin pondría piedra).
- INT   integridad: apoyos (faroles, plantas, alfombras, puertas, escaleras de mano), gravedad, agua que se
        escapa, bloques flotantes, paredes con huecos, tejados que dejan ver el cielo.
- EST   estados: hojas que se secan, tierra de cultivo, conexiones de vallas/paneles/muros y forma de escaleras
        como las calcularía el juego (rules.py), camas y puertas con sus dos mitades.
- ORI   orientaciones: escaleras de mano pegadas a la pared correcta, camas, puertas con paso por los dos lados.
- COL   choques: un módulo que pisa bloques de otro.
- LIM   límites: bloques fuera del mapa o fuera del pueblo (anillo del terreno).
- ALT   alturas: suelos de los edificios a la altura del camino, todo por debajo del techo del mapa.
- LUZ   iluminación: suelo transitable sin luz de bloques (ahí podrían aparecer monstruos de noche).
- NAV   navegación: spawn seguro y mirando a la fuente, edificios, plantas altas, granja, mercado, mina y
        salidas alcanzables andando desde el spawn (audit.py).
- REN   rendimiento: tamaño del mapa, bloques a escribir y bloques con datos (informativo).

Gravedad: crítica, alta, media, baja, info. El revisor falla (código 1) si queda alguno crítico, alto o medio.

python tools/survivalgen/check.py      -> imprime el informe y escribe docs/survival/revision-pueblo.md
"""
import json
import math
import os
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, ".blocks-26.1.2.json")
URL = "https://raw.githubusercontent.com/misode/mcmeta/26.1.2-summary/blocks/data.min.json"
FAIL = ("crítica", "alta", "media")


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
                  "potted_", "_sapling", "_tulip", "ladder", "rail")
NONFULL = {"air", "water", "lava", "structure_void", "lectern", "campfire", "composter", "cauldron", "water_cauldron",
           "anvil", "grindstone", "stonecutter", "enchanting_table", "cake", "decorated_pot", "farmland", "dirt_path",
           "chest", "leaf_litter", "moss_carpet", "flowering_azalea", "azalea", "hay_block_x", "iron_chain"}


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


def supports_center(name, props):
    """Centro de la cara de arriba firme (farol o antorcha de pie): también vallas y muros."""
    return supports_top(name, props) or name.endswith(("_fence", "_wall")) or name in ("iron_chain",)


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


def side_sturdy(name):
    """Cara lateral entera (para escaleras de mano): bloque completo que no sea vidrio ni hojas."""
    return full(name) and not name.endswith(("_leaves", "glass")) and name not in ("glass",)


SOIL = ("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "moss_block", "podzol", "mud", "farmland", "muddy_mangrove_roots")
PLANTS = ("short_grass", "fern", "dandelion", "poppy", "pink_tulip", "allium", "cornflower", "oxeye_daisy", "azure_bluet",
          "bush", "wildflowers", "flowering_azalea", "azalea", "red_tulip", "orange_tulip", "white_tulip", "lily_of_the_valley",
          "tall_grass", "large_fern", "pink_petals", "sunflower", "rose_bush", "peony", "lilac")
NEEDS_TOP = ("_carpet", "_door", "_pressure_plate", "_banner", "cake", "leaf_litter", "lantern", "candle", "rail", "_bed")
GRAVITY = ("sand", "red_sand", "gravel", "anvil", "chipped_anvil", "damaged_anvil", "dragon_egg", "scaffolding",
           "pointed_dripstone", "suspicious_sand", "suspicious_gravel")
FACE = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}
BLOCK_ENTITY = ("chest", "barrel", "_sign", "_banner", "lectern", "_bed", "decorated_pot", "enchanting_table",
                "furnace", "blast_furnace", "smoker", "campfire", "chiseled_bookshelf", "_shulker_box", "brewing_stand",
                "beacon", "bell", "jukebox", "hopper", "dispenser", "dropper", "spawner", "_head", "_skull")

FIX = {
    "COMP": "Cambiar el bloque o la propiedad por uno válido en 26.1.2 (ver datos de misode/mcmeta).",
    "INT-apoyo": "Poner un bloque firme debajo/encima/detrás o quitar el bloque sin apoyo (función polish de gen.py).",
    "INT-gravedad": "Poner un bloque firme debajo o cambiarlo por uno sin gravedad.",
    "INT-agua": "Cerrar el agua con bloques sólidos en los lados y abajo.",
    "INT-flotante": "Unir el bloque al resto con un soporte o quitarlo.",
    "INT-pared": "Tapar el hueco de la pared de la planta baja.",
    "INT-tejado": "Completar el tejado sobre el interior.",
    "EST-hojas": "Poner persistent=true a las hojas.",
    "EST-cultivo": "Dejar agua a 4 bloques y aire encima de la tierra de cultivo.",
    "EST-conexion": "Recalcular conexiones con rules.py (lo hace polish).",
    "EST-escalera": "Recalcular la forma con rules.py (lo hace polish).",
    "EST-mitades": "Poner las dos mitades (puerta arriba/abajo, cama cabecera/pies) con la misma orientación.",
    "ORI-escalera-mano": "Pegar la escalera de mano a un bloque entero (facing = lado contrario a la pared).",
    "ORI-cofre": "Dejar libre el bloque de encima del cofre para que se pueda abrir.",
    "COL": "Mover uno de los dos módulos o recortar su caja para que no se pisen.",
    "LIM-mapa": "Mantener el módulo dentro del mapa (W en gen.py).",
    "LIM-anillo": "Mantener el módulo dentro del radio del pueblo (R_IN); el anillo es terreno que suaviza el plugin.",
    "ALT": "Poner el suelo del edificio en G+1 y la puerta en G+2.",
    "LUZ": "Añadir un farol cerca (garden_lamps en gen.py) para que la luz de bloques sea al menos 1.",
    "NAV": "Abrir el paso (quitar el bloque que tapa, añadir escalón o escalera de mano).",
}


class Report:
    def __init__(self, W, owner=None, modules=None):
        self.W = W
        self.owner = owner
        self.modules = modules
        self.items = []
        self.checked = []     # (categoría, qué se comprobó, cuántos elementos)

    def module_at(self, x, y, z):
        if self.owner is None:
            return "-"
        W = self.W
        if not W.inside(x, y, z):
            return "-"
        o = int(self.owner[y - W.oy, z - W.oz, x - W.ox])
        if o == 0 and W.inside(x, y - 1, z):
            o = int(self.owner[y - 1 - W.oy, z - W.oz, x - W.ox])   # celda de aire: módulo del suelo que pisa
        return self.modules[o]

    def add(self, cat, kind, sev, points, fix_key=None, module=None, note=""):
        """points: lista de (x, y, z). Se agrupa por módulo."""
        groups = {}
        for p in points or [None]:
            m = module or (self.module_at(*p) if p else "-")
            groups.setdefault(m, []).append(p)
        for m, pts in groups.items():
            pts = [p for p in pts if p]
            self.items.append({
                "id": None, "cat": cat, "module": m, "xyz": pts[0] if pts else None, "count": max(1, len(pts)),
                "examples": pts[:5], "type": kind, "severity": sev, "fix": FIX.get(fix_key or cat, ""),
                "status": "abierto" if sev in FAIL else ("informativo" if sev == "info" else "aceptado"),
                "note": note})

    def number(self):
        counters = {}
        for it in self.items:
            counters[it["cat"]] = counters.get(it["cat"], 0) + 1
            it["id"] = f"{it['cat']}-{counters[it['cat']]:03d}"

    def failing(self):
        return [it for it in self.items if it["severity"] in FAIL]


def check(W, spawn=None, verbose=True, boxes=None, report=None, extra=None):
    """
    Devuelve la lista de problemas que hacen fallar (texto). Con extra (dict) se hacen las comprobaciones de
    juego: owner/modules (dueños), farm, npcs, mine, ladders, fountain; y extra['report'] recibe el informe.
    """
    import numpy as np
    import rules
    import audit
    extra = extra or {}
    R = Report(W, extra.get("owner"), extra.get("modules"))
    blocks = load_blocks()
    states = [parse(p) for p in W.palette]
    g = W.grid
    sy, sz, sx = g.shape
    used = set(np.unique(g).tolist())

    def at(x, y, z):
        """En coordenadas del array."""
        if 0 <= x < sx and 0 <= y < sy and 0 <= z < sz:
            return states[g[y, z, x]]
        return ("air", {})

    def wat(x, y, z):
        """En coordenadas del mundo."""
        return at(x - W.ox, y - W.oy, z - W.oz)

    def where(pid):
        ys, zs, xs = np.nonzero(g == pid)
        return [(int(x) + W.ox, int(y) + W.oy, int(z) + W.oz) for y, z, x in zip(ys, zs, xs)]

    # ---- COMP: nombres y propiedades
    for pid, ((name, props), raw) in enumerate(zip(states, W.palette)):
        if pid not in used:
            continue
        if name not in blocks:
            R.add("COMP", f"no existe en 26.1.2: {raw}", "crítica", where(pid)[:50])
            continue
        valid = blocks[name][0]
        for k, v in props.items():
            if k not in valid:
                R.add("COMP", f"propiedad {k} no existe: {raw}", "crítica", where(pid)[:50])
            elif v not in valid[k]:
                R.add("COMP", f"valor {k}={v} no válido: {raw}", "crítica", where(pid)[:50])
        if name.endswith("_leaves") and props.get("persistent") != "true":
            R.add("EST", f"hojas sin persistent=true (se secan): {raw}", "alta", where(pid)[:50], "EST-hojas")
    R.checked.append(("COMP", "nombres y propiedades de la paleta contra los datos de 26.1.2", len(used)))

    # ---- INT / EST / ORI por bloque
    issues = {}

    def flag(cat, kind, sev, fix, p):
        issues.setdefault((cat, kind, sev, fix), []).append(p)

    ys, zs, xs = np.nonzero(g)
    n_checked = 0
    for y, z, x in zip(ys.tolist(), zs.tolist(), xs.tolist()):
        name, props = states[g[y, z, x]]
        if name in ("air", "structure_void"):
            continue
        n_checked += 1
        below = at(x, y - 1, z)
        p = (x + W.ox, y + W.oy, z + W.oz)
        if name == "lantern":
            if props.get("hanging") == "true":
                if not supports_hanging(*at(x, y + 1, z)):
                    flag("INT", "farol colgante sin apoyo arriba", "alta", "INT-apoyo", p)
            elif not supports_center(*below):
                flag("INT", "farol de pie sin apoyo abajo", "alta", "INT-apoyo", p)
        elif name in PLANTS:
            if below[0] not in SOIL:
                flag("INT", f"planta sobre {below[0]}", "alta", "INT-apoyo", p)
        elif name in ("wheat", "carrots", "potatoes", "beetroots"):
            if below[0] != "farmland":
                flag("INT", "cultivo sin tierra de cultivo", "alta", "INT-apoyo", p)
        elif name.endswith("_door"):
            if props.get("half") == "lower":
                if not supports_top(*below):
                    flag("INT", f"puerta sobre {below[0]}", "alta", "INT-apoyo", p)
                up = at(x, y + 1, z)
                if up[0] != name or up[1].get("half") != "upper" or up[1].get("facing") != props.get("facing"):
                    flag("EST", "puerta sin su mitad de arriba igual", "alta", "EST-mitades", p)
        elif name.endswith("_bed"):
            f = props.get("facing")
            dx, dz = FACE[f]
            other = (x - dx, z - dz) if props.get("part") == "head" else (x + dx, z + dz)
            o = at(other[0], y, other[1])
            if o[0] != name or o[1].get("facing") != f or o[1].get("part") == props.get("part"):
                flag("EST", "cama sin su otra mitad", "alta", "EST-mitades", p)
            if not supports_top(*below) and below[0] not in ("air",) and False:
                pass
        elif name == "ladder":
            dx, dz = FACE[props["facing"]]
            wall = at(x - dx, y, z - dz)
            if not side_sturdy(wall[0]):
                flag("ORI", f"escalera de mano sin pared detrás ({wall[0]})", "alta", "ORI-escalera-mano", p)
        elif name in ("chest", "trapped_chest"):
            up = at(x, y + 1, z)
            if full(up[0]) and not up[0].endswith(("_leaves", "glass")):
                flag("ORI", "cofre que no se puede abrir (bloque encima)", "media", "ORI-cofre", p)
        elif any(name.endswith(s) or name == s.strip("_") for s in NEEDS_TOP):
            if not supports_top(*below) and not (name.endswith("_carpet") and below[0] not in ("air", "water", "structure_void")):
                if not (name.endswith("_bed") and supports_top(*below)):
                    flag("INT", f"{name} sin apoyo (abajo {below[0]})", "alta", "INT-apoyo", p)
        elif name in GRAVITY:
            if below[0] in ("air", "water", "structure_void") or below[0].endswith(("_carpet", "torch", "lantern")) or below[0] in PLANTS:
                flag("INT", "bloque con gravedad sobre aire", "alta", "INT-gravedad", p)
        elif name == "water":
            for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1), (0, -1, 0)):
                n = at(x + dx, y + dy, z + dz)[0]
                if n in ("air", "structure_void") or n in PLANTS or n.endswith(("_carpet", "torch")) or n in ("wheat", "carrots", "potatoes"):
                    flag("INT", f"agua que se escapa hacia {n}", "alta", "INT-agua", p)
                    break
        elif name == "farmland":
            wet = any(at(x + dx, y + dy, z + dz)[0] == "water" for dx in range(-4, 5) for dz in range(-4, 5) for dy in (0, 1))
            if not wet:
                flag("EST", "tierra de cultivo sin agua (se seca)", "alta", "EST-cultivo", p)
            if at(x, y + 1, z)[0] not in ("air", "wheat", "carrots", "potatoes", "beetroots"):
                flag("EST", f"tierra de cultivo tapada por {at(x, y + 1, z)[0]} (se vuelve tierra)", "alta", "EST-cultivo", p)
    for (cat, kind, sev, fix), pts in sorted(issues.items()):
        R.add(cat, kind, sev, pts, fix)
    R.checked.append(("INT", "apoyos, gravedad, agua y cultivos bloque a bloque", n_checked))
    R.checked.append(("EST", "mitades de puertas y camas, hojas, tierra de cultivo", n_checked))
    R.checked.append(("ORI", "escaleras de mano contra su pared, cofres que se puedan abrir", n_checked))

    # ---- EST: conexiones y forma de escaleras (como las calcula el juego)
    def getrule(x, y, z):
        return rules.parse(W.get(x, y, z))

    wrong = {}
    n_rules = 0
    for y, z, x in zip(ys.tolist(), zs.tolist(), xs.tolist()):
        wx, wy, wz = x + W.ox, y + W.oy, z + W.oz
        cur = W.get(wx, wy, wz).replace("minecraft:", "")
        want = rules.connections(getrule, wx, wy, wz) or rules.stair_shape(getrule, wx, wy, wz)
        if want is not None:
            n_rules += 1
        if want and want != cur:
            stairs = cur.split("[")[0].endswith("_stairs")
            k = ("escalera con forma incorrecta", "EST-escalera") if stairs else ("valla/panel/muro mal conectado", "EST-conexion")
            wrong.setdefault(k, []).append((wx, wy, wz))
    for (k, fix), v in sorted(wrong.items()):
        R.add("EST", k, "media", v, fix)
    R.checked.append(("EST", "conexiones de vallas/paneles/muros y forma de escaleras (rules.py)", n_rules))

    # ---- INT: bloques flotantes
    from collections import deque
    solid = (g != 0)
    keep = W.index.get("minecraft:structure_void")
    if keep is not None:
        solid &= (g != keep)
    for pid, (n, _) in enumerate(states):
        if n == "light":
            solid &= (g != pid)      # el bloque de luz no necesita apoyo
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
        R.add("INT", "bloque flotante (sin unión con el suelo)", "alta",
              [(int(x) + W.ox, int(y) + W.oy, int(z) + W.oz) for y, z, x in floating], "INT-flotante")
    R.checked.append(("INT", "bloques flotantes (unión por caras con el fondo del mapa)", int(solid.sum())))

    # ---- INT / ALT: edificios
    G = extra.get("ground", 64)
    for b in boxes or []:
        x1, z1, x2, z2, Gb = b["x1"], b["z1"], b["x2"], b["z2"], b["ground"]
        holes = [(x, y, z) for y in range(Gb + 1, Gb + 7) for x in range(x1, x2 + 1) for z in range(z1, z2 + 1)
                 if (x in (x1, x2) or z in (z1, z2)) and wat(x, y, z)[0] == "air"]
        if holes:
            R.add("INT", "hueco en la pared de la planta baja", "alta", holes, "INT-pared", module=b["module"])
        wall_top = Gb + (10 if b["floors"] >= 2 else 6)
        sky = [(x, b["peak"], z) for x in range(x1 + 1, x2) for z in range(z1 + 1, z2)
               if not any(wat(x, y, z)[0] != "air" for y in range(wall_top + 1, b["peak"] + 3))]
        if sky:
            R.add("INT", "tejado con huecos (se ve el cielo)", "alta", sky, "INT-tejado", module=b["module"])
        floor = [(x, Gb + 1, z) for x in range(x1 + 1, x2) for z in range(z1 + 1, z2)
                 if not supports_top(*wat(x, Gb + 1, z))]
        if floor:
            R.add("ALT", "suelo de la planta baja que no está en G+1", "media", floor, "ALT", module=b["module"])
        if b["peak"] >= W.oy + W.sy - 1:
            R.add("ALT", "el tejado toca el techo del mapa", "alta", [(x1, b["peak"], z1)], "ALT", module=b["module"])
    R.checked.append(("INT", "paredes de la planta baja y tejados de cada edificio", len(boxes or [])))
    R.checked.append(("ALT", "suelos en G+1 y tejados por debajo del techo del mapa", len(boxes or [])))

    # ---- COL / LIM
    for (a, b2), v in sorted((report or {}).get("conflicts", {}).items()):
        R.add("COL", f"'{b2}' pisa bloques de '{a}'", "alta", v, module=b2)
    for m, v in sorted((report or {}).get("outside", {}).items()):
        R.add("LIM", "bloques fuera del mapa", "alta", v, "LIM-mapa", module=m)
    for m, v in sorted((report or {}).get("ring", {}).items()):
        R.add("LIM", "bloques fuera del pueblo (anillo del terreno)", "alta", v, "LIM-anillo", module=m)
    R.checked.append(("COL", "dueño de cada bloque: ningún módulo pisa a otro (salvo el suelo base)", len(extra.get("modules") or [])))
    R.checked.append(("LIM", "nada fuera del mapa ni en el anillo de terreno", len(extra.get("modules") or [])))

    # ---- juego: navegación, luz
    T = audit.tables(W)
    if spawn:
        sxw, syw, szw = int(math.floor(spawn[0])), int(spawn[1]), int(math.floor(spawn[2]))
        feet, head, ground = wat(sxw, syw, szw), wat(sxw, syw + 1, szw), wat(sxw, syw - 1, szw)
        if feet[0] != "air" or head[0] != "air" or not supports_top(*ground):
            R.add("NAV", f"spawn no seguro: pies {feet[0]}, cabeza {head[0]}, suelo {ground[0]}", "crítica",
                  [(sxw, syw, szw)], "NAV")
        blocked = [(sxw + dx, syw + dy, szw + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1) for dy in (0, 1)
                   if wat(sxw + dx, syw + dy, szw + dz)[0] != "air"]
        if blocked:
            R.add("NAV", "spawn sin despejar (algo en el 3×3 alrededor)", "media", blocked, "NAV")
        fx, fz = extra.get("fountain", (0.5, 0.5))
        yaw = math.radians(spawn[3])
        dirx, dirz = -math.sin(yaw), math.cos(yaw)
        vx, vz = fx - spawn[0], fz - spawn[2]
        cos = (dirx * vx + dirz * vz) / max(1e-9, math.hypot(vx, vz))
        if cos < math.cos(math.radians(20)):
            R.add("NAV", f"el spawn no mira a la fuente (desvío {math.degrees(math.acos(max(-1, min(1, cos)))):.0f}°)",
                  "media", [(sxw, syw, szw)], "NAV")
        # línea de vista desde los ojos hasta el tronco del árbol de la fuente
        ex, ey, ez = spawn[0], syw + 1.62, spawn[2]
        tx, ty, tz = fx, extra.get("fountain_y", G + 4.5), fz
        hit = None
        for k in range(1, 400):
            t = k / 400
            px, py, pz = ex + (tx - ex) * t, ey + (ty - ey) * t, ez + (tz - ez) * t
            c = (int(math.floor(px)), int(math.floor(py)), int(math.floor(pz)))
            n = wat(*c)[0]
            if n not in ("air", "water") and not n.endswith(("_carpet",)):
                hit = (c, n)
                break
        if hit and math.hypot(hit[0][0] + 0.5 - fx, hit[0][2] + 0.5 - fz) > 4.8:
            R.add("NAV", f"algo tapa la vista de la fuente desde el spawn ({hit[1]})", "baja", [hit[0]], "NAV")
        R.checked.append(("NAV", "spawn: suelo, 2 de alto, 3×3 libre, mirando a la fuente y con la fuente a la vista", 1))

        reach = audit.navegacion(W, T, (sxw, syw, szw))
        n_reach = int(reach.sum())

        def ok(x, y, z):
            return W.inside(x, y, z) and bool(reach[y - W.oy, z - W.oz, x - W.ox])

        # puertas: celda de fuera y de dentro alcanzables
        doors = 0
        for pid, (name, props) in enumerate(states):
            if not name.endswith("_door") or props.get("half") != "lower" or pid not in used:
                continue
            for (x, y, z) in where(pid):
                doors += 1
                dx, dz = FACE[props["facing"]]
                if not (ok(x + dx, y, z + dz) and ok(x - dx, y, z - dz) and ok(x, y, z)):
                    R.add("NAV", "puerta sin paso por los dos lados", "alta", [(x, y, z)], "NAV")
        R.checked.append(("NAV", "puertas con paso desde fuera y hacia dentro", doors))
        # interiores: planta baja y planta alta alcanzables y con sitio
        S, _ = audit.standable(W, T)
        for b in boxes or []:
            x1, z1, x2, z2, Gb = b["x1"], b["z1"], b["x2"], b["z2"], b["ground"]
            floors = [Gb + 2] + ([Gb + 7] if b["floors"] >= 2 else [])
            for fy in floors:
                iy = fy - W.oy
                cells = S[iy, z1 + 1 - W.oz:z2 - W.oz, x1 + 1 - W.ox:x2 - W.ox]
                rr = reach[iy, z1 + 1 - W.oz:z2 - W.oz, x1 + 1 - W.ox:x2 - W.ox]
                label = "planta baja" if fy == Gb + 2 else "planta alta"
                if int(rr.sum()) == 0:
                    R.add("NAV", f"{label} no se puede alcanzar", "alta", [(x1 + 1, fy, z1 + 1)], "NAV", module=b["module"])
                elif int(cells.sum()) < 12:
                    R.add("NAV", f"{label} con poco sitio para moverse ({int(cells.sum())} celdas)", "media",
                          [(x1 + 1, fy, z1 + 1)], "NAV", module=b["module"])
                elif int(rr.sum()) < int(cells.sum()):
                    R.add("NAV", f"{label}: {int(cells.sum()) - int(rr.sum())} de {int(cells.sum())} celdas no se alcanzan "
                                 f"(rincones tras muebles)", "info", [(x1 + 1, fy, z1 + 1)], "NAV", module=b["module"])
        R.checked.append(("NAV", "plantas baja y alta de cada edificio alcanzables y con sitio", len(boxes or [])))
        # granja, mercado, salidas
        farm = extra.get("farm")
        if farm:
            fx1, fz1, fx2, fz2 = farm
            n = sum(ok(x, G + 1, z) for x in range(fx1, fx2 + 1) for z in range(fz1, fz2 + 1))
            if n == 0:
                R.add("NAV", "no se puede entrar a la granja", "alta", [(fx1, G + 1, fz1)], "NAV", module="granja")
            R.checked.append(("NAV", f"granja: {n} celdas de cultivo alcanzables", 1))
        for npc in extra.get("npcs", []):
            nx, ny, nz = int(math.floor(npc["pos"][0])), int(npc["pos"][1]), int(math.floor(npc["pos"][2]))
            near = [(nx + dx, ny + dy, nz + dz) for dx in range(-3, 4) for dz in range(-3, 4) for dy in (-1, 0, 1)]
            if not any(ok(*p) for p in near):
                R.add("NAV", f"no se llega al personaje '{npc['type']}' (a menos de 3 bloques)", "alta", [(nx, ny, nz)], "NAV",
                      module="mercado")
        R.checked.append(("NAV", "personajes (comerciante) a menos de 3 bloques de un sitio alcanzable", len(extra.get("npcs", []))))
        exits = 0
        for (dx, dz) in FACE.values():
            r = extra.get("radius", 50) - 2
            x, z = dx * r, dz * r
            exits += 1
            if not any(ok(x + a * abs(dz), y, z + a * abs(dx)) for a in range(-3, 4) for y in (G + 1, G + 2)):
                R.add("NAV", "salida del pueblo cortada", "alta", [(x, G + 1, z)], "NAV", module="caminos")
        R.checked.append(("NAV", "las cuatro salidas del pueblo alcanzables", exits))
        # mina: el plugin pone la escalera de mano desde la sala hasta el piso de la caseta (sx, G+1, sz) con
        # pared al norte; se comprueba la pared, que se llega a la boca y que se baja
        mine = extra.get("mine") or {}
        if "shaft" in mine:
            mx, mz = mine["shaft"]
            wall = wat(mx, G + 1, mz - 1)
            if not side_sturdy(wall[0]):
                R.add("ORI", f"la escalera de mano de la mina no tendría pared arriba ({wall[0]})", "alta",
                      [(mx, G + 1, mz - 1)], "ORI-escalera-mano", module="caseta-mina")
            mouth = [(mx + dx, G + 2, mz + dz) for (dx, dz) in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1))]
            if not any(ok(*p) for p in mouth):
                R.add("NAV", "no se llega a la boca del pozo de la mina", "alta", [(mx, G + 2, mz)], "NAV", module="caseta-mina")
            head = [wat(mx, G + 2, mz)[0], wat(mx, G + 3, mz)[0]]
            if any(h != "air" for h in head):
                R.add("NAV", f"la boca del pozo de la mina está tapada ({head})", "alta", [(mx, G + 2, mz)], "NAV", module="caseta-mina")
            R.checked.append(("NAV", "mina: pared para la escalera de mano, boca libre y alcanzable", 1))
        # ---- LUZ
        level = audit.luz(W, T)
        dark = audit.spawnable(W, T, level)
        rad = extra.get("radius", 50)
        yy, zz, xx = np.nonzero(dark)
        walk, roof = [], []
        for y, z, x in zip(yy.tolist(), zz.tolist(), xx.tolist()):
            p = (x + W.ox, y + W.oy, z + W.oz)
            if math.hypot(p[0], p[2]) > rad:
                continue
            (walk if reach[y, z, x] else roof).append(p)
        if walk:
            R.add("LUZ", "suelo transitable sin luz de bloques", "media", walk, "LUZ")
        if roof:
            R.add("LUZ", "sitio oscuro donde no se llega andando (tejados, copas de árboles)", "info", roof, "LUZ",
                  note="Ahí no se puede poner un farol sin cambiar el diseño. VillageGuard.onSpawn cancela la aparición "
                       "natural de monstruos dentro del pueblo.")
        lit = int(((level > 0) & reach).sum())
        R.checked.append(("LUZ", f"luz de bloques en las {n_reach} celdas transitables ({lit} con luz)", n_reach))
        extra["reach"] = reach
        extra["level"] = level

    # ---- REN (informativo)
    non_air = int(((g != 0) & (g != (keep if keep is not None else -1))).sum())
    be = sum(int((g == pid).sum()) for pid, (n, _) in enumerate(states)
             if pid in used and (n.endswith(BLOCK_ENTITY) or n in BLOCK_ENTITY))
    lights = int((T["emit"][g] > 0).sum())
    R.add("REN", f"mapa {W.sx}×{W.sy}×{W.sz}: {non_air} bloques no aire, {len(W.palette)} estados, "
                 f"{be} bloques con datos, {lights} fuentes de luz", "info", [], module="(todo)")
    R.checked.append(("REN", "tamaño y contenido del mapa", 1))

    R.number()
    extra["report"] = R
    problems = [f"{it['id']} [{it['severity']}] {it['module']}: {it['type']}: {it['count']} (ej. {it['examples'][:3]})"
                for it in R.failing()]
    if verbose:
        print("revisión:", "sin problemas" if not problems else f"{len(problems)} problemas")
        for p in problems:
            print("  -", p)
        for it in R.items:
            if it["severity"] not in FAIL:
                print(f"  · {it['id']} [{it['severity']}] {it['module']}: {it['type']} ({it['count']})")
    return problems


def write_markdown(R, path, modules, title="Revisión automática del pueblo (check.py)"):
    lines = [f"# {title}", "",
             "Generado por `tools/survivalgen/check.py` sobre el mapa que se pega en el mundo. Coordenadas del mapa: "
             "x y z relativas al centro de la plaza, y absoluta (el suelo del pueblo es y=64; el plugin lo sube o "
             "baja a la altura del terreno real).", ""]
    fail = R.failing()
    lines += [f"**Resultado: {'APROBADO' if not fail else 'NO APROBADO'}** — {len(fail)} errores que hacen fallar, "
              f"{sum(1 for i in R.items if i['severity'] == 'baja')} avisos bajos, "
              f"{sum(1 for i in R.items if i['severity'] == 'info')} notas.", ""]
    lines += ["## Errores y avisos", "",
              "| ID | Módulo | XYZ (ejemplo) | Cantidad | Tipo | Gravedad | Arreglo recomendado | Estado |",
              "|---|---|---|---|---|---|---|---|"]
    for it in R.items:
        xyz = ", ".join(map(str, it["xyz"])) if it["xyz"] else "-"
        note = f" {it['note']}" if it["note"] else ""
        lines.append(f"| {it['id']} | {it['module']} | {xyz} | {it['count']} | {it['type']} | {it['severity']} | "
                     f"{it['fix']}{note} | {it['status']} |")
    lines += ["", "## Qué se comprobó", "", "| Categoría | Comprobación | Elementos |", "|---|---|---|"]
    for cat, what, n in R.checked:
        lines.append(f"| {cat} | {what} | {n} |")
    lines += ["", "## Resultado por módulo", "", "| Módulo | Errores | Avisos | Resultado |", "|---|---|---|---|"]
    for m in modules:
        if m == "(vacío)":
            continue
        e = sum(1 for i in R.items if i["module"] == m and i["severity"] in FAIL)
        a = sum(1 for i in R.items if i["module"] == m and i["severity"] not in FAIL)
        lines.append(f"| {m} | {e} | {a} | {'correcto' if e == 0 else 'con errores'} |")
    lines.append("")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


def run(sg, W, verbose=True):
    """Revisión completa con todos los datos del generador (lo usan check.py y plano.py)."""
    extra = {"owner": sg.OWNER, "modules": sg.MODULES, "farm": sg.FARM, "npcs": sg.NPCS, "mine": sg.MINE,
             "radius": sg.R_IN, "ground": sg.G, "fountain": (0.5, 0.5), "fountain_y": sg.G + 4.5}
    boxes = [dict(b, ground=sg.G) for b in sg.BOXES]
    report = {"conflicts": sg.CONFLICTS, "outside": sg.OUTSIDE, "ring": sg.RING_SPILL}
    problems = check(W, W.markers.get("spawn"), verbose=verbose, boxes=boxes, report=report, extra=extra)
    return problems, extra


def load_generator():
    import importlib.util
    sys.path.insert(0, os.path.join(HERE, "..", "lobbygen"))
    sys.path.insert(0, HERE)
    spec = importlib.util.spec_from_file_location("survivalgen", os.path.join(HERE, "gen.py"))
    sg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(sg)
    return sg


if __name__ == "__main__":
    sg = load_generator()
    W = sg.main()
    problems, extra = run(sg, W)
    out = os.path.join(HERE, "..", "..", "docs", "survival", "revision-pueblo.md")
    write_markdown(extra["report"], out, sg.MODULES)
    print("informe:", os.path.normpath(out))
    sys.exit(1 if problems else 0)
