"""
Texturas de los objetos de Botanic Survival (herramientas, esencias y accesorios) para el paquete de recursos.

Los objetos llevan custom_model_data "botanic:<id>" (ver Tools.java e Items.java). Aquí se dibuja cada textura
de 16x16 en pixel art y se escriben:
  - assets/botanic/textures/item/<nombre>.png y assets/botanic/models/item/<nombre>.json
  - assets/minecraft/items/<objeto base>.json: elige el modelo según custom_model_data y, si no es nuestro,
    usa el modelo normal de Minecraft (sin el paquete se ve el objeto de siempre).

Si existe texturas/<nombre>.png (16x16, por ejemplo las de Grok de 2026-12-12) se usa esa en vez de la dibujada aquí.
Lo usa build_pack.py; también se puede correr solo para ver la vista previa: python tools/resourcepack/items.py
"""
from __future__ import annotations

import io
import json
import math
import os

from PIL import Image, ImageDraw

# ---------------------------------------------------------------- formas de las herramientas
# H = cabeza, h = sombra de la cabeza, A = gema esmeralda, W/w = mango (madera clara/oscura)
SHAPES = {
    "martillo": [
        "................",
        ".........HHH....",
        "........HhhhH...",
        ".......HhhhhhH..",
        "......HhhAhhhH..",
        ".......HhhhhH...",
        "......WHhhhH....",
        ".....Ww.HHH.....",
        "....Ww..........",
        "...Ww...........",
        "..Ww............",
        ".Ww.............",
        "Ww..............",
        "w...............",
        "................",
        "................",
    ],
    "pala": [
        "................",
        "...........HHH..",
        "..........HhhhH.",
        ".........HhhAhH.",
        "..........HhhH..",
        ".........WHHH...",
        "........Ww......",
        ".......Ww.......",
        "......Ww........",
        ".....Ww.........",
        "....Ww..........",
        "...Ww...........",
        "..Ww............",
        ".Ww.............",
        ".w..............",
        "................",
    ],
    "hacha": [
        "................",
        "........HHH.....",
        ".......HhhhH....",
        "......HhhhhhH...",
        "......HhAhhWH...",
        ".......HhhWw....",
        "........HWw.....",
        ".......Ww.......",
        "......Ww........",
        ".....Ww.........",
        "....Ww..........",
        "...Ww...........",
        "..Ww............",
        ".Ww.............",
        ".w..............",
        "................",
    ],
    "azada": [
        "................",
        "..........HHHH..",
        ".........HhhhH..",
        "..........HAWw..",
        "...........Ww...",
        "..........Ww....",
        ".........Ww.....",
        "........Ww......",
        ".......Ww.......",
        "......Ww........",
        ".....Ww.........",
        "....Ww..........",
        "...Ww...........",
        "..Ww............",
        "..w.............",
        "................",
    ],
    "varita": [
        "................",
        "............HH..",
        "...........HAAH.",
        "...........HAhH.",
        "............HH..",
        "...........Ww...",
        "..........Ww....",
        ".........Ww.....",
        "........Ww......",
        ".......Ww.......",
        "......Ww........",
        ".....Ww.........",
        "....Ww..........",
        "...Ww...........",
        "...w............",
        "................",
    ],
}

TIERS = {
    1: {"H": "#E2E2DC", "h": "#A3A39C"},   # hierro
    2: {"H": "#9BF0E6", "h": "#36B4A8"},   # diamante
    3: {"H": "#6B5F66", "h": "#3D3439"},   # netherita
}
WOOD = {"W": "#A0703F", "w": "#6B4423"}
GEM = "#3FA36B"
OUTLINE = (24, 20, 18, 255)

# ---------------------------------------------------------------- esencias y accesorios
ESSENCES = {
    "piedra": ("#C9C9C9", "#6F6F6F"),
    "bosque": ("#7BD88F", "#2E5E3A"),
    "cosecha": ("#F2D35B", "#A6781F"),
    "mar": ("#7FE0F0", "#1F7C93"),
    "sombra": ("#B488E0", "#4A2A6B"),
    "estrella": ("#FFF3A6", "#E0A12A"),
}

