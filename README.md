# Minecaft Network

Network de Minecraft con **Lobby**, **Survival** (con economía, protecciones, kits y subastas) y **SkyWars**.
Se puede jugar desde **Java y Bedrock**, y en varias versiones de Java.

Por ahora todo se construye y se prueba en tu PC. Subirlo a un hosting será un paso aparte al final.

## Cómo está armada

| Parte | Software y plugins | Puerto | RAM |
|---|---|---|---|
| Base de datos | MariaDB portátil (rangos compartidos) | 3306 (solo local) | ~200 MB |
| Proxy | Velocity, Geyser, Floodgate, LuckPerms, TAB, VelocityScoreboardAPI, SignedVelocity, **NetworkCore** | 25565 (Java), 19132 (Bedrock) | 768 MB |
| Lobby | Paper, ViaVersion, ViaBackwards, Floodgate, LuckPerms, PlaceholderAPI, TAB-Bridge, SignedVelocity, **NetworkCore** | 25566 (interno) | 1 GB |
| Survival | Lo del Lobby + EssentialsX, VaultUnlocked, GriefPrevention | 25567 (interno) | 3 GB |
| SkyWars | Lo del Lobby | 25568 (interno) | 2 GB |

- **Velocity** reparte a los jugadores entre servidores con reenvío "modern" (seguro).
- **Geyser + Floodgate**: Bedrock entra sin cuenta de Java. **ViaVersion + ViaBackwards**: varias versiones de Java.
- **NetworkCore** es nuestro plugin propio (carpeta `plugins/`). Se compila solo al instalar.

## Requisitos

