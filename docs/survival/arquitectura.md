# Botanic Survival: arquitectura por módulos

Estado: Fase 0 en código (2026-12-10). Compila en GitHub Actions; falta probarla en vivo.

El Survival es **un solo plugin** (`NetworkSurvival.jar`) dividido en módulos Botanic. Cada módulo tiene sus
clases, su sección en `config.yml` y sus tablas en MariaDB. Separarlos en plugins distintos no aporta nada mientras
haya un solo servidor Survival; se puede hacer después sin cambiar los datos.

## Módulos y clases

| Módulo | Responsabilidad | Clases hoy | Config | Datos |
| --- | --- | --- | --- | --- |
| Botanic Core | Arranque, base de datos, paleta y mensajes | `NetworkSurvival`, `BotanicDb`, `Botanic`, `Commands` | `messages`, `spawn`, `first-join` | `botanic_meta`, `database.json` |
| Botanic Economy | Tienda oficial, venta, recompensas por monstruos, subastas, cajas | `Shop`, `ShopForms`, `Auctions`, `AuctionForms`, `Crates`, `CrateForms` | `shop`, `mob-rewards`, `subastas`, `cajas` | `botanic_auctions`, `botanic_auction_claims`; el dinero sigue en EssentialsX (vía Vault) |
| Botanic Protection | Protección del pueblo, enlace con GriefPrevention, anti-xray | `VillageGuard`, `AntiXray` | `anti-xray`, `village` | claims en GriefPrevention |
| Botanic Quests | Recompensa diaria, misiones, rankings | `Fun`, `FunForms`, `PlayerStore` | `diario`, `misiones` | `botanic_players`, `botanic_player_keys` |
| Botanic Events | Eventos automáticos | `Events` | `eventos` | — |
| Botanic Village (parte de Core) | Pueblo inicial, mina, copia del terreno | `Village`, `VillageBackup`, `Mine` | `village`, `mine`, `world-border` | `plugins/NetworkSurvival/backups` |
| Botanic Economy (registro) | Cada movimiento de dinero del Survival; aviso de ganancias anormales | `Ledger` | `economia` | `botanic_transactions` (o `registros/economia-*.log` sin MariaDB) |
| Botanic Analytics | Muestra por minuto de TPS, ms por tick, jugadores, memoria, chunks y entidades; aviso de TPS bajo | `Monitor` | `monitoreo` | `botanic_stats` (30 días) |
| Botanic Economy (banco) | Cuentas de jugadores y de ciudades, interés diario | `Bank`, `BankForms` | `banco` | `botanic_bank` |
| Botanic Economy (tiendas de jugadores) | Cofres-tienda | QuickShop-Hikari (Modrinth) | su propia config | su propia base de datos |
| Botanic Worlds | Mundo de recursos reiniciable, `/recursos` a un sitio seguro al azar | `Resources` | `recursos` | `recursos.yml`, `recursos-viejos/` |
| Botanic Protection (ciudades) | Ciudades y naciones sobre terrenos de GriefPrevention | `Cities`, `GpBridge` | `ciudades`, `naciones` | `botanic_cities`, `botanic_city_members`, `botanic_city_claims`, `botanic_nations`; banco `c:<id>` |
| Botanic Social (clanes) | Clanes con etiqueta y chat, sin fuego amigo entre aliados | `Clans` | `clanes`, `social` | `botanic_clans`, `botanic_clan_members` |
| Botanic Skills | Habilidades, profesiones, logros y temporadas | `Progress` (datos en `PlayerStore`) | `habilidades`, `profesiones`, `logros`, `temporada` | `botanic_player_skills`, `botanic_player_achievements`, `botanic_player_profile` + `jugadores.yml`; `temporadas.yml` |
| Botanic Menus | Menús de cofre (Java) y formularios (Bedrock) | dentro de cada módulo (`*Forms`, clases `Menu`) | — | — |
| Botanic NPCs | Aldeanos quietos que abren un comando al tocarlos | `Npcs` | `npcs` | config (`npcs.<id>`) |
| Botanic Events (jefes) | Jefes con barra, habilidades y premio por daño; jefe del mundo en recursos | `Bosses` | `jefes`, `jefe-mundo` | — |
| Botanic Events (mazmorras) | Mundo vacío con salas, grupos, oleadas, jefe final y premios | `Dungeons` | `mazmorras` | `mazmorras.yml` (salas construidas) |
| Botanic Analytics (panel) | Estadísticas de 24 h en el panel: TPS, jugadores, dinero, banco, ciudades, clanes | `tools/panel` (`/api/stats`) | — | lee `botanic_stats`, `botanic_transactions`, `botanic_bank`… |

