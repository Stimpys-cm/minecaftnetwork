# Auditoría técnica del pueblo inicial del Survival

Fecha: 9 de diciembre de 2026. Rama `claude/project-thread-lu06wi`.

Se auditó el pueblo sin rehacerlo: misma distribución, mismas medidas, mismos módulos y mismas coordenadas.
Lo único que se añadió son arreglos con su motivo técnico, que se explican abajo.

## 1. Qué se pudo comprobar y qué no

| Comprobación | Cómo | Estado |
|---|---|---|
| Plano igual a lo que genera el código, bloque a bloque | `plano.py` y `check.py` salen del mismo generador; la CI falla si el mapa o el plano guardados no coinciden con el código | Comprobado |
| Estructura, estados, orientaciones, choques, límites, alturas | `check.py` sobre los 127.487 bloques del mapa | Comprobado |
| Navegación (puertas, plantas, granja, mercado, mina, salidas, spawn) | `audit.py`: recorrido por celdas desde el spawn | Comprobado en el mapa |
| Iluminación de noche | `audit.py`: luz de bloques propagada como en el juego (aproximación, ver abajo) | Comprobado en el mapa |
| Que el revisor detecta fallos de verdad | `test_check.py` mete 10 fallos a propósito; los 10 se detectan | Comprobado |
| Plugin compila contra Paper 26.1.2 | GitHub Actions «Compilar plugins» | Comprobado |
| Protecciones (romper, explosiones, fuego, cofres, PvP, monstruos) | Revisión del código de `VillageGuard.java` | Revisado en código, **sin prueba en un servidor** |
| Construcción en un mundo real (sin congelar, cancelar, deshacer, continuar) | Revisión del código | Revisado en código, **sin prueba en un servidor** |
| Capturas reales del juego (isométrica, frente, lado, cenital, spawn) | Hace falta tu Minecraft | **No hecho** |

Este entorno no puede descargar Paper ni el juego (papermc.io y los servidores de Mojang están bloqueados), así
que no hay servidor ni cliente aquí. **Las imágenes que acompañan esta auditoría son renders del mapa hechos con
Python, no capturas del juego, y no cuentan como validación visual.** Para las capturas reales, ver el punto 9.

## 2. Errores encontrados

| ID | Módulo | XYZ | Tipo | Gravedad | Arreglo | Estado |
|---|---|---|---|---|---|---|
| AUD-01 | ayuntamiento | -10, 66, -28 | La jardinera de una ventana (trampilla en el suelo y maceta a la altura de la cabeza) quedaba justo delante de la puerta: no se podía entrar | alta | `building()` quita la jardinera si cae delante de la puerta | Corregido |
| AUD-02 | biblioteca | 10, 66, -28 | Lo mismo que AUD-01 | alta | Igual que AUD-01 | Corregido |
| AUD-03 | ayuntamiento | -18, 66, -33 | Planta alta cerrada: sin escalera y a oscuras | media | Escalera de mano pegada a una pared lateral, cama, alfombra, farol y maceta | Corregido |
| AUD-04 | biblioteca | 18, 66, -23 | Planta alta cerrada | media | Igual que AUD-03 | Corregido |
| AUD-05 | casa-noroeste | -33, 66, -15 | Planta alta cerrada | media | Igual que AUD-03 | Corregido |
| AUD-06 | casa-suroeste | -24, 66, 17 | Planta alta cerrada | media | Igual que AUD-03 | Corregido |
| AUD-07 | casa-sur | 14, 66, 34 | Planta alta cerrada | media | Igual que AUD-03 | Corregido |
| AUD-08 | suelo / caminos | 1.936 celdas (ej. -13, 65, -48) | Suelo por donde se anda sin luz de bloques: ahí podrían aparecer monstruos de noche y se ve oscuro | media | 19 farolillos de jardín (valla y farol) colocados donde más zona oscura iluminan; en la franja de fuera del seto, 11 bloques de luz invisibles encima del seto. Se colocan al final, después del pulido | Corregido |
| AUD-09 | casa-suroeste | -28, 69, 11 | El pulido quitaba el farol de la puerta (no tenía apoyo) y la entrada quedaba a oscuras | baja | Cubierto por AUD-08: la luz se mide con todo ya pulido | Corregido |
| AUD-10 | pulido | (todo) | El plano decía que el pulido «tenía» ~904 escaleras de madera oscura. No era geometría nueva: el pulido solo recalcula la forma de las escaleras (`shape`) y las conexiones de vallas, y eso cambiaba el dueño del bloque. No deformaba ni destruía otros módulos | baja | Un cambio que solo toca el estado ya no cambia el dueño. El plano lista aparte los 2.297 cambios de estado y los 41 cambios de geometría del pulido, uno por uno | Corregido |
| AUD-11 | plugin (Village) | - | La construcción no se podía cancelar ni deshacer, y si el servidor se apagaba a medias, al arrancar se medía el terreno ya modificado | alta | Copia del terreno original antes de tocar nada (`VillageBackup`), avance guardado cada 5 s, continuación al arrancar, `/ns pueblo cancelar` y `/ns pueblo restaurar confirmar`, y vuelta atrás automática si algo falla | Corregido |
| AUD-12 | plugin (mensajes) | - | Con un `config.yml` antiguo, los mensajes nuevos salían vacíos (se pedían con un valor por defecto vacío y no se usaban los del plugin) | baja | Se leen sin valor por defecto: se usan los que trae el plugin | Corregido |
| AUD-13 | (integración) | 5, 65, 14 | No había sitio para anuncios ni novedades | baja | Tablón de anuncios de madera mirando a la plaza; el texto sale de `village.announcements` y se cambia con `/ns reload` | Corregido |

