"""Lee un .mcnmap (por ejemplo el que guarda /lobby save) a un World para renderizarlo o analizarlo."""
import gzip
import io
import json
import struct
import sys

import numpy as np

from world import World


def load(path):
    with gzip.open(path, "rb") as f:
        data = f.read()
    b = io.BytesIO(data)
    magic, ver = struct.unpack(">ii", b.read(8))
    assert magic == 0x4D434E4D, "no es un .mcnmap"
    sx, sy, sz, ox, oy, oz = struct.unpack(">iiiiii", b.read(24))
    (n,) = struct.unpack(">i", b.read(4))
    palette = []
    for _ in range(n):
        (ln,) = struct.unpack(">H", b.read(2))
        palette.append(b.read(ln).decode("utf-8"))
    total = sx * sy * sz
    flat = np.zeros(total, dtype=np.uint16)
    pos = 0
    buf = data
    i = b.tell()

    def varint():
        nonlocal i
        v = 0
        shift = 0
        while True:
            c = buf[i]
            i += 1
            v |= (c & 0x7F) << shift
            if not c & 0x80:
                return v
            shift += 7

    while pos < total:
        run = varint()
        idx = varint()
        flat[pos:pos + run] = idx
        pos += run
    (ln,) = struct.unpack(">i", buf[i:i + 4])
    markers = json.loads(buf[i + 4:i + 4 + ln].decode("utf-8"))
    W = World(ox, oy, oz, sx, sy, sz)
    W.palette = palette
    W.index = {p: k for k, p in enumerate(palette)}
    W.grid = flat.reshape(sy, sz, sx)
    W.markers = markers
    return W


if __name__ == "__main__":
    W = load(sys.argv[1])
    print(W.ox, W.oy, W.oz, W.sx, W.sy, W.sz, len(W.palette), W.count())
    print(json.dumps(W.markers)[:600])