Las clases siguen en el paquete `com.minecaftnetwork.survival`. Se pasan a un paquete por módulo cuando se toca cada
módulo en su fase, para no mover código probado sin necesidad.

## Interfaces entre módulos

- `NetworkSurvival.db()` → `BotanicDb`: `available()`, `write(qué, trabajo)` (en segundo plano, en orden),
  `runSync(trabajo, segundos)` (solo al encender y al apagar), `transaction(...)`.
- `Botanic.MM`: el MiniMessage de todos los textos. Cambia `<green>`, `<dark_green>`, `<gray>`, `<white>` y `<gold>`
  por la paleta, y añade `<bosque>`, `<esmeralda>`, `<salvia>`, `<crema>`, `<madera>` y `<madera-clara>`.
- `NetworkSurvival.shop()`: `pay`, `withdraw`, `payOffline`, `balance`, `money` (economía por Vault).
- `NetworkSurvival.fun()`: `progress(...)`, `data(uuid)`, `changed()` (guarda en 1 segundo).

## Base de datos

Misma base que LuckPerms y NetworkCore (`minecaft_network`, usuario `mcn`). `scripts/setup.ps1` escribe
`runtime/survival/plugins/NetworkSurvival/database.json`.

| Tabla | Qué guarda |
| --- | --- |
| `botanic_meta` | Hora del último guardado de cada módulo (`players_saved_at`, `auctions_saved_at`) |
| `botanic_players` | Racha diaria, misiones del día, estadísticas |
| `botanic_player_keys` | Llaves de cajas por jugador |
| `botanic_auctions` | Ventas activas (objeto en bytes de Paper) |
| `botanic_auction_claims` | Objetos por recoger |

**Doble copia.** Cada guardado escribe MariaDB y también el YAML de siempre (`jugadores.yml`, `subastas.yml`), con
la hora del guardado (`_guardado`). Al encender se carga la copia más nueva. Así:

- la primera vez, MariaDB está vacía y se copian los YAML (no se borran);
- si MariaDB se cae, el Survival sigue con los YAML y al volver se pone al día;
- si alguna escritura falla, se avisa en la consola y la otra copia tiene los datos.

**Cuándo se guarda.**

- Subastas: en cada venta, compra, cancelación, recogida y caducidad.
- Llaves, recompensa diaria y misión pagada: en 1 segundo.
- Lo demás: cada 5 minutos.
- Todo, al apagar.

Las escrituras van en un hilo propio, en orden y en transacción. El hilo de Minecraft no espera, salvo al encender y
al apagar (con límite de tiempo).

## Seguridad con plugins de terceros (Fase 1)

Se instalan con `setup.bat` desde Modrinth, con la versión fijada en `versions.lock.json`. Ambos publican versión
para Paper 26.1.2 (comprobado el 2026-12-09):

- **CoreProtect** registra cada bloque puesto, roto o sacado de un cofre. `/co inspect` y `/co rollback` sirven para
  investigar y revertir un grief.
- **GrimAC** es el anticheat. Con Floodgate presente, no revisa a los jugadores Bedrock (su movimiento es distinto).

## Mundo de recursos (Fase 2)

- `/recursos` busca un sitio seguro al azar dentro del borde (radio 3000) y te lleva con la espera de `/spawn`. Se
  puede usar cada 30 s.
- Cada 7 días se reinicia, con avisos a 60, 30, 10, 5 y 1 minuto. Los que estén dentro vuelven al spawn. El mundo se
  descarga y su carpeta se mueve a `recursos-viejos/<fecha>`, donde se guardan las 2 últimas copias. Después se crea
  uno nuevo con otra semilla.
- Si algo falla (no se descarga o no se puede mover la carpeta), el mundo viejo se queda como estaba y se reintenta
  en 1 hora.
- No se puede reclamar terreno ahí (se bloquea el evento de GriefPrevention).
- Staff: `/ns recursos`, para ver cuánto falta, y `/ns recursos reiniciar confirmar`.
- `backup.bat` no copia `recursos-viejos`.

## Banco y tiendas de jugadores (Fase 3)

- `/banco`, `/banco depositar <n|todo>` y `/banco retirar <n|todo>`. En Bedrock, `/banco` abre un formulario.
- El dinero del banco solo existe en MariaDB. Sin MariaDB, el banco se cierra en lugar de guardar en otro sitio.
- Depositar cobra primero y después suma, y devuelve el dinero si falla. Retirar resta solo si alcanza (una sentencia)
  y después paga, y vuelve a sumar si el pago falla. Un jugador no puede tener dos operaciones a la vez.