# símbolo 5x5 dentro del colgante (1 = color claro)
SYMBOLS = {
    "amuleto-minero": ["11111", "00100", "00100", "00100", "00100"],   # pico
    "pluma-viento": ["00011", "00110", "01100", "11000", "10000"],     # pluma
    "ojo-noche": ["01110", "10001", "10101", "10001", "01110"],        # ojo
    "concha-mar": ["10101", "10101", "11111", "01110", "00100"],       # concha
    "corazon-raiz": ["01010", "11111", "11111", "01110", "00100"],     # corazón
    "trebol": ["01010", "11011", "00100", "11011", "01010"],           # trébol
}
ACCESSORY_COLORS = {
    "amuleto-minero": ("#B8B8B8", "#5B5B5B"),
    "pluma-viento": ("#9BE3A8", "#2E7A45"),
    "ojo-noche": ("#C9A2F0", "#4A2A6B"),
    "concha-mar": ("#9EE8F2", "#1F7C93"),
    "corazon-raiz": ("#F07A7A", "#8E2323"),
    "trebol": ("#7BD88F", "#1F5A2E"),
}
CHAIN = ("#E8C15A", "#9C7A22")


def rgb(h: str):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def outline(img: Image.Image) -> Image.Image:
    """Borde oscuro de 1 píxel alrededor de lo dibujado (se lee mejor en el inventario)."""
    px = img.load()
    out = img.copy()
    op = out.load()
    w, h = img.size
    for y in range(h):
        for x in range(w):
            if px[x, y][3] != 0:
                continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and px[nx, ny][3] != 0 and px[nx, ny] != OUTLINE:
                    op[x, y] = OUTLINE
                    break
    return out


def tool(name: str, tier: int) -> Image.Image:
    colors = dict(WOOD)
    colors.update(TIERS[tier] if name != "varita" else {"H": "#F2D35B", "h": "#A6781F"})
    colors["A"] = GEM if name != "varita" else "#7BD88F"
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for y, row in enumerate(SHAPES[name]):
        for x, c in enumerate(row):
            if c in colors:
                px[x, y] = rgb(colors[c]) + (255,)
    return outline(img)


def essence(name: str) -> Image.Image:
    light, dark = (rgb(c) for c in ESSENCES[name])
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    if name == "estrella":
        d = ImageDraw.Draw(img)
        pts = []
        for i in range(10):
            r = 7 if i % 2 == 0 else 3
            a = -math.pi / 2 + i * math.pi / 5
            pts.append((7.5 + r * math.cos(a), 8 + r * math.sin(a)))
        d.polygon(pts, fill=dark + (255,))
        inner = [(7.5 + (x - 7.5) * 0.6, 8 + (y - 8) * 0.6 - 0.5) for x, y in pts]
        d.polygon(inner, fill=light + (255,))
        px[6, 6] = (255, 255, 255, 255)
        return outline(img)
    # gema redonda: rim oscuro, cuerpo con degradado, brillo arriba a la izquierda
    cx, cy, r = 7.5, 8.0, 5.6
    for y in range(16):
        for x in range(16):
            dist = math.hypot(x - cx, y - cy)
            if dist > r:
                continue
            t = max(0.0, min(1.0, ((x - cx) + (y - cy)) / (2 * r) + 0.5))
            c = tuple(round(light[i] * (1 - t) + dark[i] * t) for i in range(3))
            if dist > r - 1.1:
                c = tuple(round(v * 0.7) for v in dark)
            px[x, y] = c + (255,)
    for (x, y) in ((5, 5), (6, 5), (5, 6)):
        px[x, y] = (255, 255, 255, 230)
    return outline(img)


