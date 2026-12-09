"""Rejilla de bloques y exportación al formato .mcnmap que lee NetworkLobby."""
import gzip
import json
import math
import struct

import numpy as np


class World:
    def __init__(self, ox, oy, oz, sx, sy, sz):
        self.ox, self.oy, self.oz = ox, oy, oz
        self.sx, self.sy, self.sz = sx, sy, sz
        self.grid = np.zeros((sy, sz, sx), dtype=np.uint16)  # orden y, z, x
        self.palette = ["minecraft:air"]
        self.index = {"minecraft:air": 0}
        self.markers = {}

    def pid(self, block):
        if ":" not in block.split("[")[0]:
            block = "minecraft:" + block
        i = self.index.get(block)
        if i is None:
            i = len(self.palette)
            self.palette.append(block)
            self.index[block] = i
        return i

    def inside(self, x, y, z):
        return (0 <= x - self.ox < self.sx and 0 <= y - self.oy < self.sy and 0 <= z - self.oz < self.sz)

    def set(self, x, y, z, block, only_air=False):
        x, y, z = int(math.floor(x)), int(math.floor(y)), int(math.floor(z))
        if not self.inside(x, y, z):
            return
        if only_air and self.grid[y - self.oy, z - self.oz, x - self.ox] != 0:
            return
        self.grid[y - self.oy, z - self.oz, x - self.ox] = self.pid(block)

    def get(self, x, y, z):
        if not self.inside(x, y, z):
            return "minecraft:air"
        return self.palette[self.grid[y - self.oy, z - self.oz, x - self.ox]]

    def is_air(self, x, y, z):
        if not self.inside(x, y, z):
            return True
        return self.grid[y - self.oy, z - self.oz, x - self.ox] == 0

    def fill(self, x1, y1, z1, x2, y2, z2, block, only_air=False):
        for x in range(min(x1, x2), max(x1, x2) + 1):
            for y in range(min(y1, y2), max(y1, y2) + 1):
                for z in range(min(z1, z2), max(z1, z2) + 1):
                    self.set(x, y, z, block, only_air)

    def column(self, x, z, y1, y2, block):
        """Rellena una columna (rápido, con numpy)."""
        if not (0 <= x - self.ox < self.sx and 0 <= z - self.oz < self.sz):
            return
        a = max(y1, self.oy) - self.oy
        b = min(y2, self.oy + self.sy - 1) - self.oy
        if a <= b:
            self.grid[a:b + 1, z - self.oz, x - self.ox] = self.pid(block)

    def count(self):
        return int(np.count_nonzero(self.grid))

    def export(self, path):
        flat = self.grid.reshape(-1)
        out = bytearray()

        def varint(v):
            while True:
                b = v & 0x7F
                v >>= 7
                if v:
                    out.append(b | 0x80)
                else:
                    out.append(b)
                    return

        # RLE
        change = np.flatnonzero(np.diff(flat)) + 1
        starts = np.concatenate(([0], change))
        ends = np.concatenate((change, [flat.size]))
        for s, e in zip(starts.tolist(), ends.tolist()):
            varint(e - s)
            varint(int(flat[s]))
        header = struct.pack(">ii", 0x4D434E4D, 1)
        header += struct.pack(">iiiiii", self.sx, self.sy, self.sz, self.ox, self.oy, self.oz)
        header += struct.pack(">i", len(self.palette))
        for p in self.palette:
            raw = p.encode("utf-8")
            header += struct.pack(">H", len(raw)) + raw
        js = json.dumps(self.markers).encode("utf-8")
        # mtime=0: el mismo mapa da siempre el mismo archivo (la CI compara el guardado con el generado)
        with open(path, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", compresslevel=9, mtime=0) as f:
            f.write(header)
            f.write(bytes(out))
            f.write(struct.pack(">i", len(js)))
            f.write(js)


def hash2(x, z, seed):
    h = (x * 374761393 + z * 668265263 + seed * 2147483647) & 0xFFFFFFFF
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((h ^ (h >> 16)) & 0xFFFFFF) / float(0xFFFFFF)


def noise2(x, z, scale, seed):
    """Value noise suave entre 0 y 1."""
    fx, fz = x / scale, z / scale
    x0, z0 = math.floor(fx), math.floor(fz)
    tx, tz = fx - x0, fz - z0
    tx = tx * tx * (3 - 2 * tx)
    tz = tz * tz * (3 - 2 * tz)
    a = hash2(x0, z0, seed)
    b = hash2(x0 + 1, z0, seed)
    c = hash2(x0, z0 + 1, seed)
    d = hash2(x0 + 1, z0 + 1, seed)
    return (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz


def fbm(x, z, scale, seed, octaves=3):
    v, amp, tot = 0.0, 1.0, 0.0
    for o in range(octaves):
        v += noise2(x, z, scale / (2 ** o), seed + o * 17) * amp
        tot += amp
        amp *= 0.5
    return v / tot


def hash3(x, y, z, seed):
    h = (x * 374761393 + y * 1103515245 + z * 668265263 + seed * 2147483647) & 0xFFFFFFFF
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((h ^ (h >> 16)) & 0xFFFFFF) / float(0xFFFFFF)


def noise3(x, y, z, scale, seed):
    fx, fy, fz = x / scale, y / scale, z / scale
    x0, y0, z0 = math.floor(fx), math.floor(fy), math.floor(fz)
    tx, ty, tz = fx - x0, fy - y0, fz - z0
    tx, ty, tz = tx * tx * (3 - 2 * tx), ty * ty * (3 - 2 * ty), tz * tz * (3 - 2 * tz)

    def h(a, b, c):
        return hash3(x0 + a, y0 + b, z0 + c, seed)

    def lerp(a, b, t):
        return a + (b - a) * t

    x00 = lerp(h(0, 0, 0), h(1, 0, 0), tx)
    x10 = lerp(h(0, 1, 0), h(1, 1, 0), tx)
    x01 = lerp(h(0, 0, 1), h(1, 0, 1), tx)
    x11 = lerp(h(0, 1, 1), h(1, 1, 1), tx)
    return lerp(lerp(x00, x10, ty), lerp(x01, x11, ty), tz)


def texture(x, y, z, palette, scale=3.0, seed=1, grain=0.18):
    """Elige un bloque de una paleta ordenada usando ruido coherente + grano: degradados naturales."""
    n = noise3(x, y, z, scale, seed) * (1 - grain) + hash3(x, y, z, seed + 99) * grain
    i = min(len(palette) - 1, int(n * len(palette)))
    return palette[i]