- Interés: 0,2 % diario, con tope de 200 al día y como mucho 7 días acumulados. Se cobra al entrar.
- Tiendas de jugadores: **QuickShop-Hikari** (versión para Paper 26.1.2 en Modrinth), sobre la misma economía (Vault).
  Se crean poniendo un objeto en un cofre y haciendo clic con él. Respeta los terrenos de GriefPrevention.

## Ciudades, naciones y clanes (Fase 4)

**Ciudades.** No tienen protección propia: usan los terrenos de GriefPrevention.

- `/ciudad crear <nombre>` se usa dentro de un terreno propio de al menos 400 bloques de área y cuesta 5000.
- El alcalde puede `/ciudad anexar` más terrenos suyos (10 como máximo).
- Los ciudadanos reciben permiso de construir en todos los terrenos de la ciudad. Al salir o ser expulsados, se les
  quita.
- Roles: alcalde, asistente (invita, expulsa y fija el punto de aparición) y ciudadano.
- Banco de la ciudad: cualquiera deposita y solo el alcalde retira. Al disolver, el saldo pasa al alcalde.
- Chat: `/ciudad c <mensaje>`. Punto de aparición: `/ciudad ir`.

**Naciones.** Las fundan alcaldes con `/nacion crear <nombre>` (cuesta 20000). La capital invita y expulsa ciudades.

**Clanes.** Son independientes de las ciudades.

- `/clan crear <nombre> <etiqueta>` (cuesta 1000), con un máximo de 20 miembros.
- Chat: `/cc <mensaje>`.

**Amigos y grupos** ya existen en NetworkCore (proxy) para toda la network y no se duplican.

**Fuego amigo** (`social.fuego-amigo: false`): no se daña a alguien del mismo clan, ciudad o nación, incluso con
flechas.

GriefPrevention se usa por reflexión: si falta o cambia, las ciudades no anexan terrenos y la consola lo dice.

## Habilidades, profesiones, logros y temporadas (Fase 5)

**Habilidades.** Seis: minería, tala, agricultura, pesca, combate y excavación, con nivel máximo 50.

- Suben con bloques naturales (los puestos por jugadores no cuentan) y con monstruos que no salen de jaulas.
- Cada nivel da +0,5 % de doble botín, con tope del 25 % y nunca con toque de seda. En combate da +0,4 % de daño a
  monstruos, con tope del 20 %.
- Comando: `/habilidades`.

**Profesión.** `/profesion elegir <minero|lenador|granjero|pescador|cazador|explorador>`.

- Da +50 % de experiencia en su habilidad.
- Minero y cazador ganan además +10 % de dinero vendiendo minerales y cazando monstruos.
- Para cambiarla hay que esperar 7 días.

**Logros.** Están definidos en `config.yml` (`logros:`), pagan dinero una sola vez y se revisan cada 30 s. Comando:
`/logros`.

**Temporadas.** Nombre y fechas en `config.yml`.

- Puntos: misión 10, todas las misiones del día 20, diario 5, nivel de habilidad 3 y logro 15.
- Al llegar a la fecha de fin se premia a los 3 primeros (dinero y llaves), una sola vez (`temporadas.yml`).
- Comando: `/temporada`.

## NPCs, jefes y mazmorras (Fase 6)

- NPCs: `/ns npc crear <id> <comando>` pone un aldeano quieto donde estás; al tocarlo, el jugador ejecuta ese comando
  (por ejemplo `banco`, `tienda`, `mazmorra`). No recibe daño. Se revisan cada 5 minutos y al cargar su chunk.
  `/ns npc quitar <id>` y `/ns npc lista`.
- Jefes: monstruos de Minecraft con mucha vida y daño, barra de jefe a 48 bloques y una habilidad cada pocos segundos
  (invocar, salto, veneno, fuego, embestida). El dinero se reparte según el daño (mínimo 5 %) y las llaves van a quien
  más dañó. Jefe del mundo: cada `jefe-mundo.cada-horas` en el mundo de recursos si hay `minimo-jugadores`; se va a los
  30 minutos. `/ns jefe <id>` invoca uno delante del staff. Los que quedan de un reinicio se quitan al cargar.
