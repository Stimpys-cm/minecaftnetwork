"""Icono del servidor de Botánica Network (pixel art 16x16 escalado): estructura de parque, tobogán y una hoja."""
import os
import sys

from PIL import Image

SKY, GRASS, YELLOW, PURPLE, WOOD, CREAM, INK = "#7EB8D4", "#4A8B5C", "#F4C430", "#7B5EA7", "#5C4033", "#F5F0E6", "#1A1A1A"
LEAF2 = "#6FB37E"

ART = [
    "................",
    "........P.......",
    ".......PPP......",
    "......PPPPP.....",
    ".....WWWWWWW....",
    ".....W.....W....",
    ".LL..W.....W....",
    "LgLL.WCCCCCW....",
    "LLgL.W.....WYY..",
    ".LLgLW.....W.YY.",
    "..LLgW.....W..YY",
    "...LLg.....W...Y",
    "....LLg....W...Y",
    ".....LLg...W....",
    "GGGGGGGGGGGGGGGG",
    "GGGGGGGGGGGGGGGG",
]
COL = {"P": PURPLE, "W": WOOD, "C": CREAM, "L": GRASS, "g": LEAF2, "Y": YELLOW, "G": GRASS}


def make(size):
    px = size // 16
    img = Image.new("RGBA", (size, size), SKY)
    for y, row in enumerate(ART):
        for x, ch in enumerate(row):
            if ch in COL:
                for dx in range(px):
                    for dy in range(px):
                        img.putpixel((x * px + dx, y * px + dy), Image.new("RGB", (1, 1), COL[ch]).getpixel((0, 0)) + (255,))
    return img


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "branding"
    os.makedirs(out, exist_ok=True)
    make(64).save(os.path.join(out, "server-icon.png"))
    make(512).save(os.path.join(out, "server-icon-512.png"))
