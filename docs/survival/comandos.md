# Guía de comandos · Botanic Survival

Lista de todos los comandos del Survival (plugin NetworkSurvival) al 2026-12-12, rama `claude/project-thread-lu06wi`.
En el juego: `/survival` muestra la ayuda de jugadores y `/ns ayuda` la del staff. Todos tienen autocompletado con Tab.
Los menús se abren como cofre en Java y como formulario en Bedrock.

Marcado con ★: nuevo en las Fases 7 y 8. Nada de eso se ha probado en vivo todavía (ver TAREAS).

## Jugadores

### Lo básico
| Comando | Qué hace |
|---|---|
| `/survival` | Ayuda con los comandos |
| `/menu` | Todo el Survival en un menú |
| `/spawn` | Volver a la plaza (cuesta dinero) |
| `/pueblo` | Guía del pueblo: dónde está cada cosa |
| `/brote` | Tutorial de 10 pasos por el pueblo |
| `/pack si` · `/pack no` | Elegir si quieres el pack de modelos de la Marchitez |

### Dinero y comercio
| Comando | Qué hace |
|---|---|
| `/dinero` · `/pagar <jugador> <cantidad>` · `/topdinero` | Tu dinero, pagar y los más ricos |
| `/tienda` · `/tienda precios` · `/vender todo\|mano\|<mineral> [cantidad]` | Tienda de minerales |
| `/banco depositar\|retirar <n\|todo>` | Guardar dinero con interés |
| `/subasta` · `/subasta vender <precio>` · `/subasta mias` · `/subasta recoger` | Subastas entre jugadores |
| `/contrato` · `/contrato crear <material> <cantidad> <pago>` · `/contrato cancelar` | Tablón de encargos con pago en garantía |
| `/buzon` · `/buzon recoger` | Lo que te llegó (premios, reliquias, entregas) |
| `/loteria` · `/loteria comprar <cantidad>` | Lotería del domingo |
| `/cajas` | Abrir cajas con tus llaves |
| `/indice` | Índice Botánico: dinero en circulación y precios |
| `/apoyar` | Tienda del servidor (Stripe y Clip) |

### Progreso
| Comando | Qué hace |
|---|---|
| `/habilidades` · `/talentos` · `/logros` | Niveles 1-50, árbol de talentos, logros |
| `/profesion` · `/profesion elegir <vocación>` | Vocaciones (minero, leñador, granjero, pescador, cazador, explorador, artesano) |
| `/misiones` | 3 misiones del día y ★ la misión de tu vocación |
| `/diario` | Recompensa diaria con racha |
| `/temporada` · `/pase` | Temporada y Pase (★ XP doble los últimos 7 días) |
| `/bestiario` · `/bitacora` | Rangos por monstruo; páginas de lore |
| `/herramientas` · `/mejorar` · `/reparar` | Herramientas de área (★ martillo 3 de ancho × 2 de alto), mejoras y reparación |
| `/accesorios` · `/esencias` · `/taberna` | Amuletos, esencias, bebidas |
| ★ `/reliquias` | Tus runas (2 activas a la vez; se apagan en combate) |
| ★ `/titulo` · `/titulo quitar` | El título que sale antes de tu nombre en el chat |
| ★ `/regreso` | Si volviste tras 14 días: resumen y 3 misiones de regreso |
| `/cosmeticos` · `/booster` · `/booster gracias` · `/booster canjear` | Cosméticos, boosters globales y Puntos de Gratitud |
| `/top [misiones\|racha\|minerales\|monstruos]` | Rankings |

### Contenido y eventos
| Comando | Qué hace |
|---|---|
| `/mina` · `/mina ir` · `/recursos` | Mina pública y mundo de recursos |
| `/mazmorra` · `/mazmorra entrar <id>` · `unirse` · `empezar` · `salir` · `ranking` | Mazmorras con oleadas y jefe (Pesadilla I-V) |
| `/grietas` | Grietas de la Marchitez abiertas |
| `/desafio` · `/desafio unirse\|salir` | Jefes de evento (Wither de Raíces, Guardián Profundo) |
| ★ `/raid` · `/raid unirse` · `/raid salir` | Raid de temporada "Corazón de la Marchitez" (desde la semana 10) |
| `/koth` | Dónde está la zona KOTH y quién la lleva |
| `/evento` · `/calendario` · `/gaceta` | Evento activo, calendario semanal, Gaceta de la semana |
| ★ `/duelo <jugador> <apuesta>` · `aceptar` · `rechazar` | Duelo con apuesta |
| ★ `/duelo clasificatorio <jugador>` · `/duelo ranking [bedrock]` | Duelo con puntos (ELO) cuando la Aldea termina el Coliseo |
| ★ `/anfitrion` · `crear <premio> <minutos> <nombre>` · `premiar <jugador>` · `cancelar` · `ir <id>` | Eventos de jugadores con premio en garantía (reputación 10+) |