- Mazmorras: mundo vacío `mazmorras` (se conserva el inventario). Cada mazmorra tiene una sala de 41x41 que el plugin
  construye la primera vez (en x = número × 256). `/mazmorra entrar <id>` paga la entrada y abre un grupo 20 s;
  `/mazmorra unirse <líder>`, `/mazmorra empezar`, `/mazmorra salir`. Oleadas, luego el jefe; si ganan, cada uno recibe
  dinero, llaves y 15 puntos de temporada. Si se acaba el tiempo o no queda nadie, se pierde. Al apagar el servidor
  se devuelve la entrada. Ahí no se rompen ni ponen bloques y solo se entra con `/mazmorra`.

## Nombre visible y estadísticas (Fase 7)

- El nombre visible pasa de "Botánica" a "Botanic Network" (mensajes, MOTD, TAB, prefijos, panel). Los nombres
  internos (`NetworkSurvival`, `minecaft_network`, `BotanicaBot`) no cambian.
- `setup` cambia ese texto en las configuraciones ya instaladas (proxy, TAB, NetworkCore, lobby, survival, EssentialsX)
  y guarda una copia `.bak-botanic` la primera vez. Los letreros flotantes del pueblo ya construido se renombran solos
  al cargar.
- Panel (`panel.bat`): sección "Survival · estadísticas (24 h)" que lee MariaDB con el cliente que trae la instalación.

## Anti-xray

`AntiXray` escribe al encender, antes de cargar los mundos:

- `world/dimensions/minecraft/overworld/paper-world.yml`;
- `world/dimensions/minecraft/the_nether/paper-world.yml`;
- `world/dimensions/minecraft/the_end/paper-world.yml`.

Usa los valores de PaperMC (engine-mode 1; End desactivado). Si el archivo ya tiene `anti-xray:`, no lo toca. Se
apaga con `anti-xray.activado: false`. Fuente: https://docs.papermc.io/paper/anti-xray/

## Pruebas pendientes (todas las fases)

1. Arranque con MariaDB: el log dice `MariaDB conectada` y `Jugadores: N copiados de jugadores.yml a MariaDB`.
2. Reinicio: el log dice `cargados de MariaDB` y los datos coinciden.
3. Subasta, compra y caducidad: las tablas y `subastas.yml` coinciden.
4. Corte de MariaDB con el Survival encendido: el juego sigue y la consola avisa; al reiniciar se recupera.
5. Anti-xray: los `paper-world.yml` existen y un cliente con x-ray no ve minerales escondidos.
6. Paleta: menús y mensajes en Java y Bedrock.
7. Registro de economía: vender, comprar, subastar y cobrar `/diario`; `/ns economia <jugador>` lo muestra.
8. `/ns estado` y filas en `botanic_stats` cada minuto.
9. CoreProtect: romper un bloque y verlo con `/co inspect`. GrimAC carga sin errores y no expulsa a Bedrock.
10. `/recursos` lleva a un sitio seguro; `/ns recursos reiniciar confirmar` crea un mundo nuevo y guarda el viejo.
11. Banco: depositar, retirar, `todo`, retirar más de lo que hay; formulario en Bedrock.
12. QuickShop: crear una tienda, comprar y vender entre dos jugadores.
13. Ciudades: crear en un terreno propio, invitar y que el invitado pueda construir; salir y que ya no pueda. Naciones y
    clanes: crear, invitar, chat y fuego amigo.
14. Habilidades: subir de nivel picando, doble botín (y no con toque de seda), profesión, un logro y puntos de
    temporada.
15. NPC: crear uno con `/ns npc crear banquero banco`, tocarlo en Java y en Bedrock, reiniciar y que siga ahí.
16. Jefe: `/ns jefe guardian-raices`, barra visible, habilidades, premio repartido al matarlo.
17. Mazmorra: entrar, unirse con otro jugador, pasar oleadas y jefe, premio y vuelta al spawn; morir dentro (no se
    pierde el inventario); intentar entrar con `/tp` sin partida (se bloquea).
18. Nombre: MOTD, TAB, prefijo del chat y letreros del pueblo dicen "Botanic".
19. Panel: la sección de estadísticas muestra datos con MariaDB encendida.

## Economía v2 y herramientas

- Mina pública más pobre y sin diamantes (se rellena cada 30 min o al 80 % minado). Los diamantes se buscan en el mundo
  de recursos; el Mercado los compra a $100.
- Regla de precios: el Mercado paga un tercio de lo que cobra. Además de minerales compra cosechas, pescado y botín de
  monstruos (28 objetos, ordenados por grupo).
