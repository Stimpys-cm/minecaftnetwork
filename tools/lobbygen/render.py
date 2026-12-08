"""Render isométrico del mapa generado, para revisarlo sin abrir Minecraft."""
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(__file__))
import gen  # noqa: E402

COLORS = [
    ("leaf_litter", (150, 105, 50)), ("wildflowers", (235, 215, 90)), ("pink_petals", (240, 160, 200)), ("firefly_bush", (80, 110, 50)),
    ("moss_carpet", (90, 120, 45)), ("lily_pad", (40, 120, 40)), ("hanging_roots", (150, 105, 85)), ("spore_blossom", (210, 110, 170)),
    ("glow_lichen", (110, 140, 120)), ("pointed_dripstone", (135, 105, 90)), ("dripstone", (135, 105, 90)), ("calcite", (225, 225, 220)),
    ("rooted_dirt", (130, 95, 70)), ("mud", (60, 55, 60)), ("deepslate_tile", (55, 55, 60)), ("cobbled_deepslate", (75, 75, 80)),
    ("red_terracotta", (145, 62, 48)), ("terracotta", (152, 94, 68)), ("hay_block", (200, 170, 30)), ("carrots", (230, 130, 30)),
    ("composter", (120, 85, 50)), ("melon", (110, 150, 30)), ("pumpkin", (210, 120, 25)), ("cake", (240, 230, 220)),
    ("decorated_pot", (150, 80, 60)), ("potted", (170, 90, 60)), ("banner", (150, 80, 170)), ("lectern", (150, 110, 70)),
    ("lightning_rod", (190, 110, 80)), ("iron_chain", (60, 65, 75)), ("chest", (160, 115, 50)), ("gold_block", (250, 210, 60)),
    ("polished_diorite", (200, 200, 200)), ("heavy_weighted", (200, 200, 200)), ("light_weighted", (240, 200, 60)),
    ("slime", (110, 200, 90)), ("purple_stained_glass", (140, 70, 190)), ("poppy", (210, 30, 30)), ("tulip", (230, 120, 160)),
    ("allium", (180, 120, 220)), ("cornflower", (80, 110, 220)), ("daisy", (240, 240, 230)), ("bluet", (220, 230, 240)),
    ("bush", (80, 125, 50)),
    ("dark_oak", (66, 44, 30)), ("birch_log", (215, 210, 195)), ("birch_leaves", (110, 150, 60)),
    ("purpur", (165, 120, 165)), ("purple_terracotta", (120, 70, 88)), ("purple_concrete", (100, 32, 156)),
    ("purple_wool", (122, 42, 173)), ("purple_carpet", (122, 42, 173)), ("yellow_terracotta", (186, 133, 35)),
    ("red_concrete", (200, 30, 30)), ("green_concrete", (73, 91, 36)), ("waxed_oxidized_cut_copper", (80, 160, 140)),
    ("sunflower", (245, 200, 40)), ("ladder", (125, 95, 55)),
    ("grass_block", (96, 160, 64)), ("short_grass", (90, 150, 55)), ("tall_grass", (90, 150, 55)), ("fern", (70, 130, 50)),
    ("jungle_leaves", (48, 140, 40)), ("azalea_leaves", (95, 135, 45)), ("flowering_azalea", (180, 120, 170)),
    ("oak_leaves", (60, 125, 40)), ("moss", (90, 120, 45)), ("vine", (60, 110, 35)), ("cocoa", (140, 90, 40)),
    ("dirt_path", (150, 122, 70)), ("coarse_dirt", (110, 80, 55)), ("packed_mud", (140, 105, 80)), ("mud_brick", (140, 105, 80)),
    ("dirt", (120, 85, 58)), ("farmland", (90, 60, 40)), ("wheat", (200, 180, 80)), ("gravel", (130, 125, 120)),
    ("clay", (160, 165, 180)), ("sand", (220, 210, 160)),
    ("water", (60, 110, 220)), ("sea_lantern", (200, 225, 220)),
    ("deepslate", (70, 70, 75)), ("tuff", (105, 108, 100)), ("andesite", (135, 135, 135)), ("cobblestone", (120, 120, 120)),
    ("mossy_stone_brick", (110, 125, 100)), ("cracked_stone", (115, 115, 115)), ("chiseled_stone", (125, 125, 125)),
    ("stone_brick", (125, 125, 125)), ("smooth_stone", (160, 160, 160)), ("stone", (125, 125, 125)), ("polished_andesite", (140, 145, 140)),
    ("orange_terracotta", (165, 85, 40)), ("white_terracotta", (215, 185, 165)), ("red_nether_brick", (125, 20, 20)),
    ("nether_brick", (60, 30, 35)), ("bricks", (150, 80, 65)),
    ("cut_sandstone", (215, 200, 150)), ("chiseled_sandstone", (210, 195, 145)), ("smooth_sandstone", (225, 212, 165)), ("sandstone", (215, 202, 155)),
    ("quartz", (235, 230, 225)), ("dark_prismarine", (45, 90, 80)), ("prismarine", (95, 160, 150)),
    ("mangrove", (117, 54, 48)), ("acacia", (168, 90, 50)),
    ("stripped_spruce", (120, 90, 55)), ("spruce", (110, 80, 50)), ("stripped_oak", (175, 140, 90)), ("oak_log", (105, 85, 50)),
    ("jungle_log", (90, 70, 35)), ("bookshelf", (120, 90, 60)), ("barrel", (120, 85, 50)), ("crafting", (140, 100, 60)),
    ("glass", (180, 210, 230)), ("lantern", (255, 200, 90)), ("end_rod", (240, 240, 230)), ("campfire", (230, 120, 40)),
    ("red_wool", (180, 40, 40)), ("red_carpet", (180, 40, 40)), ("white_wool", (235, 235, 235)), ("white_carpet", (235, 235, 235)),
    ("yellow_wool", (240, 200, 50)), ("yellow_carpet", (240, 200, 50)), ("lime_wool", (110, 190, 30)), ("lime_carpet", (110, 190, 30)),
    ("light_blue_wool", (90, 170, 220)), ("light_blue_carpet", (90, 170, 220)),
    ("white_concrete", (230, 230, 230)), ("light_blue_concrete", (60, 140, 200)), ("lime_concrete", (95, 170, 25)),
    ("yellow_concrete", (240, 175, 20)), ("orange_concrete", (225, 100, 0)), ("pink_concrete", (215, 100, 145)),
    ("cyan_concrete", (20, 120, 135)), ("magenta_concrete", (170, 50, 160)),
    ("gold_block", (250, 210, 60)), ("diamond_block", (100, 220, 215)), ("slime", (110, 190, 90)),
    ("pressure_plate", (200, 200, 200)), ("melon", (110, 150, 40)), ("pumpkin", (200, 120, 20)), ("hay", (190, 160, 40)),
    ("cake", (240, 230, 220)), ("chest", (160, 110, 40)), ("furnace", (110, 110, 110)), ("composter", (110, 80, 45)),
    ("fence", (110, 80, 50)), ("trapdoor", (110, 80, 50)), ("planks", (115, 85, 52)), ("slab", (115, 85, 52)), ("chain", (60, 60, 70)),
    ("lightning_rod", (200, 120, 90)),
    ("poppy", (200, 30, 30)), ("tulip", (220, 90, 120)), ("dandelion", (240, 220, 40)), ("bluet", (220, 220, 240)),
    ("daisy", (240, 240, 220)), ("cornflower", (70, 100, 220)), ("allium", (180, 110, 220)), ("lily", (240, 240, 240)),
]
SMALL = ("short_grass", "fern", "tall_grass", "poppy", "tulip", "dandelion", "bluet", "daisy", "cornflower", "allium",
         "lily", "vine", "lantern", "end_rod", "pressure_plate", "carpet", "fence", "chain", "cocoa", "wheat",
         "wildflowers", "pink_petals", "leaf_litter", "firefly_bush", "hanging_roots", "spore_blossom", "glow_lichen",
         "pointed_dripstone", "potted", "carrots", "lightning_rod", "banner", "trapdoor", "sunflower", "bush[", ":bush")


