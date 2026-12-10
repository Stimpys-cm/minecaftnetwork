"""Renders del pueblo inicial para revisarlo sin abrir Minecraft.  python tools/survivalgen/render.py [carpeta]"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(1, os.path.join(HERE, "..", "lobbygen"))
import importlib.util  # noqa: E402

spec = importlib.util.spec_from_file_location("survivalgen", os.path.join(HERE, "gen.py"))
sg = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sg)
import render as lr  # noqa: E402  (render del lobby)

if __name__ == "__main__":
    W = sg.main()
    keep = W.index.get("minecraft:structure_void")
    if keep is not None:
        W.grid[W.grid == keep] = 0   # el anillo "no tocar" no se dibuja
    # los colores se buscan por nombre: sin propiedades (si no, "waterlogged=false" se pinta como agua)
    W.palette = [p.split("[")[0] for p in W.palette]
    for pid, name in enumerate(W.palette):
        if name == "minecraft:light":
            W.grid[W.grid == pid] = 0   # bloque de luz invisible
    # colores que el render del lobby no trae
    lr.COLORS[:0] = [("potatoes", (110, 150, 60)), ("red_bed", (160, 40, 40)), ("green_carpet", (85, 110, 30)),
                     ("anvil", (70, 70, 72)), ("smithing_table", (60, 45, 45)), ("cartography_table", (110, 85, 60)),
                     ("enchanting_table", (120, 30, 40)), ("rail", (120, 105, 90)), ("diorite", (190, 190, 190)),
                     ("granite", (150, 105, 85)),
                     ("purple_carpet", (120, 50, 160)), ("brown_carpet", (110, 75, 45)), ("smoker", (80, 70, 60)),
                     ("candle", (230, 220, 180)), ("coal_block", (20, 20, 20)), ("cauldron", (60, 60, 64))]
    out = sys.argv[1] if len(sys.argv) > 1 else "/tmp/village_render"
    os.makedirs(out, exist_ok=True)
    G = sg.G
    print(lr.render(W, os.path.join(out, "1-pueblo.png"), scale=8, ymin=G - 3, sun=True))
    print(lr.render(W, os.path.join(out, "2-pueblo-lateral.png"), scale=8, ymin=G - 3, rotate=1, sun=True))
    print(lr.render(W, os.path.join(out, "3-plaza.png"), scale=18, ymin=G - 2, region=(-17, -17, 17, 17), sun=True))
    print(lr.render(W, os.path.join(out, "4-norte.png"), scale=14, ymin=G - 2, region=(-26, -40, 26, -14), sun=True))
    print(lr.render(W, os.path.join(out, "5-sur-este.png"), scale=12, ymin=G - 2, region=(-28, -22, 40, 40), sun=True))
    print("sin color:", sorted(lr.MISSING)[:40])
