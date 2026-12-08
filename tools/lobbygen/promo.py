"""Imagen promocional del lobby: render isométrico + cielo de verano, nubes, luz cálida y sombras suaves."""
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageEnhance

sys.path.insert(0, os.path.dirname(__file__))
import gen  # noqa: E402
import render  # noqa: E402


def sky(w, h, seed=3):
    y = np.linspace(0, 1, h)[:, None]
    top, bottom = np.array([104, 172, 222]), np.array([226, 238, 244])
    arr = (top * (1 - y) + bottom * y)[:, None, :].repeat(w, axis=1)
    img = Image.fromarray(arr.astype(np.uint8).reshape(h, w, 3), "RGB").convert("RGBA")
    rng = np.random.default_rng(seed)
    clouds = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    d = ImageDraw.Draw(clouds)
    spots = [(0.08, 0.18), (0.9, 0.12), (0.15, 0.78), (0.86, 0.72), (0.5, 0.93), (0.35, 0.06), (0.02, 0.5), (0.98, 0.45)]
    for (fx, fy) in spots:
        cx, cy = fx * w, fy * h
        s = rng.uniform(0.7, 1.2) * w / 24
        for _ in range(9):
            ox, oy = rng.normal(0, s * 1.2), rng.normal(0, s * 0.3)
            r = s * rng.uniform(0.5, 1.0)
            d.ellipse([cx + ox - r * 1.6, cy + oy - r, cx + ox + r * 1.6, cy + oy + r * 0.7], fill=(255, 255, 255, 215))
    clouds = clouds.filter(ImageFilter.GaussianBlur(w / 220))
    return Image.alpha_composite(img, clouds)


def main(out):
    W = gen.main()
    # para la imagen: la cascada termina en una nube de agua corta, no en una línea larga
    water = W.pid("water[level=8]")
    g = W.grid
    cut = gen.G - 22 - W.oy
    g[:cut][g[:cut] == water] = 0
    tmp = "/tmp/_promo_island.png"
    island = render.render(W, tmp, scale=10, transparent=True, sun=True)
    iw, ih = island.size
    w, h = int(iw * 1.12), int(ih * 1.06)
    bg = sky(w, h)
    ox, oy = (w - iw) // 2, (h - ih) // 2
    # halo cálido detrás de la isla
    glow = Image.new("RGBA", (w, h), (255, 230, 170, 0))
    ImageDraw.Draw(glow).ellipse([ox + iw * 0.1, oy, ox + iw * 0.9, oy + ih * 0.7], fill=(255, 230, 170, 90))
    bg = Image.alpha_composite(bg, glow.filter(ImageFilter.GaussianBlur(w / 12)))
    # sombra suave de contacto (silueta difuminada)
    sil = Image.new("RGBA", island.size, (40, 60, 90, 0))
    sil.putalpha(island.getchannel("A").point(lambda a: 70 if a else 0))
    bg.alpha_composite(sil.filter(ImageFilter.GaussianBlur(18)), (ox + 24, oy + 36))
    bg.alpha_composite(island, (ox, oy))
    # gradación cálida + leve bloom
    rgb = bg.convert("RGB")
    warm = Image.merge("RGB", [c.point(f) for c, f in zip(rgb.split(), (lambda v: min(255, int(v * 1.06 + 6)),
                                                                       lambda v: min(255, int(v * 1.02 + 2)),
                                                                       lambda v: int(v * 0.93)))])
    bloom = warm.filter(ImageFilter.GaussianBlur(8))
    warm = Image.blend(warm, Image.blend(warm, bloom, 1.0).point(lambda v: min(255, int(v * 1.08))), 0.10)
    warm = ImageEnhance.Color(warm).enhance(1.08)
    # viñeta suave
    vy, vx = np.ogrid[:h, :w]
    v = 1 - 0.1 * (((vx - w / 2) / (w / 2)) ** 2 + ((vy - h / 2) / (h / 2)) ** 2)
    arr = np.asarray(warm).astype(np.float32) * v[..., None].clip(0.7, 1)
    final = Image.fromarray(arr.clip(0, 255).astype(np.uint8))
    final.save(out, quality=95)
    small = final.copy()
    small.thumbnail((1920, 1920))
    small.save(out.replace(".png", "-1920.png"))
    print(final.size)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "/tmp/botanica-promo.png")
