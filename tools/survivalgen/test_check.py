"""
Prueba del revisor: mete a propósito un fallo de cada tipo en una copia del pueblo y comprueba que check.py lo
encuentra con la categoría correcta. Si una comprobación deja de detectar su fallo, esta prueba falla.

python tools/survivalgen/test_check.py
"""
import contextlib
import copy
import io
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import check  # noqa: E402


def main():
    sg = check.load_generator()
    with contextlib.redirect_stdout(io.StringIO()):
        W = sg.main()
    G = sg.G
    base, _ = check.run(sg, W, verbose=False)
    assert not base, f"el pueblo de partida ya tiene problemas: {base}"
    grid0 = W.grid.copy()
    owner0 = sg.OWNER.copy()
    door = next(b for b in sg.BOXES if b["module"] == "herreria")
    hx, hz = (door["x1"] + door["x2"]) // 2, door["z2"] + 1          # delante de la puerta (fachada sur)
    lx, lz = sg.LADDERS[0][1], sg.LADDERS[0][2]
    lamp = sg.LAMPS[0]
    cases = [
        ("COMP", "propiedad inexistente", lambda: W.set(3, G + 1, 20, "oak_fence[sideways=true]")),
        ("INT", "bloque flotante", lambda: W.set(0, G + 25, 30, "stone")),
        ("INT", "farol colgante sin apoyo", lambda: W.set(0, G + 20, 30, "lantern[hanging=true]")),
        ("NAV", "puerta tapada por fuera", lambda: [W.set(hx, y, hz, "stone_bricks") for y in (G + 2, G + 3)]),
        ("ORI", "escalera de mano sin pared", lambda: W.set(lx, G + 3, lz, "ladder[facing=north,waterlogged=false]")),
        ("LUZ", "farolillo quitado", lambda: [W.set(lamp[0], y, lamp[1], "air") for y in (G + 1, G + 2, G + 3)]),
        ("NAV", "spawn tapado", lambda: W.set(0, G + 2, 10, "stone")),
        ("EST", "cama sin pies", lambda: [W.set(x, y, z, "air") for (x, y, z) in check_beds(W, foot=True)[:1]]),
        ("INT", "agua que se escapa", lambda: W.set(9, G + 3, 18, "water")),
    ]
    failed = []
    for cat, what, mutate in cases:
        W.grid[...] = grid0
        sg.OWNER[...] = owner0
        sg.CONFLICTS.clear()
        mutate()
        with contextlib.redirect_stdout(io.StringIO()):
            problems, extra = check.run(sg, W, verbose=False)
        cats = {it["cat"] for it in extra["report"].failing()}
        ok = cat in cats
        print(("ok    " if ok else "FALLA ") + f"{cat}: {what} -> {sorted(cats) or 'nada'}")
        if not ok:
            failed.append(what)
    # choque entre módulos
    W.grid[...] = grid0
    sg.OWNER[...] = owner0
    with sg.module("prueba-choque"):
        b = sg.BOXES[0]
        W.set(b["x1"], G + 3, b["z1"], "oak_planks")
    with contextlib.redirect_stdout(io.StringIO()):
        problems, extra = check.run(sg, W, verbose=False)
    ok = "COL" in {it["cat"] for it in extra["report"].failing()}
    print(("ok    " if ok else "FALLA ") + "COL: un módulo pisa a otro")
    if not ok:
        failed.append("choque")
    sg.CONFLICTS.clear()
    W.grid[...] = grid0
    sg.OWNER[...] = owner0
    if failed:
        print("el revisor no detectó:", ", ".join(failed))
        return 1
    print("el revisor detecta todos los fallos de prueba")
    return 0


def check_beds(W, foot):
    out = []
    for pid, raw in enumerate(W.palette):
        if "_bed[" in raw and ("part=foot" in raw) == foot:
            import numpy as np
            for y, z, x in np.argwhere(W.grid == pid):
                out.append((int(x) + W.ox, int(y) + W.oy, int(z) + W.oz))
    return out


if __name__ == "__main__":
    sys.exit(main())