### Comunidad
| Comando | Qué hace |
|---|---|
| `/ciudad` (`crear`, `invitar`, `unirse`, `ir`, `info`, `depositar`, `retirar`, `anexar`, `ascender`…) | Ciudades sobre tus terrenos |
| `/nacion` (`fundar`, `invitar`, `unirse`, `guerra`, `tributo`, `maravilla`…) | Naciones de ciudades |
| `/clan crear <nombre> <etiqueta>` · `/cc <mensaje>` | Clanes y su chat |
| `/gremio` · `/gremio elegir <gremio>` | Gremios de oficio y Encargo semanal |
| `/proyectos` | Proyectos de la Aldea (donar entre todos) |
| `/gracias <jugador>` | +1 de reputación, una vez al día |
| `/mentor apadrinar <jugador>` · `/mentor aceptar` | Mentoría |

## Modo staff (`networksurvival.staff`: HELPER en adelante) ★

| Comando | Qué hace |
|---|---|
| `/staff` (`/sm`, `/modostaff`) | Entrar o salir del modo staff: guarda tu inventario, te hace invisible y te da las herramientas |
| `/staff ir <jugador>` · `/staff azar` | Ir con un jugador (o uno al azar que no sea del staff) |
| `/staff ver <jugador>` | Ver su inventario y armadura (solo lectura) |
| `/staff ender <jugador>` | Ver su cofre de ender (MODERATOR en adelante) |
| `/staff congelar <jugador>` | Congelar o descongelar (no se mueve ni usa comandos; si sale, avisa al staff) |
| `/staff vanish` | Invisible sí/no |
| `/staff registro [jugador]` | Últimas acciones del staff (también desde la consola) |
| `/co i`, `/co lookup`, `/co rollback` | CoreProtect: quién puso o rompió un bloque (HELPER), deshacer (MODERATOR) |
| `/ban`, `/mute`, `/kick`, `/warn`, `/reportes`, `/sc`, `/alts` | Moderación de la network (NetworkCore), igual que antes |

Con las herramientas en la mano: clic derecho a un jugador (inspeccionar o congelar) o al aire (lista de jugadores; así
funciona también en Bedrock).

## Staff (`networksurvival.admin`)

| Comando | Qué hace |
|---|---|
| `/ns ayuda` · `/ns info` · `/ns estado` | Ayuda, estado del Survival, TPS y base de datos |
| `/ns reload [módulo\|all]` | Recargar config (módulos: economia, xray, diversion, eventos, cajas, pueblo, borde, antialt, monstruos, combate, habilidades, modelos, ciudades, pack, koth, proyectos, gremios, calendario, naciones, asedio, pase, gaceta, desafio, raid, anfitrion, boosters, cosmeticos, tienda, esquemas) |
| `/ns dinero dar\|quitar\|poner <jugador> <cantidad>` · `/ns economia <jugador>` | Cambiar dinero (queda en el ledger) y ver movimientos |
| `/ns tienda precio <item> <compra> <venta>` · `/ns tienda quitar <item>` | Precios de la tienda |
| `/ns llave <jugador> <caja> [cantidad]` | Dar llaves |
| `/ns cosmetico <jugador> <id>` · `/ns booster <jugador> <tipo> [min]` | Dar cosméticos o boosters |
| ★ `/ns reliquia <jugador> <runa>` | Dar una reliquia (raices, luciernaga, eco, savia, pluma, guia) |
| `/ns evento <id>\|parar` · `/ns koth [parar]` · `/ns gaceta` | Forzar eventos, KOTH o la Gaceta |
| `/ns jefe <id>` · `/ns jefe mundo` · `/ns desafio wither\|guardian` | Invocar jefes para probar |
| ★ `/ns raid` | Abrir la raid ya (sin esperar la semana ni el mínimo de jugadores) |
| `/grietas abrir\|cerrar` | Abrir o cerrar grietas |
| `/ns mina reiniciar` · `/ns recursos [reiniciar confirmar]` | Mina y mundo de recursos |
| `/ns pueblo confirmar\|cancelar\|vista <1-5>\|restaurar confirmar` | Pueblo del spawn |
| `/ns npc crear <id> <comando…>` · `quitar <id>` · `lista` | NPC que abren un comando |
| `/ns menu-test` | Menú de prueba (cofre y formulario) |
| `/buildaldea` · `/setspawn` · `/spawn <jugador>` | Construir en el pueblo, fijar el spawn, mandar a alguien |

## Para que funcione lo nuevo en la PC

1. Bajar la rama y correr `dev/deploy.ps1` (compila y reinicia **solo** el Survival). Flyway aplica V15 y V16 solo al
   arrancar; el `config.yml` se migra solo hasta la versión 37 sin borrar lo que se haya editado.
2. Reiniciar Velocity una vez, cuando convenga, para que salgan los títulos en el chat (T7.4) y se copie el `ranks.txt`
   nuevo; después `networkcore setupranks` en la consola del proxy para los permisos del staff (modo staff, CoreProtect,
   avisos de Grim).
3. `setup.ps1` baja Chunky; para pregenerar el mundo: `/chunky radius 5000` y `/chunky start` en el Survival.
4. Probar con la lista "Pruebas en vivo pendientes" de `docs/TAREAS.md`.
