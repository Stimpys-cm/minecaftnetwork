"""
Reglas de Minecraft que el juego aplica al actualizar bloques y que hay que dejar bien desde el principio,
porque el plugin pega el pueblo sin física (para no romper nada mientras se construye):

- Vallas, paneles de cristal, barrotes y muros: con qué lados se conectan.
- Escaleras: forma (recta, esquina interior o exterior) según las escaleras de alrededor.

polish() en gen.py las aplica y check.py comprueba que todo quedó igual a como lo calcularía el juego.
"""

DIRS = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}
CCW = {"north": "west", "west": "south", "south": "east", "east": "north"}   # giro a la izquierda
OPP = {"north": "south", "south": "north", "east": "west", "west": "east"}
WOODS = ("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "bamboo", "crimson", "warped", "pale_oak")


def parse(state):
    name = state.split("[")[0].replace("minecraft:", "")
    props = {}
    if "[" in state:
        for kv in state[state.index("[") + 1:-1].split(","):
            k, v = kv.split("=")
            props[k] = v
    return name, props


def build(name, props):
    if not props:
        return name
    return name + "[" + ",".join(f"{k}={v}" for k, v in props.items()) + "]"


def is_fence(n):
    return n.endswith("_fence") and not n.endswith("_fence_gate")


def is_wood_fence(n):
    return is_fence(n) and n != "nether_brick_fence"


def is_pane(n):
    return n.endswith("glass_pane") or n == "glass_pane" or n == "iron_bars"


def is_wall(n):
    return n.endswith("_wall") and not n.endswith("_wall_sign") and not n.endswith("_wall_banner") \
        and not n.endswith("_wall_torch") and not n.endswith("_wall_head") and not n.endswith("_wall_hanging_sign")


NOT_STURDY_SUFFIX = ("_fence", "_fence_gate", "_wall", "_slab", "_stairs", "_trapdoor", "_door", "_carpet", "_pane",
                     "lantern", "torch", "_banner", "_sign", "_button", "_pressure_plate", "_bed", "chain", "_rod",
                     "candle", "_pot", "_sapling", "_tulip", "_leaves", "iron_bars", "glass")
NOT_STURDY = {"air", "water", "lava", "structure_void", "lectern", "campfire", "composter", "cauldron", "water_cauldron",
              "anvil", "grindstone", "stonecutter", "enchanting_table", "cake", "decorated_pot", "farmland", "dirt_path",
              "chest", "leaf_litter", "moss_carpet", "flowering_azalea", "azalea", "short_grass", "fern", "bush",
              "dandelion", "poppy", "allium", "cornflower", "oxeye_daisy", "azure_bluet", "wildflowers", "wheat",
              "carrots", "potatoes", "ladder", "rail", "barrier", "melon", "pumpkin", "carved_pumpkin", "jack_o_lantern",
              "potted_flowering_azalea_bush", "bell", "lightning_rod", "end_rod", "scaffolding"}


def sturdy(name):
    """Cara completa y sólida en los lados (las vallas y paneles se pegan a ella)."""
    if name in NOT_STURDY or name.startswith("potted_"):
        return False
    return not name.endswith(NOT_STURDY_SUFFIX)


def gate_connects(nprops, d):
    """Una puerta de valla conecta si su eje es perpendicular a la dirección."""
    f = nprops.get("facing", "north")
    return (f in ("north", "south")) != (d in ("north", "south"))


def connections(get, x, y, z):
    """Estado correcto de valla/panel/muro en x, y, z. get(x, y, z) -> (nombre, props). None si no aplica."""
    name, props = get(x, y, z)
    if not (is_fence(name) or is_pane(name) or is_wall(name)):
        return None
    new = dict(props)
    sides = {}
    for d, (dx, dz) in DIRS.items():
        n, np_ = get(x + dx, y, z + dz)
        if is_fence(name):
            c = (is_wood_fence(name) and is_wood_fence(n)) or n == name or \
                (n.endswith("_fence_gate") and gate_connects(np_, d)) or sturdy(n)
        elif is_pane(name):
            c = is_pane(n) or is_wall(n) or sturdy(n) or n.endswith("glass")
        else:
            c = is_wall(n) or is_pane(n) or (n.endswith("_fence_gate") and gate_connects(np_, d)) or sturdy(n)
        sides[d] = c
    if is_wall(name):
        above, _ = get(x, y + 1, z)
        for d, c in sides.items():
            new[d] = ("tall" if (c and (sturdy(above) or is_wall(above))) else "low") if c else "none"
        straight = (sides["north"] and sides["south"] and not sides["east"] and not sides["west"]) or \
                   (sides["east"] and sides["west"] and not sides["north"] and not sides["south"])
        new["up"] = "false" if straight and above == "air" else "true"
    else:
        for d, c in sides.items():
            new[d] = "true" if c else "false"
    new.setdefault("waterlogged", "false")
    return build(name, new)


def stair_shape(get, x, y, z):
    """Forma correcta de una escalera (igual que StairBlock.getStairsShape del juego). None si no es escalera."""
    name, p = get(x, y, z)
    if not name.endswith("_stairs"):
        return None
    f, half = p.get("facing", "north"), p.get("half", "bottom")

    def stairs_at(dx, dz):
        n, q = get(x + dx, y, z + dz)
        return (n.endswith("_stairs"), q)

    def can_take(face):
        dx, dz = DIRS[face]
        ok, q = stairs_at(dx, dz)
        return not ok or q.get("facing") != f or q.get("half") != half

    shape = "straight"
    fx, fz = DIRS[f]
    ok, q = stairs_at(fx, fz)                       # delante (hacia donde mira)
    if ok and q.get("half") == half:
        d1 = q.get("facing")
        if (d1 in ("north", "south")) != (f in ("north", "south")) and can_take(OPP[d1]):
            shape = "outer_left" if d1 == CCW[f] else "outer_right"
    if shape == "straight":
        ok, q = stairs_at(-fx, -fz)                 # detrás
        if ok and q.get("half") == half:
            d2 = q.get("facing")
            if (d2 in ("north", "south")) != (f in ("north", "south")) and can_take(d2):
                shape = "inner_left" if d2 == CCW[f] else "inner_right"
    new = dict(p)
    new["shape"] = shape
    new.setdefault("waterlogged", "false")
    return build(name, new)