- Windows 10 u 11 con unos 8 GB de RAM libres.
- **Java 25 JDK** ([Eclipse Temurin](https://adoptium.net)). Marca "Set JAVA_HOME" y "Add to PATH" al instalar.
  Es JDK (no solo JRE) porque el instalador compila nuestros plugins.
- El puerto 3306 libre (si ya tienes MySQL instalado, cambia `database.port` en `network.config.json`).

## Instalar

1. Descarga el repositorio (botón **Code → Download ZIP**, o `git clone`).
2. Abre la carpeta `scripts` y haz doble clic en **`setup.bat`**.
   - Te pedirá aceptar el [EULA de Minecraft](https://aka.ms/MinecraftEULA).
   - Instala MariaDB, compila NetworkCore, descarga Velocity, Paper y los plugins, y deja todo en `runtime/`.
   - La primera vez tarda varios minutos (descarga Gradle, MariaDB y los servidores).
   - Puedes volver a ejecutarlo cuando quieras para actualizar jars y plugins.

## Versiones fijadas

Las versiones exactas de todo (y sus hashes) están en `versions.lock.json`. El instalador **solo** usa esas.
Para actualizar a propósito: `scripts\setup.bat -UpdateVersions`, y después volver a probar todo.
El plan completo, la compatibilidad y las pruebas están en [MASTER-ROADMAP.md](MASTER-ROADMAP.md).

## Encender

1. Doble clic en **`scripts/start-all.bat`**. Se abre una ventana por servidor.
2. **La primera vez**: cuando todo termine de cargar, apaga los servidores (`stop` en cada Paper, `end` en
   `MCN-proxy`; MariaDB puede quedarse encendido) y vuelve a ejecutar `start-all.bat`. Así Geyser queda con
   Floodgate y todos los servidores comparten la clave de Floodgate.
3. Entra al juego:
   - **Java**: servidor `localhost`.
   - **Bedrock en otro dispositivo de tu red** (celular, consola): la IP local de tu PC, puerto `19132`.
   - **Bedrock en la misma PC**: Windows bloquea esa conexión por defecto. Abre PowerShell como
     administrador y ejecuta una vez:
     `CheckNetIsolation LoopbackExempt -a -n="Microsoft.MinecraftUWP_8wekyb3d8bbwe"`

Para moverte entre servidores dentro del juego: `/server lobby`, `/server survival`, `/server skywars`.

Para apagar: escribe `stop` en cada ventana de Paper, `end` en la del proxy y al final cierra MCN-mariadb.

## Primera vez: rangos y tu cuenta

Con todo encendido, en la ventana **MCN-proxy** escribe:

```
networkcore setupranks
lpv user TuNombre parent set owner
```

El primero crea los 9 rangos con sus permisos (lee `runtime/proxy/plugins/networkcore/ranks.txt`).
El segundo te da OWNER. **No uses OP**: los servidores arrancan con `ops.json` vacío.

## Rangos

| Rango | Prefijo | Peso | Hereda de |
|---|---|---|---|
| OWNER | `[OWNER]` rojo oscuro | 100 | ADMIN |
| ADMIN | `[ADMIN]` rojo | 70 | MODERATOR |
| MODERATOR | `[MOD]` verde | 60 | HELPER |
| HELPER | `[HELPER]` amarillo | 50 | DEFAULT |
| YOUTUBER | `[YOUTUBER]` blanco/rojo | 40 | MVP+ |
| MVP+ | `[MVP+]` dorado | 30 | MVP |
| MVP | `[MVP]` aqua | 20 | VIP |
| VIP | `[VIP]` verde | 10 | DEFAULT |
| DEFAULT | sin prefijo, gris | 0 | |

- Todos los servidores usan la misma base de datos, así el rango es el mismo en Lobby, Survival y SkyWars,
  y los cambios se sincronizan solos.
- Los permisos de Survival van con `server=survival`, así no afectan otras modalidades.
- Dar rangos: `lpv user Nombre parent add vip` (quitar: `parent remove vip`). Un ADMIN solo puede dar de VIP a MODERATOR;
  solo OWNER puede dar ADMIN u OWNER.
- Para cambiar prefijos o permisos, edita `ranks.txt` y vuelve a ejecutar `networkcore setupranks`.

## Cuentas: /register, /login y /premium (NetworkCore)

La network acepta cuentas **no premium**. El proxy va con `online-mode = false` y NetworkCore pide contraseña a
quien no tiene cuenta original. Los premium pueden saltarse la contraseña con `/premium`.

| Quién | Qué pasa al entrar |
|---|---|
| Java no premium, primera vez | Aparece en el lobby quieto y a ciegas. `/register <contraseña> <contraseña>` crea la cuenta y entra. |
| Java no premium, ya registrado | `/login <contraseña>`. 90 segundos para hacerlo; 5 contraseñas malas y lo saca. |
| Java con `/premium` activado | Mojang lo verifica (launcher oficial) y entra sin contraseña. |
| Quien ya jugaba cuando la network era solo premium | Se reconoce solo (su UUID original está en `mcn_players` o en LuckPerms): entra verificado por Mojang, sin registrarse, con su UUID de siempre. |
| Bedrock (Geyser/Floodgate) | Nunca pide contraseña: la cuenta de Xbox ya lo identifica. |

| Comando | Quién | Qué hace |
|---|---|---|
| `/register <contraseña> <contraseña>` (`/reg`, `/registrar`) | Sin cuenta | Crea la cuenta. Mínimo 8 caracteres, sin su nombre y sin contraseñas típicas. |
| `/login <contraseña>` (`/log`, `/iniciar`) | Con cuenta | Inicia sesión. |
| `/premium` → `/premium confirmar` | Java con sesión iniciada | La cuenta pasa a premium: la próxima vez entra con el launcher oficial y sin contraseña. Si la cuenta no es original, a los 2 intentos se cancela sola y vuelve a `/login`. |
| `/nopremium` → `/nopremium confirmar` (`/cracked`) | Cuenta premium con contraseña | Vuelve a entrar con `/login`. |
| `/cambiarclave <actual> <nueva>` (`/changepassword`) | Con sesión iniciada | Cambia la contraseña. Una cuenta premium sin contraseña usa `/cambiarclave <nueva> <nueva>`. |
| `/cuentas info\|clave\|premium\|borrar <jugador>` (`/authadmin`) | `networkcore.auth.admin` (OWNER; dáselo a ADMIN con `lpv group admin permission set networkcore.auth.admin true`) | Ver una cuenta (tipo, fechas, IPs), ponerle contraseña nueva a quien la olvidó, activar o quitar premium, o borrar la cuenta (al volver a entrar se registra de nuevo; sus datos siguen porque el UUID sale del nombre). |

**Datos y UUID:** cada cuenta guarda su UUID en la tabla `mcn_auth` y **nunca cambia**: `/premium` y `/nopremium`
conservan rango, Survival, amigos y sanciones. Los premium que ya jugaban siguen con su UUID de Mojang. Si un
premium cambia de nombre en Mojang, se reconoce por su UUID original y conserva su cuenta.

**Seguridad:**
- Contraseñas con PBKDF2-HMAC-SHA256 (600 000 iteraciones, sal aleatoria). Nunca se guardan ni se registran en texto.
- 5 contraseñas malas seguidas lo sacan; 10 fallos desde una IP la bloquean 15 minutos. Máximo 3 cuentas
  registradas por IP (las de tu casa no cuentan).
- Sin sesión iniciada solo puede estar en el lobby: no se mueve, no ve, no habla, no usa comandos (salvo `/login` y
  `/register`), no abre menús ni pasa a otra modalidad.
- Un nombre premium registrado no lo puede usar nadie más: Mojang lo verifica, y si el nombre pasa a otra cuenta
  original, no entra a la cuenta vieja.
- Los servidores Paper siguen escuchando solo en `127.0.0.1` con reenvío *modern* y secreto: nadie puede entrar a
  ellos sin pasar por Velocity.
- Si MariaDB no está abierta, solo entran cuentas originales (verificadas por Mojang) y Bedrock: nunca entra
  nadie sin verificar.
- **No quites el prefijo `.` de Floodgate** (`username-prefix`): es lo que separa los nombres de Bedrock de los de Java.

Todo se ajusta en `auth` del `config.json` de NetworkCore (`loginTimeoutSeconds`, `maxAttempts`, `ipMaxFailures`,
`maxAccountsPerIp`, `minPasswordLength`, `sessionMinutes` para no pedir la contraseña si vuelve desde la misma IP en
poco tiempo, etc.). Los textos están en `messages` (claves `auth-`, `premium-`, `nopremium-`, `changepass-`,
`authadmin-`). Si pones `auth.enabled` en `false`, vuelve a poner `online-mode = true` en `velocity.toml`.
El proxy de pruebas del bot (solo `127.0.0.1`) tiene las cuentas apagadas.

## Moderación (NetworkCore + MariaDB)

Sintaxis: `/<comando> <jugador> [-s] [tiempo|perm] [motivo]`. `-s` = silencioso (solo lo ve el staff, ADMIN+).
Tiempos: `30s`, `10m`, `12h`, `7d`, `2w`, `1mo`, `1y` o `perm`.

| Comando | Quién |
|---|---|
| `/warn`, `/kick`, `/history` (`/hist`), `/warns`, `/check` | HELPER+ |
| `/mute <jugador> <tiempo> <motivo>` | HELPER (máx. 1d), MODERATOR (máx. 30d), ADMIN+ sin límite |
| `/ban <jugador> <tiempo> <motivo>`, `/unban`, `/unmute`, `/unwarn <id>`, `/banlist`, `/mutelist`, `/alts` | MODERATOR (máx. 30d), ADMIN+ sin límite |
| `/ipban`, `/ipmute`, sanciones permanentes, `-s` | ADMIN+ |
| `/staffchat` (`/sc`) chat privado del staff | HELPER+ |
| `/socialspy` ver mensajes privados | MODERATOR+ |

Cómo protege:
- El staff con límite **tiene** que poner duración (`7d`, `12h`) y no puede pasar su máximo.
- Nadie puede sancionar a alguien de rango igual o superior, ni a sí mismo.
- Un ban se revisa al entrar a la network (por cuenta y por IP); vale igual desde Java y Bedrock. Una cuenta
  Bedrock vinculada a Java usa el UUID de Java, así que la sanción cubre las dos.
- Un jugador silenciado no puede escribir en el chat, mandar privados ni usar los comandos de
  `mutedBlockedCommands` (también los de los servidores Paper).
- `/alts` muestra las cuentas que entraron desde la misma IP y si están baneadas.
- Todo comando del staff queda en `runtime/proxy/plugins/networkcore/logs/staff-actions.log`.
- Límite de conexiones por IP y de cuentas por IP contra bots (las IP de tu casa no cuentan).
- En el Survival, el staff tiene además `/staff` (modo staff: invisible, inspeccionar, congelar, ir a jugadores y
  registro), CoreProtect (`/co i`) y los avisos de Grim. Ver [docs/survival/comandos.md](docs/survival/comandos.md).
- Las sanciones se guardan en MariaDB (tablas `mcn_punishments`, `mcn_players`, `mcn_player_ips`).
  `setup.bat` escribe las credenciales en `runtime/proxy/plugins/networkcore/database.json`.
  Si MariaDB no está abierta al iniciar el proxy, los comandos responden que la moderación está desactivada.

## Lobby (NetworkLobby)

El lobby es una isla flotante con plaza, fuente, salón principal, casas, mercado, pabellones de Survival y SkyWars,
cascadas, islas pequeñas y un parkour sobre el vacío. El mapa lo genera `tools/lobbygen/gen.py` (Python) y viaja
dentro de `NetworkLobby.jar`; `python tools/lobbygen/render.py` saca renders para revisarlo sin abrir Minecraft.

Primera vez (después de `setup.bat` y `start-all.bat`), en la consola de **MCN-lobby**:

    lobby build

Construye el mapa en el mundo `mcn_lobby` y coloca spawn, NPCs, parkour y el top de récords.

| Qué | Java | Bedrock |
|---|---|---|
| Selector de modos (brújula) | Menú de cofre | Formulario nativo |
| NPCs de Survival y SkyWars | Clic | Tocar |
| Ocultar jugadores (tinte) | ✔ | ✔ |
| Doble salto y launch pads | ✔ | ✔ (por probar) |
| Parkour con checkpoints, tiempo y top 10 | ✔ | ✔ (por probar) |
| Mi perfil (cabeza): rango, plataforma, tiempo jugado, pétalos, racha, PvP, récord del parkour, amigos y party | Menú de cofre | Formulario (por probar) |
| Recompensa diaria (`/recompensa`, el perfil o el NPC del cartero): pétalos con racha y premio cada 7 días | ✔ | ✔ (por probar) |
| Cosméticos (cofre de ender): 10 estelas, 6 sombreros, 9 mascotas y 4 gadgets; se compran con pétalos o vienen con el rango | Menú de cofre | Formulario (por probar) |
| Gadgets (casilla 3): pétalos, pistola de pintura, gancho y fuegos artificiales | ✔ | ✔ (por probar) |
| Espada de PvP (casilla 6): mantenla 3 s para pelear con armadura, solo contra quien también la active | ✔ | ✔ (por probar) |
| Hologramas de top 10: racha diaria y PvP del lobby (y pétalos, si lo activas) | ✔ | ✔ (por probar) |
| Ajustes: velocidad, doble salto, ver jugadores y vuelo | Menú de cofre | Interruptores nativos (por probar) |
| Holograma de bienvenida con jugadores y estado de cada modalidad en vivo | ✔ | ✔ (por probar) |
| NPCs y selector muestran "APAGADO" si una modalidad no responde | ✔ | ✔ (por probar) |
| Cajas misteriosas (`/cajas`, el perfil o su NPC): ruleta animada con premio al azar | Cofre que gira | Títulos que giran (por probar) |
| Misiones diarias (`/misiones`): 3 al día, pétalos y una caja si haces las 3 | Menú de cofre | Formulario (por probar) |
| Logros (`/misiones logros` o `/logros`): 15, una sola vez cada uno, con pétalos y cajas | Menú de cofre | Formulario (por probar) |
| Evento de Navidad: 2 árboles, nieve, copos cayendo y 15 regalos escondidos | ✔ | ✔ (por probar) |
| Guía para nuevos la primera vez que entran (`/guia` para repetirla, `/guia saltar`) | ✔ | ✔ (por probar) |

**Pétalos y cosméticos.** Cada día `/recompensa` da pétalos: 50 el primer día y 10 más por cada día seguido
(hasta 7), con 150 extra cada 7 días seguidos. VIP gana un 25 % más, MVP un 50 % y MVP+ el doble. Con los pétalos se
compran cosméticos de nivel VIP (300) y MVP (800); los de MVP+ son exclusivos del rango. Los rangos tienen gratis
los de su nivel y los de abajo (VIP, MVP, MVP+; YouTuber y staff todos). Precios y premios en `rewards` y `shop`
del `config.yml`. El vuelo en el lobby es para MVP y staff. Todo lo de cada jugador se guarda en
`plugins/NetworkLobby/players.yml`.

**Mascotas:** cerdito y pollito (gratis), lobito y gatito (VIP), panda y loro (MVP), oveja arcoíris, sniffer bebé y
abejita (MVP+). Te siguen por el lobby, nadie las puede tocar y no empujan. Quien oculta a los jugadores tampoco
ve sus mascotas. **Sombreros:** calabaza y creeper gratis; zombi y calavera VIP; piglin MVP; dragón MVP+.
**La pintura** solo cambia lo que se ve durante 4 segundos: el mapa no se toca.

**Cajas misteriosas.** Se ganan haciendo las 3 misiones del día, con logros, cada 7 días de racha, con la guía de
bienvenida y en Navidad; también se compran por 400 pétalos. Al abrirla sale: común (60 %) 50-150 pétalos, raro
(25 %) un cosmético VIP que no tengas, épico (12 %) uno MVP que no tengas, legendario (3 %) 1.000 pétalos y otra
caja. Si ya tienes todos los cosméticos de ese nivel, recibes pétalos. Los premios épicos y legendarios se anuncian
en el lobby. Probabilidades, precio y premios en `boxes` del `config.yml`.

**Misiones diarias.** Cada jugador recibe 3 al día (cambian a medianoche): terminar el tobogán, usar el gadget,
ganar peleas de PvP, reclamar la recompensa, entrar a una modalidad, abrir una caja, usar el doble salto, pasar
10 minutos en el lobby y, en Navidad, encontrar regalos. Se completan solas al hacerlas.

**Logros:** primer tobogán y 10 veces el tobogán, racha de 7 y 30 días, 10 y 50 peleas ganadas, 1 y 25 cajas abiertas, 10 y
25 cosméticos, 10 y 100 misiones, 100 usos de gadgets, 5.000 pétalos ganados y todos los regalos de Navidad.

**Navidad** (del 1 de diciembre al 6 de enero, o cuando quieras con `/lobby navidad on`): dos abetos con bolas de
luz y estrella a los lados de la entrada de la plaza, nieve alrededor, copos cayendo y 15 regalos escondidos por
el lobby (un brillo aparece cuando estás muy cerca). Cada regalo da 25 pétalos; encontrarlos todos da 500 pétalos,
2 cajas y la estela exclusiva **Espíritu navideño**. Los regalos al pie de los árboles son de adorno.
Para no tocar tu mapa: el evento **solo pone bloques donde hay aire**, apunta cada uno en
`plugins/NetworkLobby/christmas.yml` y los quita al apagar el servidor, al terminar el evento y antes de
`/lobby save` o `/lobby build` (después los vuelve a poner). Si un regalo de la lista ya no cabe (cambiaste el
mapa), no se pone y no cuenta.

**Guía para nuevos.** La primera vez que alguien entra, 7 pasos cortos (títulos y chat) le señalan la brújula, el
perfil, los cosméticos, el parkour y el PvP, y unas chispas lo llevan al NPC de la recompensa. Al terminarla (o
saltarla) recibe 100 pétalos y 1 caja, una sola vez.

Comandos (ADMIN+ en el lobby): `/lobby build`, `/lobby setspawn`, `/lobby npc add <modo> [skin]`, `/lobby npc remove`,
`/lobby parkour start|checkpoint|end|leaderboard|clear`, `/lobby top <racha|pvp|petalos> [quitar]` (pone el top
donde estás), `/lobby recompensa npc [quitar]` (pone el NPC del cartero donde estás), `/lobby petalos <jugador> <cantidad>`
(da, o quita con `-`), `/lobby cajas <jugador> <cantidad>`, `/lobby cajas npc [quitar]` (pone el NPC de las cajas
donde estás), `/lobby navidad` (estado), `/lobby navidad on|off|auto`, `/lobby navidad regalos` (lista con clic para
ir), `/lobby navidad regalo agregar|quitar` (donde estás parado), `/lobby navidad recolocar` (tras cambiar el mapa),
`/lobby reload`, `/build` (modo construcción).
Todos: `/spawn`, `/lobby` y `/hub` (en el lobby llevan al spawn; desde otra modalidad, de vuelta al lobby), `/recompensa`,
`/cajas`, `/misiones`, `/logros`, `/guia`.
Placeholders nuevos para TAB: `%lobby_boxes%`, `%lobby_missions%`, `%lobby_achievements%`, `%lobby_gifts%`.
El top y el cartero vienen colocados junto al spawn de tu lobby guardado; muévelos con esos comandos si quieres.
Configuración: `runtime/lobby/plugins/NetworkLobby/config.yml`.

## Survival (NetworkSurvival + EssentialsX + GriefPrevention)

Etapa 1 (la base). Lo configura `setup.bat`: copia `templates/survival/essentials/` (config y kits, con copia de
seguridad si ya había uno) y ajusta GriefPrevention.

| Qué | Cómo |
|---|---|
| Spawn | `/spawn` (3 s quieto). El staff lo fija con `/setspawn`. Al morir sin cama se vuelve al spawn. |
| Jugadores nuevos | Aparecen en el spawn, reciben el kit `inicial` y un mensaje de bienvenida. |
| Casas | `/sethome`, `/home`, `/delhome`. Default 2, VIP 3, MVP 5, MVP+ 8. |
| Teletransporte | `/tpa`, `/tpaccept`, `/tpdeny` (3 s quieto, 5 s entre usos). |
| Dinero | Empiezas con $500. `/bal`, `/pay`, `/baltop`. Sin deudas. |
| Kits | `/kit inicial` (una vez al día) y uno por rango: `vip`, `mvp`, `mvpplus`, `youtuber`. |
| Terrenos | Pala de oro (viene en el kit). 250 bloques al empezar y 150 más por hora jugada. |
| Mundo | Borde de 10.000 bloques desde el centro (Nether: un octavo). Se cambia en `plugins/NetworkSurvival/config.yml`. |

### Comandos del Survival

Todos tienen autocompletado con Tab, mensajes de uso y permisos. `/survival` muestra la ayuda en el juego.
La lista completa (ciudades, mazmorras, raid, reliquias, anfitrión y el resto) está en [docs/survival/comandos.md](docs/survival/comandos.md).

| Jugadores | Qué hace |
|---|---|
| `/survival` | Ayuda con todos los comandos |
| `/spawn` | Volver a la plaza (3 s quieto) |
| `/mina`, `/mina ir` | Estado de la mina (minado y tiempo para reiniciarse) / ir a la entrada |
| `/tienda`, `/tienda precios` | Tienda de minerales / lista de precios en el chat |
| `/vender todo`, `/vender mano`, `/vender <mineral> [cantidad]` | Vender minerales sin abrir el menú |
| `/sethome`, `/home`, `/tpa`, `/bal`, `/pay`, `/baltop`, `/kit` | De EssentialsX |

| Staff (`networksurvival.admin`) | Qué hace |
|---|---|
| `/ns ayuda`, `/ns info` | Ayuda / estado del pueblo, mina, spawn, economía, Floodgate y GriefPrevention |
| `/ns reload` | Recargar precios, mina y mensajes |
| `/ns pueblo confirmar` | Reconstruir el pueblo |
| `/ns pueblo cancelar` | Parar la construcción y dejar el terreno como estaba |
| `/ns pueblo restaurar confirmar` | Quitar el pueblo y devolver el terreno original |
| `/ns pueblo vista <1-5>` | Ir a un punto fijo para hacer capturas |
| `/ns mina reiniciar` | Rellenar la mina ahora |
| `/ns tienda precio <item> <compra> <venta>`, `/ns tienda quitar <item>` | Cambiar precios sin tocar archivos (la venta nunca puede superar la compra) |
| `/setspawn`, `/spawn <jugador>` | Fijar el spawn / mandar a alguien al spawn |

`/sell` y `/worth` de EssentialsX quedan desactivados para que no choquen con la tienda.

### Dinero, tienda y mina

- **Tienda de minerales** en el Mercado: clic al **Comerciante** o `/tienda`. En Java es un menú de cofre (clic
  izquierdo compra, derecho vende; con Shift compra 16 o vende todo). En Bedrock son formularios nativos.
  `/vender mano` y `/vender todo` venden sin abrir el menú. Precios en `shop.items` de `plugins/NetworkSurvival/config.yml`.
- **Mina pública** bajo el pueblo: se baja por la escalera de la caseta de la mina. Es un pozo de 21×21×21 con
  carbón, hierro, cobre, oro, redstone, lapislázuli, diamante y esmeralda (abajo en versión deepslate). Se rellena
  sola cada 15 minutos o al 70 % minado; quien esté dentro pasa al pasillo. Sin daño por caída. Escaleras en los 4 lados.
- **Dinero por monstruos**: $2 por monstruo (más por creeper, enderman, bruja...), máximo $300 por hora, nada de
  generadores.

### Pueblo inicial (spawn)

La primera vez que arranca el Survival, NetworkSurvival busca cerca del centro un sitio **plano en un bioma que encaje**
(pradera, bosque, prado...) y construye ahí el **Pueblo Botanic** (tarda unos segundos y avisa en la consola). Se adapta
a la altura del terreno, suaviza los bordes con el mismo suelo y plantas del lugar, y deja todo con el bioma del sitio.

- Plaza con fuente y árbol de azalea en flor: ahí aparecen los jugadores (mirando a la fuente).
- **Ayuntamiento** (reglas), **Biblioteca** (mesa de encantamientos con estanterías), **Herrería** (yunques,
  mesa de herrería, afiladora, cortapiedras), **Mercado** (puestos; la tienda llega en la etapa 2), casas y pozo.
- **Granja comunal** de trigo, zanahorias y papas: lo maduro se cosecha y se replanta solo.
- Cuatro caminos con arcos de salida (norte, sur, este, oeste) y un seto alrededor. Carteles flotantes con ayuda.
- **Zona segura**: no se puede construir ni romper, no hay PvP, no aparecen ni atacan monstruos, las explosiones, el
  fuego, los pistones y el agua o lava de fuera no lo dañan, no se abren contenedores y no se puede reclamar terreno
  con GriefPrevention dentro ni a menos de 8 bloques. El staff con `networksurvival.build` (admin) sí puede construir.
- Mientras se construye nadie recibe daño, y al terminar quien estaba cerca aparece en la plaza.
- Reconstruir: `/networksurvival pueblo confirmar` (pisa todo lo que haya dentro).
- Mundo nuevo desde cero: apaga el Survival y ejecuta `scripts\reset-survival.bat` (guarda el mundo viejo en
  `runtime\backups`, pone semilla nueva y el pueblo se vuelve a construir solo al encender).
- Antes de tocar nada guarda una copia del terreno original (`plugins/NetworkSurvival/backups/`). Si falla o se
  cancela con `/networksurvival pueblo cancelar`, deja el terreno como estaba; si el servidor se apaga a medias,
  continúa al arrancar. `/networksurvival pueblo restaurar confirmar` quita el pueblo ya construido.
- Tablón de anuncios en la plaza: el texto sale de `village.announcements` en el `config.yml` del plugin.
- `/networksurvival pueblo vista 1-5`: puntos fijos para hacer capturas (isométrica, frente, lado, cenital, spawn).
- El diseño se genera con `python tools/survivalgen/gen.py`, se ve con `render.py` y se revisa bloque por bloque con
  `check.py`: bloques y propiedades válidos en 26.1.2, apoyos, gravedad, agua contenida, cultivos regados, nada
  flotando, paredes sin huecos, tejados completos, vallas/cristales/muros conectados y escaleras con la forma que les
  da el juego (se pega sin física, así que todo queda calculado de antemano), y ningún módulo pisa a otro ni sale del
  pueblo. También recorre el pueblo desde el spawn (puertas, plantas altas, granja, mercado, mina, salidas) y
  calcula la luz de noche. `test_check.py` mete fallos a propósito para comprobar que el revisor los detecta.
  `plano.py` saca el plano por módulos en [docs/survival/pueblo-plano.md](docs/survival/pueblo-plano.md) y el informe
  en [docs/survival/revision-pueblo.md](docs/survival/revision-pueblo.md). Auditoría completa:
  [docs/survival/auditoria-pueblo.md](docs/survival/auditoria-pueblo.md). GitHub lo revisa en cada cambio.

### Diversión

Todo funciona en Java (menús de cofre) y Bedrock (formularios), y se configura en el `config.yml` del plugin.

| Comando | Qué hace |
|---|---|
| `/diario` | Recompensa diaria con racha: cada día seguido da más; el día 7 da una llave de caja |
| `/misiones` | 3 misiones al día por jugador (picar, cazar, cosechar, pescar, talar, vender) que pagan dinero; hacer las 3 da extra y una llave |
| `/top` | Rankings de misiones, racha, minerales y monstruos (el podio de la plaza los va rotando) |
| `/evento` | Eventos automáticos cada hora: fiebre minera, noche de caza, misiones dobles, lluvia de experiencia |
| `/subasta` | Subastas entre jugadores a precio fijo (`/subasta vender <precio>`, `/subasta mias`, `/subasta recoger`) |
| `/cajas` | Cajas común y rara que se abren con llaves |
| `/ns evento <id>\|parar`, `/ns llave <jugador> <caja> [n]` | Staff: lanzar eventos y dar llaves |

Siguientes etapas: menú principal (Java y Bedrock) y scoreboard propio.

### Datos y seguridad del Survival (Fase 0 de Botanic)

- Jugadores (misiones, racha, llaves) y subastas se guardan en **MariaDB** y además en `jugadores.yml` y
  `subastas.yml` como copia; al encender se usa la más nueva. La primera vez se copian los YAML a MariaDB.
- Anti-xray de Paper activado en los tres mundos (`anti-xray.activado` en `config.yml`; necesita reiniciar).
- Colores de la paleta Botanic en menús y mensajes.
- Detalle de módulos, tablas y pruebas: [docs/survival/arquitectura.md](docs/survival/arquitectura.md).

## Chat

Formato: `[OWNER] Moises » mensaje`, con prefijo y color tomados de LuckPerms. Al pasar el mouse por el nombre
se ve el rango y el servidor; al hacer clic se prepara un `/msg`.

**Insignias de rango (Java):** al entrar, la network ofrece un paquete de recursos pequeño y opcional. Quien lo
acepta ve el rango como una insignia dibujada (color, ícono y texto) en vez de `[OWNER]`, en el chat, los
privados y los avisos de entrada y salida. Quien lo rechaza, y todos los de Bedrock, siguen viendo el prefijo de
texto. Vista previa: `resourcepack/preview.png`.

- El paquete se genera con `python tools/resourcepack/build_pack.py` (dibuja las insignias, sin programas extra
  aparte de Pillow) y queda en `resourcepack/botanica-pack.zip`.
- El proxy lo descarga al arrancar desde `resourcePack.url` del `config.json` para calcular su huella; por defecto
  apunta a ese archivo en GitHub. Si no lo puede descargar, avisa en la consola y el chat sigue con texto.
- `resourcePack.force: true` lo vuelve obligatorio. `badges.glyphs` dice qué insignia lleva cada grupo de LuckPerms.

| Comando | Qué hace |
|---|---|
| `/global` (`/g`) | Habla en toda la network. Con mensaje (`/g hola`) envía uno solo. |
| `/local` (`/l`) | Habla solo en tu servidor actual. |
| `/msg`, `/tell`, `/w` | Mensaje privado a cualquier jugador de la network. |
| `/reply`, `/r` | Responder al último mensaje privado. |
| `/ignore <jugador>`, `/ignore list` | Ignorar chat y privados de alguien (no se puede ignorar al staff). |
| `/togglemsg` | Activar o desactivar tus mensajes privados. |

- Menciones: si escriben tu nombre se resalta en amarillo y te avisa con sonido y barra de acción.
- Antispam: espera entre mensajes, flood, mensajes repetidos, mayúsculas, letras repetidas, enlaces y palabras
  bloqueadas. El staff MODERATOR+ no tiene esas limitaciones.
- Anuncios automáticos cada 5 minutos y mensajes de entrada/salida de la network.
- Todo se configura en `runtime/proxy/plugins/networkcore/config.json` (luego `networkcore reload`).
  Las opciones nuevas que no estén en tu archivo usan su valor por defecto; la lista completa está en
  `config.defaults.json` (se escribe en cada arranque, nunca toca tu `config.json`).

## Comandos de la network (NetworkCore)

| Comando | Quién | Qué hace |
|---|---|---|
| `/hub`, `/lobby` | Todos | Vuelve al lobby desde cualquier modalidad. |
| `/online` (`/jugadores`) | Todos | Jugadores conectados por modalidad; marca las que están apagadas. |
| `/ping [jugador]` | Todos | Ping en verde, amarillo o rojo. |
| `/discord`, `/web`, `/tienda`, `/reglas`, `/ayuda` | Todos | Información con enlaces que se abren con un clic. Se editan en `infoCommands`. |
| `/amigos` | Todos | Tus amigos y en qué modalidad está cada uno. `agregar`, `aceptar`, `rechazar`, `quitar`, `solicitudes`, `toggle`. Avisa cuando un amigo entra o sale. Se guarda en MariaDB. |
| `/party` | Todos | `invitar`, `aceptar`, `salir`, `expulsar`, `lider`, `traer` (lleva a todos a tu servidor), `disolver`. Cuando el líder entra a un modo, la party lo sigue. `/pc <mensaje>` es el chat de la party. |
| `/reportar <jugador> [motivo]` (`/report`) | Todos | Reporta a alguien conectado. Sin motivo, salen botones con los motivos (en Bedrock, un formulario; `/reportar` solo abre la lista de jugadores). Un reporte por minuto y uno abierto por jugador. |
| `/reportes`, `/reportes ir <id>`, `/reportes cerrar <id>` | HELPER+ | Reportes abiertos con botones [IR] (te lleva al servidor del jugador) y [CERRAR] (avisa a quien reportó). Al staff le llega cada reporte al momento y, al entrar, cuántos hay abiertos. Se guardan en MariaDB (`mcn_reports`); sin base de datos, en memoria. |
| `/mantenimiento on\|off\|estado` | ADMIN+ | Cierra la network: expulsa y no deja entrar a quien no tenga `networkcore.maintenance.bypass` (staff y bot). Sobrevive a reinicios. |

En Bedrock, las solicitudes de amistad y las invitaciones a la party salen como ventana con Aceptar y Rechazar,
y `/amigos` y `/party` abren un menú con botones (también desde el perfil del lobby). Límites y avisos en
`social` del `config.json` (amigos máximos, tamaño de la party, si la party sigue al líder).

**Lista de servidores (MOTD):** dos líneas con degradado, la segunda cambia en cada ping. Al pasar el ratón por
el número de jugadores se ve cuántos hay en cada modalidad y cuáles están apagadas. En mantenimiento sale
"Mantenimiento" en rojo. Se cambia en `serverList` del `config.json`.

## Scoreboard y tabulador (TAB)

- **Tabulador en 4 columnas (Java)**: arriba el logo, tu ping, la fecha y los TPS del servidor.
  - Columna 1: tu perfil (nombre, rango, modalidad) y tus estadísticas. En el lobby: pétalos, racha, recompensa,
    PvP y tiempo jugado. En Survival y SkyWars: dinero, tiempo jugado, vida, kills, muertes y nivel. Abajo, la
    tienda y el Discord.
  - Columna 2: el staff en línea (quien tiene `tab.staff`: HELPER y superiores) y después los jugadores, que
    siguen en las columnas 3 y 4, ordenados OWNER → DEFAULT → BOT.
  - Los títulos llevan íconos de ítems de Minecraft (necesitan Java 1.21.11 o más nuevo).
  - **Bedrock** no tiene columnas: ve la lista normal con logo, ping y fecha arriba, y abajo el servidor, la IP y
    los enlaces.
  - Las casillas se cambian en `layout` de `config.yml` (formato `NÚMERO|TEXTO`, del 1 al 80 columna por columna).
- **Scoreboard** distinta por modalidad, con el título animado:
  - Lobby: fecha, rango, pétalos, si la recompensa diaria está lista, jugadores totales y por modalidad, ping, IP.
  - Survival: rango, dinero, nivel, asesinatos, muertes, K/D, tiempo jugado y jugadores.
  - SkyWars: rango, ping y jugadores. Las estadísticas de partida se agregan con el plugin de SkyWars.
- **Bossbar** en el lobby con consejos que cambian cada 7 segundos.
- `/sb` oculta o muestra la scoreboard y `/barra` la bossbar.
- Archivos: `runtime/proxy/plugins/tab/config.yml`, `animations.yml` y `groups.yml` (luego `/btab reload` en el proxy).
  El instalador los actualiza solo si no son la versión actual de la plantilla (config.yml: versión 3) y guarda el
  anterior como `.bak-<fecha>`.

## Cambiar IP, Discord y web

Edita `network` en `runtime/proxy/plugins/networkcore/config.json` (MOTD, /discord, /web, /tienda) y los textos de
`runtime/proxy/plugins/tab/config.yml` y `animations.yml` (pie del tabulador y bossbar).

## Al pasar a un hosting

La base de datos ya es MariaDB, así que solo hay que copiar `runtime/mariadb/data` o usar la base de datos
del hosting: cambia `address`, `username` y `password` en el `config.yml` de LuckPerms de cada servidor.
Para la moderación cambia los mismos datos en `runtime/proxy/plugins/networkcore/database.json`.

## Copias de seguridad y firewall

- `scripts\backup.bat`: copia la base de datos, mundos y configuraciones a `backups\<fecha>\`.
- `scripts\schedule-backup.bat`: la programa todos los días a las 4:00 (`-Remove` para quitarla).
- `scripts\firewall.bat` (como administrador): abre solo 25565/TCP y 19132/UDP y bloquea los servidores internos
  y MariaDB. Para hosting Linux ver [docs/hosting-linux.md](docs/hosting-linux.md).

## Estructura del repositorio

```
network.config.json   Versión de Minecraft, puertos, RAM y plugins de cada servidor
scripts/              setup y start-all (Windows)
plugins/              Código de NetworkCore (Java, Gradle)
resourcepack/         Paquete de recursos de las insignias de rango (zip y vista previa)
templates/            Configuración base de Velocity, LuckPerms, TAB y cada servidor
runtime/              (se crea al instalar; no se sube a GitHub) jars, mundos y logs
```

Las plantillas se copian solo la primera vez. Si cambias una plantilla y quieres aplicarla,
ejecuta `scripts\setup.bat -Force` (sobrescribe esos archivos en `runtime/`).

## Plan

1. ✅ **Base de la network**: proxy, Lobby, Survival y SkyWars, Java + Bedrock + multiversión.
2. ✅ **Rangos, moderación, chat, scoreboard y tabulador**.
3. **Plugins propios y modos de juego**: lobby con selector de modos, SkyWars, y en el Survival economía,
   kits de venta, tiendas y subastas.
4. **Página web**, probada en local.
5. Después: subir todo a un hosting o VPS.

## Bot de pruebas (BotanicaBot)

Un bot de Mineflayer que entra a la network, prueba el lobby y construye por comandos.

- Entra por un **proxy de pruebas solo local** (`127.0.0.1:25600`, sin cuenta de Microsoft). Ese proxy no se abre a internet; el proxy principal no cambia.
- `setup.bat` instala Node.js portátil (versión fijada con hash) y las dependencias del bot (`tools/bot/package-lock.json`).
- `start-all.bat` también enciende el proxy de pruebas. Después: `scripts\start-bot.bat`.
- La primera vez, cuando el bot ya entró: en la consola del proxy `networkcore setupranks` y luego `lpv user BotanicaBot parent set bot`.

WorldEdit está instalado en el lobby (`worldedit.*` para admin y bot; OWNER ya lo tiene). El bot puede usarlo con `{"action":"command","text":"//set stone"}`.

Se controla con archivos JSON en `runtime\bot\inbox\` (resultados en `runtime\bot\outbox\`, estado en `runtime\bot\status.json`):

| Tarea | Ejemplo |
|---|---|
| Pruebas completas | `{"id":"t1","action":"test"}` |
| Comando o chat | `{"id":"t2","action":"command","text":"/spawn"}` |
| Teletransporte | `{"id":"t3","action":"tp","x":0,"y":101,"z":0}` |
| Ver bloques | `{"id":"t4","action":"inspect","x":0,"y":101,"z":0,"r":4}` |
| Construir | `{"id":"t5","action":"build","blocks":[[0,101,0,"stone"]],"fills":[[0,101,0,2,103,2,"oak_planks"]]}` |
| Cambiar de servidor | `{"id":"t6","action":"server","name":"survival"}` |

El bot es Java (Mineflayer): **no prueba Bedrock**. Lo de Bedrock se sigue probando a mano.

## Panel de control (una sola ventana)

`scripts\panel.bat` abre el panel en el navegador (`http://127.0.0.1:8090`, solo en tu PC y con clave):

- Encender / apagar / reiniciar cada servidor (MariaDB, Lobby, Survival, SkyWars, Proxy, proxy de pruebas, bot) o todo en orden.
- Consolas en pestañas con línea de comandos; ya no se abre una ventana por servidor.
- Botones rápidos: `save-all`, `lobby save`, `lobby build`, pista nueva de parkour, `setupranks`, rango del bot, pruebas del bot, setup y copia de seguridad.
- Al cerrar la ventana del panel se apagan los servidores que encendió (manda `stop`/`end` para guardar los mundos).

`start-all.bat` sigue funcionando igual si prefieres las ventanas separadas (no uses los dos a la vez).

## Auditoría (BotanicaBot, solo lectura)

Botón **Auditar la network** en el panel, o `runtime\node\node.exe tools\audit\audit.js`. Revisa servicios, logs, plugins, seguridad, permisos y rendimiento sin cambiar nada, y deja el informe en `runtime\audit\latest.md` con historial en `runtime\audit\reports\`. Diseño y estado: [docs/botanicabot-asistente.md](docs/botanicabot-asistente.md).

## BotanicaBot: analista y constructor (sin IA, sin API)

Sección **BotanicaBot · analista y constructor** del panel (con el bot encendido y dentro del lobby):

- **Analizar el lobby**: el bot copia los bloques que tiene cargados y calcula, sin internet ni API, las zonas oscuras donde camina la gente, los bloques sueltos flotando, los agujeros al vacío, si se llega caminando a los NPCs y al parkour, y lee lo que ve en pantalla (scoreboard, tabulador y bossbar) buscando placeholders sin resolver. Deja un mapa visto desde arriba y un informe en `runtime\bot\analysis\`.
- **Analizar el lobby guardado**: lo mismo pero con el último `lobby save`, sin encender la network ni el bot (no incluye la pantalla). También desde una terminal: `node tools\bot\lib\offline.js`.
- **Construir una plantilla** (farola, farol colgante, banco, jardinera, fuente, podio, seto): primero revisa la zona y si algo que no sea aire o plantas ocupa el sitio no construye nada. Guarda una copia de cada bloque, construye con `/setblock` y vuelve a leer cada bloque para comprobarlo. **Vista previa** no cambia nada.
- **Deshacer la última construcción**: restaura solo los bloques que siguen como los dejó el bot.
- Las sugerencias del análisis (por ejemplo, un farol en una zona oscura) rellenan el formulario con un clic.

Detalles: [docs/botanicabot-asistente.md](docs/botanicabot-asistente.md).
