"""
Paquete de recursos de Botanic Network (Java): insignias de rango para el chat y texturas de los objetos del Survival.

Dibuja cada insignia en PNG (fondo con degradado, borde, ícono y texto con una letra pixelada propia),
escribe la fuente mcn:badges y empaqueta todo en resourcepack/botanica-pack.zip.
NetworkCore-Velocity ofrece ese zip al entrar y usa la insignia solo con quien lo tenga cargado;
Bedrock y quien lo rechace ven el prefijo de texto de siempre.

Uso:  python tools/resourcepack/build_pack.py
Los caracteres de cada rango (U+E100...) deben coincidir con badges.glyphs en plugins/networkcore/config.json.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import sys
import zipfile

from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT_DIR = os.path.join(ROOT, "resourcepack")
ZIP_PATH = os.path.join(OUT_DIR, "botanica-pack.zip")
PREVIEW_PATH = os.path.join(OUT_DIR, "preview.png")

# Formato de paquete: 84 = Java 26.1 a 26.1.2. Se declara hasta 99 para que versiones más nuevas no avisen.
MIN_FORMAT = 84
MAX_FORMAT = 99

# Alto de la insignia en píxeles de textura. La fuente la dibuja a 9 de alto (media unidad por píxel).
H = 18

# ---------------------------------------------------------------- letra pixelada propia (5x5)
FONT = {
    "A": ["01110", "10001", "11111", "10001", "10001"],
    "B": ["11110", "10001", "11110", "10001", "11110"],
    "C": ["01111", "10000", "10000", "10000", "01111"],
    "D": ["11110", "10001", "10001", "10001", "11110"],
    "E": ["11111", "10000", "11110", "10000", "11111"],
    "F": ["11111", "10000", "11110", "10000", "10000"],
    "G": ["01111", "10000", "10011", "10001", "01111"],
    "H": ["10001", "10001", "11111", "10001", "10001"],
    "I": ["111", "010", "010", "010", "111"],
    "J": ["00111", "00001", "00001", "10001", "01110"],
    "K": ["10001", "10010", "11100", "10010", "10001"],
    "L": ["10000", "10000", "10000", "10000", "11111"],
    "M": ["10001", "11011", "10101", "10001", "10001"],
    "N": ["10001", "11001", "10101", "10011", "10001"],
    "O": ["01110", "10001", "10001", "10001", "01110"],
    "P": ["11110", "10001", "11110", "10000", "10000"],
    "Q": ["01110", "10001", "10101", "10010", "01101"],
    "R": ["11110", "10001", "11110", "10010", "10001"],
    "S": ["01111", "10000", "01110", "00001", "11110"],
    "T": ["11111", "00100", "00100", "00100", "00100"],
    "U": ["10001", "10001", "10001", "10001", "01110"],
    "V": ["10001", "10001", "10001", "01010", "00100"],
    "W": ["10001", "10001", "10101", "11011", "10001"],
    "X": ["10001", "01010", "00100", "01010", "10001"],
    "Y": ["10001", "01010", "00100", "00100", "00100"],
    "Z": ["11111", "00010", "00100", "01000", "11111"],
    "+": ["000", "010", "111", "010", "000"],
}

# ---------------------------------------------------------------- íconos 10x10 (1 = color claro, 2 = color del rango)
ICONS = {
    "crown": [
        "0000000000",
        "1000110001",
        "1100110011",
        "1110110111",
        "1111111111",
        "1111111111",
        "1121121121",
        "1111111111",
        "0111111110",
        "0000000000",
    ],
    "shield": [
        "0111111110",
        "1111111111",
        "1112222111",
        "1112222111",
        "1112222111",
        "1111221111",
        "0111221110",
        "0011111100",
        "0001111000",
        "0000110000",
    ],
    "heart": [
        "0000000000",
        "0110000110",
        "1111001111",
        "1111111111",
        "1111111111",
        "0111111110",
        "0011111100",
        "0001111000",
        "0000110000",
        "0000000000",
    ],
    "play": [
        "1111111111",
        "1111111111",
        "1112111111",
        "1112221111",
        "1112222211",
        "1112222211",
        "1112221111",
        "1112111111",
        "1111111111",
        "1111111111",
    ],
    "star": [
        "0000110000",
        "0000110000",
        "0001111000",
        "1111111111",
        "0111111110",
        "0011111100",
        "0011111100",
        "0111001110",
        "0110000110",
        "1000000001",
    ],
    "diamond": [
        "0011111100",
        "0112112110",
        "1111111111",
        "0111111110",
        "0011111100",
        "0011111100",
        "0001111000",
        "0001111000",
        "0000110000",
        "0000000000",
    ],
    "flower": [
        "0001111000",
        "0011111100",
        "1101111011",
        "1111221111",
        "1112222111",
        "1112222111",
        "1111221111",
        "1101111011",
        "0011111100",
        "0001111000",
    ],
    "dot": [
        "0000000000",
        "0000000000",
        "0001111000",
        "0011111100",
        "0011111100",
        "0011111100",
        "0011111100",
        "0001111000",
        "0000000000",
        "0000000000",
    ],
    "gear": [
        "0000110000",
        "0110110110",
        "0111111110",
        "0011221100",
        "1112002111",
        "1112002111",
        "0011221100",
        "0111111110",
        "0110110110",
        "0000110000",
    ],
}

# id del grupo de LuckPerms, texto, ícono, color claro (arriba), color oscuro (abajo), carácter
BADGES = [
    ("owner", "OWNER", "crown", "#E53935", "#8E0000", ""),
    ("admin", "ADMIN", "crown", "#FF6B6B", "#C62828", ""),
    ("moderator", "MOD", "shield", "#4CAF50", "#1B5E20", ""),
    ("helper", "HELPER", "heart", "#FFD54F", "#F9A825", ""),
    ("youtuber", "YOUTUBER", "play", "#FF5252", "#B71C1C", ""),
    ("mvpplus", "MVP+", "star", "#FFB74D", "#E65100", ""),
    ("mvp", "MVP", "diamond", "#4FC3F7", "#0277BD", ""),
    ("vip", "VIP", "flower", "#81C784", "#2E7D32", ""),
    ("default", "JUGADOR", "dot", "#B0BEC5", "#607D8B", ""),
    ("bot", "BOT", "gear", "#9E9E9E", "#424242", ""),
]


def rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t: float):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def shade(c, f: float):
    return tuple(max(0, min(255, round(v * f))) for v in c)


def text_width(label: str) -> int:
    w = 0
    for i, ch in enumerate(label):
        w += len(FONT[ch][0]) * 2 + (2 if i < len(label) - 1 else 0)
    return w


def rounded_mask(w: int, h: int, r: int):
    """Esquinas redondeadas pixeladas: quita píxeles de las esquinas según el radio."""
    cut = {0: r, 1: r - 1 if r > 1 else 0, 2: 1 if r > 2 else 0}
    inside = set()
    for y in range(h):
        for x in range(w):
            dy = y if y < 3 else (h - 1 - y if y >= h - 3 else 99)
            n = cut.get(dy, 0)
            if x < n or x >= w - n:
                continue
            inside.add((x, y))
    return inside


def badge(label: str, icon: str, light_hex: str, dark_hex: str) -> Image.Image:
    light, dark = rgb(light_hex), rgb(dark_hex)
    icon_w = 16
    pad = 5
    w = icon_w + pad + text_width(label) + pad + 1
    img = Image.new("RGBA", (w, H), (0, 0, 0, 0))
    px = img.load()
    inside = rounded_mask(w, H, 3)
    outline = shade(dark, 0.55)
    for (x, y) in inside:
        edge = (x - 1, y) not in inside or (x + 1, y) not in inside or (x, y - 1) not in inside or (x, y + 1) not in inside
        if edge:
            px[x, y] = outline + (255,)
            continue
        t = (y - 1) / (H - 3)
        c = mix(light, dark, t)
        if x < icon_w:
            c = shade(c, 0.78)  # zona del ícono, un poco más oscura
        if y == 1 or y == 2:
            c = mix(c, (255, 255, 255), 0.25 if y == 1 else 0.12)  # brillo arriba
        px[x, y] = c + (255,)
    # separador entre ícono y texto
    for y in range(1, H - 1):
        if (icon_w, y) in inside:
            px[icon_w, y] = shade(dark, 0.6) + (255,)
    # ícono 10x10 centrado en la zona izquierda
    pattern = ICONS[icon]
    ox, oy = (icon_w - 10) // 2 + 1, (H - 10) // 2
    hi = mix(light, (255, 255, 255), 0.85)
    for j, row in enumerate(pattern):
        for i, v in enumerate(row):
            if v == "1":
                px[ox + i, oy + j] = hi + (255,)
            elif v == "2":
                px[ox + i, oy + j] = shade(dark, 0.9) + (255,)
    # texto blanco con sombra oscura, letras de 5x5 dibujadas al doble
    x0 = icon_w + pad + 1
    y0 = (H - 10) // 2
    shadow = shade(dark, 0.45)
    for layer in ("shadow", "text"):
        x = x0
        for ch in label:
            glyph = FONT[ch]
            for j, row in enumerate(glyph):
                for i, v in enumerate(row):
                    if v != "1":
                        continue
                    for dx in (0, 1):
                        for dy in (0, 1):
                            if layer == "shadow":
                                tx, ty = x + i * 2 + dx + 1, y0 + j * 2 + dy + 1
                                color = shadow
                            else:
                                tx, ty = x + i * 2 + dx, y0 + j * 2 + dy
                                color = (255, 255, 255)
                            if (tx, ty) in inside:
                                px[tx, ty] = color + (255,)
            x += len(glyph[0]) * 2 + 2
    return img


def build() -> None:
    os.makedirs(OUT_DIR, exist_ok=True)
    files: dict[str, bytes] = {}
    providers = []
    for group, label, icon, light, dark, char in BADGES:
        img = badge(label, icon, light, dark)
        buf = io.BytesIO()
        img.save(buf, format="PNG", optimize=True)
        files[f"assets/mcn/textures/font/badge/{group}.png"] = buf.getvalue()
        providers.append({
            "type": "bitmap",
            "file": f"mcn:font/badge/{group}.png",
            "ascent": 8,
            "height": 9,
            "chars": [char],
        })
    files["assets/mcn/font/badges.json"] = json.dumps({"providers": providers}, ensure_ascii=True, indent=2).encode()
    # texturas de herramientas, esencias y accesorios del Survival (tools/resourcepack/items.py)
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import items as botanic_items
    item_files = botanic_items.files()
    with open(os.path.join(OUT_DIR, "items-preview.png"), "wb") as f:
        f.write(item_files.pop("__preview__"))
    files.update(item_files)
    # extra/: archivos que van tal cual al paquete (colores del pasto y las hojas, sol, luna y nubes)
    extra = os.path.join(os.path.dirname(os.path.abspath(__file__)), "extra")
    for base, _dirs, names in os.walk(extra):
        for n in names:
            full = os.path.join(base, n)
            files[os.path.relpath(full, extra).replace(os.sep, "/")] = open(full, "rb").read()
    # bettermodel.zip: el pack que genera BetterModel en el Survival (plugins/BetterModel/build.zip) con los modelos 3D
    # de los vendedores. Se copia aquí desde la PC cuando cambian los modelos; lo nuestro gana si un archivo coincide.
    bm = os.path.join(os.path.dirname(os.path.abspath(__file__)), "bettermodel.zip")
    if os.path.exists(bm):
        with zipfile.ZipFile(bm) as z:
            for n in z.namelist():
                if n.endswith("/") or n in ("pack.mcmeta", "pack.png") or n in files:
                    continue
                files[n] = z.read(n)
    files["pack.mcmeta"] = json.dumps({
        "pack": {
            "description": "Botanic Network: insignias de rango y objetos del Survival",
            "min_format": MIN_FORMAT,
            "max_format": MAX_FORMAT,
        }
    }, ensure_ascii=False, indent=2).encode("utf-8")
    icon = os.path.join(ROOT, "branding", "server-icon.png")
    if os.path.exists(icon):
        files["pack.png"] = open(icon, "rb").read()

    # zip reproducible: mismo contenido, mismos bytes y mismo SHA-1
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            z.writestr(info, files[name])
    data = buf.getvalue()
    with open(ZIP_PATH, "wb") as f:
        f.write(data)

    # vista previa ampliada para revisar las insignias sin abrir el juego
    imgs = [Image.open(io.BytesIO(files[f"assets/mcn/textures/font/badge/{b[0]}.png"])) for b in BADGES]
    scale = 4
    width = max(i.width for i in imgs) * scale + 16
    prev = Image.new("RGBA", (width, (H * scale + 8) * len(imgs) + 8), (54, 57, 63, 255))
    y = 8
    for i in imgs:
        prev.alpha_composite(i.resize((i.width * scale, i.height * scale), Image.NEAREST), (8, y))
        y += H * scale + 8
    prev.save(PREVIEW_PATH)

    sha1 = hashlib.sha1(data).hexdigest()
    print(f"{ZIP_PATH}  {len(data)} bytes  sha1={sha1}")
    for group, label, *_rest, char in BADGES:
        print(f"  {group:10s} {label:9s} U+{ord(char):04X}")


if __name__ == "__main__":
    sys.exit(build())
