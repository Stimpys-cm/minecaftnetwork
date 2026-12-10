# Revisión automática del pueblo (check.py)

Generado por `tools/survivalgen/check.py` sobre el mapa que se pega en el mundo. Coordenadas del mapa: x y z relativas al centro de la plaza, y absoluta (el suelo del pueblo es y=64; el plugin lo sube o baja a la altura del terreno real).

**Resultado: APROBADO** — 0 errores que hacen fallar, 0 avisos bajos, 1 notas.

## Errores y avisos

| ID | Módulo | XYZ (ejemplo) | Cantidad | Tipo | Gravedad | Arreglo recomendado | Estado |
|---|---|---|---|---|---|---|---|
| REN-001 | (todo) | - | 1 | mapa 141×60×141: 127695 bloques no aire, 272 estados, 31 bloques con datos, 97 fuentes de luz | info |  | informativo |

## Qué se comprobó

| Categoría | Comprobación | Elementos |
|---|---|---|
| COMP | nombres y propiedades de la paleta contra los datos de 26.1.2 | 230 |
| INT | apoyos, gravedad, agua y cultivos bloque a bloque | 127695 |
| EST | mitades de puertas y camas, hojas, tierra de cultivo | 127695 |
| ORI | escaleras de mano contra su pared, cofres que se puedan abrir | 127695 |
| EST | conexiones de vallas/paneles/muros y forma de escaleras (rules.py) | 2339 |
| INT | bloques flotantes (unión por caras con el fondo del mapa) | 127685 |
| INT | paredes de la planta baja y tejados de cada edificio | 7 |
| ALT | suelos en G+1 y tejados por debajo del techo del mapa | 7 |
| COL | dueño de cada bloque: ningún módulo pisa a otro (salvo el suelo base) | 21 |
| LIM | nada fuera del mapa ni en el anillo de terreno | 21 |
| NAV | spawn: suelo, 2 de alto, 3×3 libre, mirando a la fuente y con la fuente a la vista | 1 |
| NAV | puertas con paso desde fuera y hacia dentro | 7 |
| NAV | plantas baja y alta de cada edificio alcanzables y con sitio | 7 |
| NAV | granja: 195 celdas de cultivo alcanzables | 1 |
| NAV | personajes (comerciante) a menos de 3 bloques de un sitio alcanzable | 1 |
| NAV | las cuatro salidas del pueblo alcanzables | 4 |
| NAV | mina: pared para la escalera de mano, boca libre y alcanzable | 1 |
| LUZ | luz de bloques en las 7339 celdas transitables (7325 con luz) | 7339 |
| REN | tamaño y contenido del mapa | 1 |

## Resultado por módulo

| Módulo | Errores | Avisos | Resultado |
|---|---|---|---|
| suelo | 0 | 0 | correcto |
| plaza | 0 | 0 | correcto |
| caminos | 0 | 0 | correcto |
| ayuntamiento | 0 | 0 | correcto |
| biblioteca | 0 | 0 | correcto |
| herreria | 0 | 0 | correcto |
| mercado | 0 | 0 | correcto |
| casa-noroeste | 0 | 0 | correcto |
| casa-suroeste | 0 | 0 | correcto |
| casa-sur | 0 | 0 | correcto |
| pozo | 0 | 0 | correcto |
| caseta-mina | 0 | 0 | correcto |
| granja | 0 | 0 | correcto |
| seto | 0 | 0 | correcto |
| tablon | 0 | 0 | correcto |
| podio | 0 | 0 | correcto |
| arboles | 0 | 0 | correcto |
| decoracion | 0 | 0 | correcto |
| pulido | 0 | 0 | correcto |
| farolillos | 0 | 0 | correcto |