- `version-economia: 2`: un config.yml anterior recibe una sola vez la mina, los precios, las recompensas diarias y el
  tope de monstruos nuevos, con copia `config.yml.bak-economia-v2`.
- `/herramientas` (clase `Tools`, formulario en `ToolForms`): martillo 3x3, pala excavadora 3x3, hacha de leñador,
  azada de jardinero (cosecha y replanta 3x3) y varita de venta (vende un cofre o barril, 50 usos). Los bloques extra
  se rompen con `Player#breakBlock` (pasan por GriefPrevention y CoreProtect). En el pueblo, la mina y las mazmorras no
  hay efecto en área.
20. Herramientas: comprar cada una, usarla fuera del pueblo, comprobar que en la mina pública pica de uno en uno y que en
    el terreno de otro jugador no rompe nada.
21. Economía v2: el log dice `Economía v2 aplicada` una vez; `/tienda` muestra 28 objetos; la mina no saca diamantes.

## Esencias, mejoras, accesorios y texturas

- `Items`: esencias (piedra, bosque, cosecha, mar, sombra) salen al subir una habilidad, con la probabilidad de
  `esencias.por-habilidad`; el fragmento de estrella sale de jefes y mazmorras (`premio.esencias`).
- `/mejorar` (`mejoras.<herramienta>.nivel-N`): nivel II diamante y III netherita con encantamientos; la varita se recarga.
- `/accesorios` (`accesorios.lista`): hasta 3 activos desde el inventario; efectos de poción que se renuevan cada 2 s y,
  para vida y suerte, modificadores de atributo que se quitan al salir o al soltar el accesorio.
- Esencias, accesorios y herramientas no sirven para fabricar ni en la mesa de herrería.
- Texturas: `tools/resourcepack/items.py` las dibuja y `build_pack.py` las mete en `botanica-pack.zip`. Los objetos
  llevan `custom_model_data` `botanic:<id>`; sin el paquete (o en Bedrock) se ven como el objeto normal.
- `version-economia: 3` actualiza una vez los botones de `/menu`, los jefes y las mazmorras de configs viejas.

## Spawn como centro: aldeanos y viajes con costo

- `SpawnRules`: los comandos de `solo-spawn.comandos` (tienda, vender, herramientas, mejorar, accesorios, cajas,
  subasta, banco, diario, mazmorra entrar/unirse) solo funcionan dentro del pueblo. También se revisan los botones de
  `/menu` (Java y Bedrock). El staff (`networksurvival.admin`) no tiene límite.
- `Npcs.placePlaza()`: los aldeanos de `aldeanos-plaza.lista` se colocan una vez en círculo alrededor de la fuente y se
  copian a `npcs:`; después se mueven o quitan con `/ns npc`. Al tocarlos abren su comando.
- `costos-viaje`: /spawn, /mina ir, /recursos y /ciudad ir cobran al llegar (moverse cancela sin cobrar).
  /home, /tpa y /warp los cobra EssentialsX (`command-costs`, plantilla v3). Los admins tienen
  `essentials.nocommandcost.all`.

## Pueblo vivo: aldeanos con menú, guardias, taberna y fuente (economía v4)

- `aldeanos-plaza` v2: 10 aldeanos y 4 guardias (gólems quietos) repartidos por el pueblo con `pos` relativa a la
  fuente (junto a la Herrería, la Biblioteca, el Ayuntamiento, el Mercado, el pozo, la salida norte y las 4 salidas).
  `Npcs` los copia a `npcs:`, los devuelve a su sitio si se mueven y les quita los tratos.
- `NpcMenu` / `NpcForms`: cada aldeano abre un menú (cofre en Java, formulario en Bedrock) con `texto` y `opciones`.
  El Comerciante del Mercado usa `menu-comerciante`. Nada va al chat.
- `SpawnRules`: título al entrar y salir del pueblo (`aviso-pueblo`).
- `VillageGuard`: guardias que cada segundo echan a los monstruos del pueblo (`guardias`), y `/buildaldea`: nadie
  construye en el pueblo sin activarlo, tampoco el staff (sigue haciendo falta `networksurvival.build`).
- `Plaza`: `/taberna <bebida>` (efectos por minutos) y la fuente de los deseos (lingote de oro al agua, premio al azar
  cada `fuente.cada-horas`, guardado en los datos del jugador).
- Herramientas: agachado rompen un solo bloque. Descripciones nuevas en herramientas, esencias, accesorios y `/menu`.
- `version-economia: 4` cambia una vez esas secciones en configs viejas (copia `config.yml.bak-economia-v4`).