No se encontraron choques entre módulos, bloques flotantes, bloques o propiedades inválidas en 26.1.2, agua que
se escape, tierra de cultivo sin agua, huecos en paredes o tejados, ni nada fuera de los límites.

## 3. Estructura (fase 2)

Revisado edificio por edificio por `check.py`: paredes de la planta baja sin huecos, tejado que cubre todo el
interior, suelo en G+1, puertas con sus dos mitades y apoyo, escaleras con la forma que les daría el juego
(2.324 vallas, paneles, muros y escaleras recalculados con las reglas de Minecraft), faroles con apoyo, plantas
sobre tierra, nada flotante. Resultado: sin errores en los 7 edificios, el mercado, el pozo, la granja, la
fuente, el seto y los árboles. El detalle está en [revision-pueblo.md](revision-pueblo.md).

## 4. Jugabilidad (fase 4)

Recorrido desde el spawn sin diagonales ni saltos de parkour (el caso más estricto):

- Spawn: suelo firme, dos bloques libres, 3×3 despejado, mirando a la fuente (yaw 180) y con la fuente a la vista.
- Las 7 puertas tienen paso desde fuera y hacia dentro; las 7 plantas bajas y las 5 plantas altas se alcanzan.
- Granja: 195 celdas de cultivo alcanzables por sus dos puertas de valla.
- Comerciante del mercado: a menos de 3 bloques de un sitio alcanzable.
- Mina: la boca del pozo está libre y se alcanza, y la escalera de mano que pone el plugin tiene pared arriba.
- Las cuatro salidas del pueblo se alcanzan.

## 5. Seguridad (fase 5)

Iluminación: de las 7.331 celdas por las que se anda, ninguna en la que pueda aparecer un monstruo queda sin luz
de bloques. La luz se calcula como en el juego (baja 1 por bloque, los bloques opacos la paran, hojas y agua
la bajan 1 más), con una aproximación: losas, escaleras y vallas dejan pasar la luz.

Protecciones: revisadas en el código de `VillageGuard.java`, **no probadas en un servidor**:

| Protección | Dónde |
|---|---|
| Romper y poner bloques (salvo admins con `networksurvival.build`; la mina se puede picar) | `onBreak`, `onPlace`, cubos |
| Cofres, barriles y bloques editables (atriles, macetas, carteles, camas, trampillas) | `onInteract` |
| Marcos, soportes de armadura y el comerciante | `onInteractEntity`, entidades colgantes |
| Explosiones (no rompen nada del pueblo salvo la mina) | `onExplode` |
| Fuego: quemarse, prender, propagarse | `onBurn`, `onIgnite` |
| Agua y lava de fuera | `onFlow` |
| Monstruos: no aparecen de forma natural dentro, no atacan a jugadores dentro | `onSpawn`, objetivo y daño |
| Pistones y dispensadores desde fuera | `onPistonExtend`, `onPistonRetract` |
| PvP dentro del pueblo | `onPvp` |
| Terrenos de GriefPrevention que toquen el pueblo (+8 bloques) | gancho de GriefPrevention |

