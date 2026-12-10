"""
Plano por módulos del pueblo inicial: coordenadas de inicio y fin, medidas, materiales y orden de construcción.
Se genera desde el mismo código que construye el mapa, así que siempre coincide con lo que se pega en el mundo.

python tools/survivalgen/plano.py   -> docs/survival/pueblo-plano.md
Coordenadas relativas al centro de la plaza; y = altura sobre el suelo del pueblo (0 = suelo, 1 = donde se pisa).
"""
import importlib.util
import os
import sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "lobbygen"))
sys.path.insert(0, HERE)

DESC = {
    "suelo": "Disco de terreno: piedra, tierra y pasto con textura. Base de todo (se puede pisar).",
    "plaza": "Plaza empedrada de radio 12 con fuente, árbol de azalea, bancos, faroles y macizos de flores.",
    "caminos": "Cuatro caminos (N, S, E, O) desde la plaza hasta las salidas, con faroles.",
    "ayuntamiento": "Casa de dos plantas con mostrador, atril, velas, alfombra roja, estanterías y bancos. Planta alta con escalera de mano, cama, alfombra y farol.",
    "biblioteca": "Casa de dos plantas con mesa de encantamientos, 15 estanterías, alfombra, mesas de lectura con velas y más estanterías. Planta alta con escalera de mano, cama, alfombra y farol.",
    "herreria": "Taller de una planta: alto horno, horno, mesa de herrería, yunques, afiladora, cortapiedras, caldero, carbón, leña y patio.",
    "mercado": "Tres puestos con toldo de colores y el comerciante.",
    "casa-noroeste": "Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.",
    "casa-suroeste": "Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.",
    "casa-sur": "Casa de dos plantas: cocina (horno y ahumador), mesa con velas y dos sillas, alfombra, estanterías; la alta con escalera de mano, cama, alfombra y farol.",
    "pozo": "Pozo de piedra con agua y techito de losas.",
    "caseta-mina": "Caseta de una planta con el pozo de bajada a la mina (la mina la construye el plugin).",
    "granja": "Granja comunal vallada: trigo, zanahorias y papas maduros con canales de agua.",
    "seto": "Seto de hojas alrededor del pueblo y cuatro arcos de salida.",
    "arboles": "Árboles y plantas en los huecos libres.",
    "decoracion": "Flores al borde de los caminos, bancos mirando al camino, pacas de heno junto a la granja, "
                  "calabazas, melones y heno junto al mercado y macizos de flores delante de cada casa.",
    "podio": "Podio de rankings junto a la plaza (bloque de oro y cuarzo); el plugin cambia el cartel cada minuto.",
    "tablon": "Tablón de anuncios de madera mirando a la plaza; el texto lo pone el plugin (village.announcements).",
    "pulido": "Arreglos finales: apoyos, dinteles, escalones de entrada, conexiones de vallas y forma de escaleras. "
              "Los cambios que solo tocan el estado de un bloque (forma de escalera, conexión) no cambian su dueño: "
              "se listan aparte en «Cambios de estado del pulido».",
    "farolillos": "Iluminación de noche: farolillos de jardín (valla + farol) donde quedaba suelo transitable sin luz, "
                  "y bloques de luz invisibles encima del seto para la franja de fuera. Se colocan al final, con todo "
                  "lo demás ya pulido, y el revisor comprueba que no quede suelo oscuro.",
}