def accessory(name: str) -> Image.Image:
    light, dark = (rgb(c) for c in ACCESSORY_COLORS[name])
    gold, gold_dark = (rgb(c) for c in CHAIN)
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    # cadena en V
    for i in range(6):
        px[2 + i, 1 + i] = (gold if i % 2 == 0 else gold_dark) + (255,)
        px[13 - i, 1 + i] = (gold if i % 2 == 0 else gold_dark) + (255,)
    # colgante redondo
    cx, cy, r = 7.5, 10.5, 4.6
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - cx, y - cy)
            if d <= r:
                px[x, y] = (gold_dark if d > r - 1 else dark) + (255,)
    # símbolo
    for j, row in enumerate(SYMBOLS[name]):
        for i, v in enumerate(row):
            if v == "1":
                px[5 + i, 8 + j] = light + (255,)
    return outline(img)


# ---------------------------------------------------------------- efectivo (Cash.java): monedas y billetes
DIGITS = {
    "0": ["111", "101", "101", "101", "111"], "1": ["010", "110", "010", "010", "111"],
    "2": ["111", "001", "111", "100", "111"], "5": ["111", "100", "111", "001", "111"],
    "K": ["101", "101", "110", "101", "101"],
}
BILL_COLORS = {   # claro, oscuro (colores parecidos a los billetes mexicanos)
    20: ("#7FE0D0", "#1F7A6B"), 50: ("#FF9AD5", "#8E2A63"), 100: ("#FF8A7A", "#8E2D23"),
    200: ("#7BD88F", "#1F5A2E"), 500: ("#7FB2FF", "#24407A"), 1000: ("#C9A4FF", "#4B2A80"),
}
COINS = [1, 2, 5, 10]
BILLS = [20, 50, 100, 200, 500, 1000]


def draw_number(px, text: str, x0: int, y0: int, color):
    x = x0
    for ch in text:
        for j, row in enumerate(DIGITS[ch]):
            for i, v in enumerate(row):
                if v == "1":
                    px[x + i, y0 + j] = color
        x += 4