## 6. Rendimiento y recuperación (fase 6)

- Chunks cargados en segundo plano (`getChunkAtAsync`) y retenidos con tickets solo mientras se construye.
- Pegado repartido: 30 ms por tick como máximo; copia del terreno: 20 ms por tick y la codificación y el
  archivo en otro hilo.
- Antes de tocar un bloque se guarda la copia del terreno original en
  `plugins/NetworkSurvival/backups/pueblo_X_Z.bin` (bloques y biomas; se escribe a un temporal y se renombra).
- Todas las fases se pueden repetir sin duplicar nada: escriben en posiciones fijas, quitan los carteles y el
  comerciante antes de ponerlos, y las alturas del terreno se miden siempre en la copia original.
- El avance (fase e índice) se guarda en `village.progress` cada 5 s. Si el servidor se apaga a medias, al
  arrancar se continúa desde ahí.
- Si algo falla, o un admin escribe `/ns pueblo cancelar`, se pega la copia y el terreno queda como estaba.
- Límite conocido: la copia no guarda el contenido de cofres naturales que hubiera en el terreno ni las
  entidades.

Nada de esto se ha probado todavía en un servidor real; solo compila.

## 7. Interiores (fase 7)

Planta baja sin cambios (mostrador y atril, mesa de encantamientos y estanterías, horno y mesas de la herrería).
Planta alta de las 5 casas de dos plantas: escalera de mano, cama, alfombra de 3×2, farol de pie y una maceta.
Nada más, para no recargar.

## 8. Integración con el Survival (fase 8)

| Espacio | Dónde | Qué hay |
|---|---|---|
| Bienvenida | Spawn, delante de la fuente | Cartel flotante con /sethome, /home, pala de oro, /tpa |
| Información para nuevos | Ayuntamiento | Cartel con /rules y /help |
| Mercado y comerciantes | Mercado, 3 puestos | Comerciante (abre /tienda) |
| Granja comunal | Suroeste | Cultivos que se replantan solos |
| Biblioteca | Norte | Mesa de encantamientos con 15 estanterías |
| Herrería | Este | Yunques, mesa de herrería, afiladora, cortapiedras |
| Acceso a la mina | Caseta de la mina | Pozo con escalera a la mina pública |
| Anuncios | Tablón junto a la plaza | Texto de `village.announcements` |

No se añadieron personajes nuevos ni sistemas nuevos: el tablón usa los mismos carteles flotantes
(`TextDisplay`) que ya ponía el plugin.

## 9. Capturas reales (pendiente)

Con el pueblo construido en tu servidor, un admin puede ir a cada punto fijo con:

```
/networksurvival pueblo vista 1    isométrica
/networksurvival pueblo vista 2    frente (desde el sur)
/networksurvival pueblo vista 3    lado (desde el este)
/networksurvival pueblo vista 4    cenital
/networksurvival pueblo vista 5    el spawn, como lo ve un jugador nuevo
```

En modo espectador y con F1 (sin interfaz), una captura en cada punto. Con esas cinco capturas se puede hacer la
revisión visual de verdad.

## 10. Pruebas y regeneración

```
python tools/survivalgen/check.py       revisión completa (sale con código 1 si hay errores)
python tools/survivalgen/test_check.py  mete 10 fallos y comprueba que el revisor los detecta
python tools/survivalgen/plano.py       regenera el mapa, el plano y el informe de revisión
python tools/survivalgen/render.py      renders del mapa (no son capturas del juego)
```

Después de cambiar el generador: ejecutar `plano.py` y subir `village.mcnmap`, `pueblo-plano.md` y
`revision-pueblo.md`. La CI falla si no coinciden con el código.

En el servidor: `/networksurvival pueblo confirmar` reconstruye el pueblo en el mismo sitio (usa la copia del
terreno original para medir alturas, así que sale igual y no duplica nada).