def main():
    spec = importlib.util.spec_from_file_location("survivalgen", os.path.join(HERE, "gen.py"))
    sg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(sg)
    W = sg.main()
    G = sg.G
    import check
    problems, extra = check.run(sg, W, verbose=False)
    out_dir = os.path.join(HERE, "..", "..", "docs", "survival")
    check.write_markdown(extra["report"], os.path.join(out_dir, "revision-pueblo.md"), sg.MODULES)
    owner = sg.OWNER
    counts = {m: Counter() for m in sg.MODULES}
    for i, m in enumerate(sg.MODULES):
        ids = W.grid[owner == i]
        for pid, n in zip(*__import__("numpy").unique(ids, return_counts=True)):
            name = W.palette[pid].replace("minecraft:", "").split("[")[0]
            if name not in ("air", "structure_void"):
                counts[m][name] += int(n)
    lines = ["# Pueblo inicial del Survival: plano por módulos", "",
             "Generado por `tools/survivalgen/plano.py` a partir del mismo código que construye el mapa.",
             "Coordenadas relativas al centro de la plaza. `y` es la altura sobre el suelo del pueblo",
             "(0 = suelo, 1 = donde se pisa). El plugin coloca el pueblo a la altura del terreno real.", "",
             f"- Mapa: {W.sx} × {W.sy} × {W.sz} bloques; pueblo de radio {sg.R_IN}; anillo de terreno suavizado hasta {sg.R_OUT}.",
             f"- Spawn: x {W.markers['spawn'][0]}, y {W.markers['spawn'][1] - G}, z {W.markers['spawn'][2]} (mirando a la fuente).",
             f"- Revisión automática (`check.py`): **{'sin problemas' if not problems else str(len(problems)) + ' problemas'}**.", ""]
    for p in problems:
        lines.append(f"  - {p}")
    lines += ["## Orden de construcción y módulos", "",
              "Cada módulo se construye en este orden; ninguno pisa bloques de otro (salvo el suelo base) y ninguno",
              "escribe fuera del pueblo. El revisor falla si eso cambia.", ""]
    order = [m for m in sg.MODULES if m != "(vacío)"]
    for i, m in enumerate(order, 1):
        e = sg.EXTENTS.get(m)
        lines.append(f"### {i}. {m}")
        lines.append("")
        lines.append(DESC.get(m, ""))
        lines.append("")
        if e:
            x1, y1, z1, x2, y2, z2 = e
            lines.append(f"- Desde x {x1}, y {y1 - G}, z {z1} hasta x {x2}, y {y2 - G}, z {z2} "
                         f"({x2 - x1 + 1} × {y2 - y1 + 1} × {z2 - z1 + 1}).")
        box = next((b for b in sg.BOXES if b["module"] == m), None)
        if box:
            lines.append(f"- Edificio: muros de x {box['x1']} a {box['x2']}, z {box['z1']} a {box['z2']}, "
                         f"{box['floors']} planta(s), fachada al {dict(north='norte', south='sur', east='este', west='oeste')[box['facing']]}, "
                         f"cumbrera en y {box['peak'] - G}.")
        deps = "suelo" if m != "suelo" else "ninguno"
        if m == "pulido":
            deps = "todos"
        lines.append(f"- Depende de: {deps}.")
        top = counts[m].most_common(8)
        if top:
            lines.append("- Materiales principales: " + ", ".join(f"{n} ({c})" for n, c in top) + ".")
        lines.append("")
    # cambios de estado del pulido (no son bloques nuevos) y geometría que añadió
    lines += ["## Cambios de estado del pulido", "",
              "Bloques que el pulido solo cambió de estado (forma de escalera, conexión de valla, mitad de trampilla).",
              "Siguen siendo del módulo que los puso.", "", "| Módulo dueño | Bloques |", "|---|---|"]
    for (who, own), v in sorted(sg.STATE_EDITS.items(), key=lambda kv: -len(kv[1])):
        lines.append(f"| {own} | {len(v)} |")
    lines += ["", "## Geometría que cambió el pulido", "", "| x | y | z | Antes | Después | Dueño anterior |", "|---|---|---|---|---|---|"]
    for (x, y, z, b, a, o) in sg.POLISH_LOG:
        lines.append(f"| {x} | {y - G} | {z} | {b} | {a} | {o} |")
    lines += ["", "## Escaleras de mano, farolillos y luces", ""]
    lines += [f"- Escalera de mano a la planta alta de {m}: x {x}, z {z}." for (m, x, z) in sg.LADDERS]
    lines += [f"- Farolillos de jardín ({len(sg.LAMPS)}): " + ", ".join(f"({x}, {z})" for x, z in sg.LAMPS) + "."]
    lines += [f"- Bloques de luz invisibles a y {3} encima del seto ({len(sg.LIGHTS)}): "
              + ", ".join(f"({x}, {z})" for x, z in sg.LIGHTS) + "."]
    lines.append("")
    out = out_dir
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "pueblo-plano.md")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    print("plano:", os.path.normpath(path), "·", "sin problemas" if not problems else f"{len(problems)} problemas")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