def bill(value: int) -> Image.Image:
    light, dark = (rgb(c) for c in BILL_COLORS[value])
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for y in range(3, 13):
        for x in range(0, 16):
            edge = y in (3, 12) or x in (0, 15)
            px[x, y] = (dark if edge else tuple(round(v * 0.92 + 255 * 0.08) for v in light)) + (255,)
    label = "1K" if value == 1000 else str(value)
    width = len(label) * 4 - 1
    if len(label) < 3:   # sello ovalado a la izquierda (en los de 3 cifras no cabe)
        for y in range(5, 11):
            for x in range(2, 6):
                if ((x - 3.5) / 2.2) ** 2 + ((y - 7.5) / 3.0) ** 2 <= 1:
                    px[x, y] = dark + (255,)
        px[3, 6] = light + (255,)
        draw_number(px, label, 14 - width, 5, dark + (255,))
    else:
        draw_number(px, label, 8 - (width + 1) // 2, 5, dark + (255,))
    for x in range(2, 14):   # franja de seguridad abajo
        if x % 2 == 0:
            px[x, 11] = dark + (255,)
    return img


def coin(value: int) -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    silver, silver_dark = rgb("#E3E6EA"), rgb("#7D838C")
    gold, gold_dark = rgb("#F2D35B"), rgb("#9C7A22")
    cx, cy, r = 7.5, 7.5, 6.2
    for y in range(16):
        for x in range(16):
            d = math.hypot(x - cx, y - cy)
            if d > r:
                continue
            if value == 10:   # bimetálica: anillo de plata, centro dorado
                c = silver_dark if d > r - 1 else silver if d > r - 2.6 else gold
            else:
                c = silver_dark if d > r - 1 else silver
            px[x, y] = c + (255,)
    label = str(value)
    width = len(label) * 4 - 1
    draw_number(px, label, round(cx - width / 2 + 0.5), 5, (gold_dark if value == 10 else silver_dark) + (255,))
    return outline(img)


# ---------------------------------------------------------------- objetos base y modelos

TOOL_BASES = {
    "martillo": "pickaxe", "pala": "shovel", "hacha": "axe", "azada": "hoe",
}
TIER_NAMES = {1: "iron", 2: "diamond", 3: "netherite"}


def png(img: Image.Image) -> bytes:
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def files() -> dict[str, bytes]:
    out: dict[str, bytes] = {}
    textures: dict[str, Image.Image] = {}
    cases: dict[str, list] = {}   # objeto base -> casos

    def add(texture: str, img: Image.Image, base: str, when: str, parent: str):
        # Textura dibujada a mano (texturas/<nombre>.png, 16x16): manda sobre la generada aquí.
        hand = os.path.join(os.path.dirname(os.path.abspath(__file__)), "texturas", f"{texture}.png")
        if os.path.exists(hand):
            img = Image.open(hand).convert("RGBA")
            if img.size != (16, 16):
                raise ValueError(f"{hand}: mide {img.size}, tiene que ser 16x16")
        textures[texture] = img
        out[f"assets/botanic/textures/item/{texture}.png"] = png(img)
        out[f"assets/botanic/models/item/{texture}.json"] = json.dumps(
            {"parent": parent, "textures": {"layer0": f"botanic:item/{texture}"}}, indent=2).encode()
        cases.setdefault(base, []).append(
            {"when": when, "model": {"type": "minecraft:model", "model": f"botanic:item/{texture}"}})

    for name, kind in TOOL_BASES.items():
        for tier, tier_name in TIER_NAMES.items():
            add(f"{name}_{tier}", tool(name, tier), f"{tier_name}_{kind}", f"botanic:{name}", "minecraft:item/handheld")
    add("varita", tool("varita", 1), "blaze_rod", "botanic:varita", "minecraft:item/handheld_rod")
    for name in ESSENCES:
        add(f"esencia_{name}", essence(name), "amethyst_shard", f"botanic:esencia_{name}", "minecraft:item/generated")
    for name in SYMBOLS:
        add(f"accesorio_{name}", accessory(name), "echo_shard", f"botanic:accesorio_{name}", "minecraft:item/generated")

    for value in COINS:
        add(f"moneda_{value}", coin(value), "gold_nugget", f"botanic:moneda_{value}", "minecraft:item/generated")
    for value in BILLS:
        add(f"billete_{value}", bill(value), "paper", f"botanic:billete_{value}", "minecraft:item/generated")

    for base, cs in cases.items():
        out[f"assets/minecraft/items/{base}.json"] = json.dumps({
            "model": {
                "type": "minecraft:select",
                "property": "minecraft:custom_model_data",
                "index": 0,
                "cases": cs,
                "fallback": {"type": "minecraft:model", "model": f"minecraft:item/{base}"},
            }
        }, indent=2).encode()
    out["__preview__"] = png(preview(textures))
    return out


def preview(textures: dict[str, Image.Image]) -> Image.Image:
    scale, pad, cols = 6, 6, 8
    names = list(textures)
    rows = (len(names) + cols - 1) // cols
    img = Image.new("RGBA", (cols * (16 * scale + pad) + pad, rows * (16 * scale + pad) + pad), (139, 139, 139, 255))
    for i, n in enumerate(names):
        x = pad + (i % cols) * (16 * scale + pad)
        y = pad + (i // cols) * (16 * scale + pad)
        img.alpha_composite(textures[n].resize((16 * scale, 16 * scale), Image.NEAREST), (x, y))
    return img


if __name__ == "__main__":
    f = files()
    path = os.path.join(os.path.dirname(__file__), "..", "..", "resourcepack", "items-preview.png")
    with open(path, "wb") as fh:
        fh.write(f["__preview__"])
    print(f"{len(f) - 1} archivos; vista previa en {os.path.abspath(path)}")