def color_of(name):
    for key, c in COLORS:
        if key in name:
            return c
    MISSING.add(name)
    return (200, 0, 200)


MISSING = set()


def render(W, out, flip_x=False, scale=6, crop=None, region=None, rotate=0, ymin=None, transparent=False, sun=False):
    g = W.grid
    if ymin is not None:
        g = g.copy()
        g[:ymin - W.oy] = 0
    if region:  # (x1, z1, x2, z2) en coordenadas del mundo
        x1, z1, x2, z2 = region
        g = g[:, z1 - W.oz:z2 - W.oz + 1, x1 - W.ox:x2 - W.ox + 1]
    if rotate:
        g = np.rot90(g, k=rotate, axes=(1, 2))
    names = W.palette
    cols = np.array([color_of(n) for n in names], dtype=np.float32)
    small = np.array([any(s in n for s in SMALL) for n in names])
    if flip_x:
        g = g[:, :, ::-1]
    g = np.ascontiguousarray(g)
    sy, sz, sx = g.shape
    ys, zs, xs = np.nonzero(g)
    ids = g[ys, zs, xs]
    occ = (g != 0) & ~small[g]
    pad = np.pad(occ, 1)
    top = ~pad[ys + 2, zs + 1, xs + 1]
    south = ~pad[ys + 1, zs + 2, xs + 1]
    east = ~pad[ys + 1, zs + 1, xs + 2]
    vis = top | south | east | small[ids]
    ys, zs, xs, ids, top, south, east = ys[vis], zs[vis], xs[vis], ids[vis], top[vis], south[vis], east[vis]
    shade = np.zeros(len(ys), dtype=bool)
    if sun:   # sombra proyectada: el sol viene del noroeste y arriba
        for k in range(1, 14):
            yy, zz, xx = ys + k, zs - k // 2, xs - k
            ok = (yy < sy) & (zz >= 0) & (xx >= 0)
            hit = np.zeros(len(ys), dtype=bool)
            hit[ok] = occ[yy[ok], zz[ok], xx[ok]]
            shade |= hit
    order = np.argsort(xs + zs + ys * 1.0, kind="stable")
    c30, s30 = math.cos(math.radians(30)) * scale, math.sin(math.radians(30)) * scale
    width = int((sx + sz) * c30) + 40
    height = int((sx + sz) * s30 + sy * scale) + 40
    img = Image.new("RGBA" if transparent else "RGB", (width, height), (0, 0, 0, 0) if transparent else (150, 190, 235))
    # cielo degradado
    d0 = ImageDraw.Draw(img)
    for yy in range(height if not transparent else 0):
        t = yy / height
        d0.line([(0, yy), (width, yy)], fill=(int(120 + 100 * t), int(170 + 60 * t), int(235 + 15 * t)))
    d = ImageDraw.Draw(img)
    ox, oy = sz * c30 + 20, sy * scale + 20

    def P(x, y, z):
        return (ox + (x - z) * c30, oy + (x + z) * s30 - y * scale)

    rng = np.random.default_rng(1)
    jitter = rng.uniform(0.92, 1.06, size=len(order))
    for k, i in enumerate(order):
        x, y, z = int(xs[i]), int(ys[i]), int(zs[i])
        c = cols[ids[i]] * jitter[k]
        light = 0.75 + 0.25 * (y / sy)
        if sun:
            light = (0.72 if shade[i] else 1.08) * (0.92 + 0.1 * (y / sy))
        if small[ids[i]]:
            cx, cy = P(x + 0.5, y + 0.5, z + 0.5)
            r = scale * 0.35
            d.rectangle([cx - r, cy - r, cx + r, cy + r], fill=tuple(int(min(255, v)) for v in c))
            continue
        if top[i]:
            q = [P(x, y + 1, z), P(x + 1, y + 1, z), P(x + 1, y + 1, z + 1), P(x, y + 1, z + 1)]
            f = tuple(int(min(255, v * 1.0 * light)) for v in c)
            d.polygon(q, fill=f, outline=tuple(int(v * 0.86) for v in f) if scale >= 10 else None)
        if south[i]:
            q = [P(x, y + 1, z + 1), P(x + 1, y + 1, z + 1), P(x + 1, y, z + 1), P(x, y, z + 1)]
            f = tuple(int(min(255, v * 0.78 * light)) for v in c)
            d.polygon(q, fill=f, outline=tuple(int(v * 0.86) for v in f) if scale >= 10 else None)
        if east[i]:
            q = [P(x + 1, y + 1, z), P(x + 1, y + 1, z + 1), P(x + 1, y, z + 1), P(x + 1, y, z)]
            f = tuple(int(min(255, v * 0.62 * light)) for v in c)
            d.polygon(q, fill=f, outline=tuple(int(v * 0.86) for v in f) if scale >= 10 else None)
    if transparent:
        bb = img.getbbox()
        img = img.crop((bb[0] - 30, bb[1] - 30, bb[2] + 30, bb[3] + 30))
        img.save(out)
        return img
    # recorta al contenido (el cielo es un degradado, así que se busca por diferencia con él)
    arr = np.asarray(img).astype(np.int16)
    sky = np.zeros_like(arr)
    for yy in range(height):
        t = yy / height
        sky[yy, :] = (int(120 + 100 * t), int(170 + 60 * t), int(235 + 15 * t))
    mask = np.abs(arr - sky).sum(axis=2) > 6
    rows, colsx = np.where(mask.any(axis=1))[0], np.where(mask.any(axis=0))[0]
    m = 30
    img = img.crop((max(0, colsx[0] - m), max(0, rows[0] - m), min(width, colsx[-1] + m), min(height, rows[-1] + m)))
    if crop:
        img = img.crop(crop)
    img.save(out)
    return img.size


if __name__ == "__main__":
    W = gen.main()
    outdir = sys.argv[1] if len(sys.argv) > 1 else "/tmp/lobby_render"
    os.makedirs(outdir, exist_ok=True)
    print(render(W, os.path.join(outdir, "1-vista-general.png"), scale=8))
    print(render(W, os.path.join(outdir, "2-vista-lateral.png"), scale=8, rotate=1))
    print(render(W, os.path.join(outdir, "3-plaza-y-salon.png"), ymin=gen.G - 2, scale=16, region=(-30, -62, 30, 22)))
    print(render(W, os.path.join(outdir, "4-parkour.png"), scale=14, region=(-8, 40, 40, 80), rotate=3))
    print(render(W, os.path.join(outdir, "5-parque.png"), ymin=gen.G - 2, scale=24, region=(-19, -19, 19, 19)))
    print(render(W, os.path.join(outdir, "6-casas.png"), ymin=gen.G - 2, scale=16, region=(-36, -36, -6, 26)))
    print(render(W, os.path.join(outdir, "7-granja.png"), ymin=gen.G - 2, scale=14, region=(26, -16, 62, 16)))
    print("sin color:", sorted(MISSING)[:40])
