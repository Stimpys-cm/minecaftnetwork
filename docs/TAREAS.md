# Backlog · Botanic Survival

Formato de cada tarea:
- **Dep**: tareas que deben estar hechas antes.
- **GDD**: sección a leer (`grep -n "^## Nombre" docs/GDD.md`). Si no hay, no leas el GDD.
- **Hecho cuando**: criterios de aceptación. Cumplir eso y nada más.
- **Aplicar**: qué reiniciar o recargar (ver la Matriz de reinicio en CLAUDE.md).
- `PARAR`: detente al terminar y espera al humano.
- `PRUEBA-EN-VIVO`: la única tarea donde se arranca el servidor para probar en Java, en Bedrock y sin pack.

---

## Estado y cómo retomar (2026-12-12)

- **Código**: hecho todo lo marcado `[x]` (Fases 0–6, Fase 7 completa, T7.1–T7.10, y Fase 8: modo staff y permisos). Cada tarea tiene su test y el CI
  del PR (#2, rama `claude/project-thread-lu06wi`) compila y pasa los tests. Nada está en la rama principal.
- **Sin probar en vivo**: ninguna prueba en servidor real se ha hecho. Moises dijo que por ahora no va a probar, así
  que todo lo de abajo sigue pendiente y nada de esto se debe dar por terminado en el juego.
- **Comandos**: lista completa de jugador y staff en `docs/survival/comandos.md`.
- **Para instalar en la PC**: `setup.ps1` (baja Chunky y copia los jars) o `dev/deploy.ps1` (solo el Survival; Flyway
  aplica V15–V17 y el config se migra solo hasta v38). Reiniciar Velocity una vez (títulos del chat, T7.4, y `ranks.txt`
  nuevo) y luego `networkcore setupranks` para los permisos del staff (T8.2).

### Pruebas en vivo pendientes (en este orden)
1. **T1.9** economía: venta, tramos, subasta, duelo, pago de mobs (Java y Bedrock).
2. **T2.9** progresión: habilidades, talentos, vocaciones, tutorial Brote.
3. **T3.8** ciudades: con 3 cuentas (fundar, terrenos, mantenimiento).
4. **T4.8** PvE: mazmorras, Pesadilla, jefes, KOTH, con pack y sin pack.
5. **T5.9** comunidad: calendario, naciones, asedios, Gaceta, desafíos.
6. **T6.4** tienda en modo sandbox (necesita las claves de prueba de Stripe y Clip en el `config.yml` de la PC).
7. **Fase 7**, cada una con su comando de prueba: `/ns jefe mundo` (T7.1), `/ns evento lluvia-de-estrellas` (T7.2),
   `/duelo clasificatorio` (T7.3), `/titulo` tras reiniciar Velocity (T7.4), `/ns raid` con 2-3 cuentas (T7.5),
   martillo 3×2 con Fortuna (T7.6), `/ns reliquia <jugador> <runa>` (T7.7), una cuenta con 14+ días fuera (T7.8),
   `/misiones` con vocación (T7.9), `/anfitrion crear` con una cuenta de reputación 10+ (T7.10).
8. **Fase 8**: `/staff` con una cuenta HELPER (entrar, inspeccionar, congelar, salir; y apagar el servidor estando en el
   modo para ver que devuelve el inventario), `/co i` y avisos de Grim; pregenerar con Chunky.

Lo que falle se anota como tarea nueva en la fase que toque.

---

## Fase 0 · Cimientos

- [x] **T0.1 Mapear el repo y ajustar CLAUDE.md**
  Hecho cuando: la sección "Mapa del proyecto" de CLAUDE.md refleja el repo real (un solo `git ls-files | head -200`), y aparece la lista de módulos existentes frente a faltantes en "Notas" de este archivo. Aplicar: nada.
  Hecho: mapa real en CLAUDE.md (paquete `com.minecaftnetwork.survival`, Gradle en `plugins/`, Windows con `runtime/`); módulos existentes y faltantes en Notas.
- [x] **T0.2 Scripts de entorno de desarrollo**
  Dep: T0.1. Crear `dev/restart.sh <servicio>`, `dev/console.sh <servicio> "<cmd>"` (vía tmux o screen) y `dev/deploy.sh`, que compila el shadowJar, lo copia y reinicia **solo** el Survival. Hecho cuando: los tres scripts existen y son ejecutables. Aplicar: nada.
  Hecho: `dev/restart.ps1`, `dev/console.ps1`, `dev/deploy.ps1` (+ `lib.ps1`, `console-inject.ps1`). Supuesto: PowerShell en vez de .sh/tmux (la PC es Windows, sin tmux ni WSL); la consola se escribe con AttachConsole + WriteConsoleInputW, sin activar RCON. `restart` nunca mata el proceso: manda `stop`/`end`, espera 90 s y reabre la ventana MCN-<servicio> con su misma línea. Sin probar en la PC todavía.
- [x] **T0.3 Núcleo de módulos y recarga por módulo**
  Dep: T0.1. Interfaz `Module`, `ModuleRegistry` y comando `ns reload <modulo|all>` con autocompletado. Hecho cuando: un test de `ModuleRegistry` recarga un módulo falso sin tocar los demás. Aplicar: reiniciar Survival (una vez).
  Hecho: `Module` (enable/disable opcionales, `Module.of` para envolver clases viejas), `ModuleRegistry` (orden de registro, errores aislados), `/ns reload <modulo|all>` con autocompletado; módulos: economia, diversion, eventos, cajas, pueblo, borde. JUnit 5 en `build.gradle.kts`; `ModuleRegistryTest` 7/7 en verde (corrido con JUnit standalone). Supuesto: las clases existentes se envuelven con `Module.of` en vez de reescribirlas (convertirlas una por una queda en Ideas). Recargar un módulo relee config.yml primero.
- [x] **T0.4 Capa de datos asíncrona + Flyway**
  Dep: T0.3. HikariCP con los valores de `base_datos` en `docs/config.yml`, `AsyncDb` (CompletableFuture + vuelta al main thread) y Flyway con `V1__base.sql`, que copia las tablas de `docs/schema.sql`. Hecho cuando: el servidor arranca y crea las tablas en la BD dev. Aplicar: reiniciar Survival.
  Hecho: `DataLayer` (HikariCP 7.1.0 + Flyway 13.13.0 con `flyway-mysql`, reubicados en el jar), `AsyncDb` (executor propio, `query`, `transaction` con COMMIT/ROLLBACK, `onMain` vuelve al main thread), `db/migration/V1__base.sql` = `docs/schema.sql` sin CREATE DATABASE/USE. `AsyncDbTest` 3/3 en verde. Probado contra MariaDB 10.11 local con tablas previas: baseline 0, V1 crea las 45 tablas y la vista, no toca las existentes; segundo arranque aplica 0. Supuestos: misma base de datos y credenciales que el resto (`database.json`, `minecaft_network`), no `botanic_survival` (no hay que crear otra BD ni usuario); historial en `botanic_flyway_history`; arranca en otro hilo sin frenar el encendido y `BotanicDb` sigue igual; los SQL se copian a `plugins/NetworkSurvival/migraciones/` y Flyway los lee de ahí. En la PC compiló y pasaron 14/14 tests, pero Flyway falló al arrancar (NPE en `DryRunConfigurationExtensionStub`): Shadow 9 no unía los `META-INF/services` de flyway-core y flyway-mysql. Arreglo: `duplicatesStrategy = INCLUDE` en `shadowJar`; reproducido y verificado con un jar reubicado contra MariaDB local. Confirmado en la PC: V1 aplicada (29 → 76 tablas), segundo arranque "ya estaba al día", 0 errores.
- [x] **T0.5 Capa de UI dual**
  Dep: T0.3. `Menu` abstracto que se renderiza como `ChestMenu` (InventoryHolder propio, cancela clic y arrastre) o `FloodgateForm` según `FloodgateApi.isFloodgatePlayer`. Hecho cuando: hay un test del enrutado y un menú de ejemplo `/ns menu-test`. Aplicar: reiniciar Survival. `PARAR`
  Hecho: `Menu` (título, texto, hasta 7 `Button` con acción), `ChestMenu` (holder propio, cancela clic y arrastre, acción en el siguiente tick), `FloodgateForm` (SimpleForm, respuesta al main thread), `MenuRouter` (Bedrock → formulario; sin Floodgate o si el formulario falla → cofre). `MenuRouterTest` 4/4 en verde. `/ns menu-test` con 3 botones. Supuesto: el enrutado usa `plugin.isBedrock` (ya llama a `FloodgateApi.isFloodgatePlayer`). Los menús viejos (NpcMenu, MainMenu, tienda…) siguen igual; pasarlos a `Menu` queda en Ideas. Falta: probarlo en Java y Bedrock en la PC.

## Fase 1 · Economía blindada (correcciones críticas)

- [x] **T1.1 Proveedor Vault único + ledger**
  Dep: T0.4. GDD: no. Ref: `economia`, `balances` y `economy_ledger`. Wallet/bank en centavos, transferencias atómicas, ledger en lote. Desactivar la economía de EssentialsX y los comandos `/sell`, `/worth` y los carteles [Sell]. Hecho cuando: tests de transferencia (saldo insuficiente, concurrencia simulada) en verde. Aplicar: reiniciar Survival.
  Hecho: `Accounts` (cartera en centavos en memoria, sin saldo negativo, transferencias con las dos patas y `txGroup`), `EconomyStore` (`balances` + `economy_ledger` en lote; restas con `UPDATE ... WHERE wallet >= ?` y una fila exacta; las dos patas con savepoint), `EconomyService` (espera a la capa de datos al encender, importa EssentialsX una vez, carga todas las carteras, registra `BotanicEconomy` en Vault con prioridad Highest y guarda cada 1 s fuera del main thread), `/dinero`, `/pagar`, `/topdinero`, `/ns dinero dar|quitar|poner`, `CommandCosts` (cobra /home, /tpa y /warp al teletransportar). `Shop` usa Botanic Economy directo con motivo en el ledger. Plantilla de Essentials v4: sin `command-costs` y sin /balance, /pay, /baltop, /eco (/sell, /worth y carteles [Sell] ya estaban apagados). `AccountsTest` 6/6 (saldo insuficiente, 8 hilos x 5,000 pagos sin crear ni perder dinero); `EconomyStore` probado contra MariaDB local (importa una vez, transfiere, rechaza las dos patas si la BD no tiene el saldo). Supuestos: todas las carteras viven en memoria (Vault responde sin tocar la BD); `balances.bank` aún no se usa, el banco sigue en `botanic_bank` hasta T1.5; si MariaDB no responde al encender se queda EssentialsX y /dinero y /pagar funcionan sobre ella; el saldo de EssentialsX no se borra. Config v6 (`version-economia`).
- [x] **T1.2 Comerciante con tramos y precios dinámicos**
  Dep: T1.1. Ref: `economia.mercado`. Tramos 100/50/20 %, tope de $12,000/día, multiplicador dinámico por ítem y `daily_counters`. Hecho cuando: tests de tramos y del decaimiento del precio. Aplicar: reiniciar Survival.
  Hecho: `MarketPricing` (tramos 100/50/20 %, tope de $12,000/día, multiplicador dinámico `max(0.30, 1 - 0.7 × volumen/cuota)` con vida media de 12 h; se calcula unidad por unidad), `Market` (ganado hoy y volumen por ítem en memoria; se guarda en `daily_counters` y `market_items` cada 30 s fuera del main thread), integrado en `/vender`, vender todo, vender la mano y la varita de venta (solo se sacan las unidades que se compran). Mensajes de tope y de cuánto llevas hoy. `MarketPricingTest` 6/6. Supuestos: se conservan los precios actuales de `shop.items` (no los de docs/config.yml); el día es el de la hora local del servidor; la relación compra/venta de 3× ya la cumple la tabla actual.
- [x] **T1.3 Anti-alt y tiempo activo/AFK**
  Dep: T1.1. Ref: `anti_alt`. Hash de IP con pepper, linking de Floodgate, tiempo activo sin AFK, límite de 2 cuentas con grifos por IP, bloqueo de `/pay` en cuentas nuevas. Hecho cuando: hay tests de la política de grifos. Aplicar: reiniciar Survival.
  Hecho: `FaucetPolicy` (2 personas más antiguas por hash de IP, Java+Bedrock vinculadas = 1, 30 min activos en 24 h para misiones/fuente, 24 h activas para /pagar), `AntiAlt` (al entrar guarda `players` y `player_ip_hashes` con SHA-256 + `pepper.key` propio; cada minuto suma tiempo activo si movió la cámara en los últimos 5 min; guarda en `players.playtime_active_s` y `daily_counters.active_seconds`), `FloodgateLink`. Aplicado a /diario (solo conexión), misiones y fuente (conexión + tiempo activo), /pagar (cuentas nuevas) y pago por monstruos (pausa si AFK). `FaucetPolicyTest` 8/8. Supuestos: la primera vez se toma como tiempo activo el tiempo jugado de la estadística de Minecraft; "últimas 24 h" = hoy + la parte de ayer que falta del día; el staff no se bloquea; sin MariaDB no se bloquea a nadie; el interés del banco y los votos se conectan en T1.5.
- [x] **T1.4 Pago por mobs con anti-granja**
  Dep: T1.3. Ref: `economia.monstruos`. Exigir 50 % del daño hecho por el jugador, celdas de 32×32, topes de $200 por hora y $1,500 por día. Hecho cuando: hay tests de penalización por densidad. Aplicar: reiniciar Survival.
  Hecho: `MobPayout` (50 % de la vida hecha por el jugador, celdas de 32×32 con ventana de 10 min y ×0.10 pasadas 40 muertes, topes de $200/h y $1,500/día en centavos) y `MobRewards` (cuenta el daño de cada jugador, incluidas flechas; no pagan generadores, mazmorras ni AFK; lo ganado hoy se guarda en `daily_counters.mob_earned`). Sustituye al pago que estaba en `Shop`. `MobPayoutTest` 6/6. Supuestos: el multiplicador de evento y de profesión se aplica después del tope (como antes); la esencia Sombra y la XP de Combate no se tocan aquí. Config v7 (`mob-rewards.*` nuevos).
- [x] **T1.5 Misiones diarias/semanales, votos, fuente, banco y lotería**
  Dep: T1.3. Ref: `economia.misiones|votos|banco|fuente_deseos|loteria_dominical`. Hecho cuando: las probabilidades de la fuente suman 1 (test) y el interés exige misión y tiempo activo. Aplicar: reiniciar Survival.
  Hecho: misiones diarias cuentan en `daily_counters.missions_done`; misión semanal (completar todas las diarias 5 días de la semana = $2,500). Banco: 0.1 %/día con tope de $100 y solo si hubo misión en las últimas 24 h y 30 min activos (`BankInterest`); si no, ese día se pierde. Fuente: premios con probabilidades que suman 1 (`WishTable`, valor esperado $135) y 5 h activas totales para usarla. Lotería del domingo (`Lottery`, `/loteria`): boletos de $250, máx. 10 por semana, 2 h activas, sorteo el domingo a las 20:00 (o al encender si se perdió), 75 % al ganador y el resto se destruye; tablas `lottery_tickets` y `lottery_draws` (migración V2). Votos: `/ns voto <jugador> <sitio>` paga $250 una vez por sitio, conexión y día (`vote_log`) y premia rachas de 7 y 30 días. `WishTableTest` 3/3, `BankInterestTest` 1/1, `LotteryDrawTest` 2/2. Supuestos: los votos llegan por un comando de consola (lo llamará un plugin de votos como VotingPlugin; no se añade dependencia); el "polvo estelar" de la fuente se cambió por 1 esencia estrella hasta T2.4; la semana de la misión semanal y la racha de votos se guardan en el PDC del jugador; el bote = boletos × precio actual; un voto con el jugador desconectado paga sin racha. Config v8.
- [x] **T1.6 Subastas atómicas, buzón y duelos con escrow**
  Dep: T1.1. Ref: `auctions`, `mailbox`, `duels`. Compra con `WHERE status='ACTIVE'` y entrega después del COMMIT. Hecho cuando: un test de doble compra concurrente deja exactamente un ganador. Aplicar: reiniciar Survival.
  Hecho: `AuctionStore` (SQL de `auctions` y `mailbox`: publicar, comprar, quitar y caducar con `UPDATE ... WHERE status='ACTIVE'`; caducar manda el objeto al buzón en la misma transacción; recoger del buzón con `WHERE claimed_at IS NULL`). `Auctions` ahora usa esas tablas: cobra en memoria, cambia la fila y solo después del COMMIT entrega el objeto y paga al vendedor; si otro ganó, devuelve el dinero. La primera vez importa las ventas y lo "por recoger" del sistema anterior (marcador `subastas-importadas.txt`; `botanic_auctions` y `subastas.yml` quedan sin tocar). `Mailbox` + `/buzon` (cofre en Java, formulario en Bedrock). `Duels` + `/duelo <jugador> <apuesta>`: fila ESCROW con límite de 3 por pareja al día, las dos apuestas se retienen antes de empezar, el golpe que mataría termina el duelo (sin perder equipo), desconectarse = perder, 5 min = empate con devolución, 5 % destruido; al encender se devuelven las apuestas de duelos que quedaron abiertos según el ledger. `AuctionStoreTest` 3/3 contra MariaDB (16 compradores a la vez: exactamente 1 gana; el CI ahora levanta una MariaDB para esta prueba), `DuelRulesTest` 4/4. Supuestos: sin MariaDB las subastas, el buzón y los duelos cierran (antes las subastas seguían con subastas.yml); no se añadió la comisión de publicación del 2 % (no la pide la tarea); el duelo es donde están los dos (aún no hay Coliseo) y entre ellos se permite el PvP aunque una protección lo bloquee; mismo hash de IP no puede retarse.
- [x] **T1.7 Regulador de inflación e Índice Botánico**
  Dep: T1.2. Ref: `inflacion`, `economy_snapshots`. Job horario y factor aplicado a los grifos. Hecho cuando: hay test de la fórmula `clamp`. Aplicar: reiniciar Survival.
  Hecho: `InflationMath` (`factor = clamp(1 - k × (crecimiento semanal - objetivo), 0.70, 1.10)`, 1.0 las primeras 2 semanas de fotos o sin dato de hace 7 días) e `Inflation` (foto cada hora en `economy_snapshots`: carteras en memoria + `botanic_bank` (banco y tesorerías), grifos y sumideros del ledger en 24 h, jugadores vistos en 24 h; el factor se guarda y se recupera al encender). `Shop.pay` (todas las recompensas del servidor y las ventas al Comerciante) multiplica por el factor y devuelve lo pagado, y los mensajes muestran esa cifra; las devoluciones (mazmorra) pasan a `payOffline`, que no lo aplica. `/indice` para todos: dinero en circulación, cambio en 7 días, factor, entradas y salidas de 24 h, subastas de 24 h, jugadores y precio medio de 10 ítems clave (con el multiplicador del Comerciante). `InflationMathTest` 5/5. Supuestos: "grifos y sumideros" del ledger son brutos (un reembolso cuenta como grifo), solo informativos; el factor se basa en la masa monetaria. No se publica aún en el tablón de la Plaza (solo `/indice`); queda en Ideas.
- [x] **T1.8 Bloqueos de escape**
  Dep: T1.1. Combat tag de 15 s; bloquear `/home`, `/tpa`, `/back` y `/pay` en combate e instancias; desconexión en combate = muerte. Hecho cuando: hay test del filtro de comandos. Aplicar: reiniciar Survival.
  Hecho: `CombatFilter` (nombre del comando sin "/", sin "plugin:" y en minúsculas; "/essentials:home" también se bloquea) y `CombatTag` (un golpe entre jugadores, incluidas flechas, marca a los dos 15 s con aviso y cuenta en la barra; marcado o en una mazmorra no se pueden usar los comandos de `combate.comandos-bloqueados`; salir marcado = `setHealth(0)` y soltar las cosas). `CombatFilterTest` 4/4. Supuestos: la lista incluye también /homes, /tpahere, /tpaccept, /warp, /spawn, /recursos, /mina y /ciudad, que sirven igual para huir; solo PvP marca (no los monstruos); no se mata al que expulsa el staff, al que sale por error del servidor ni al apagar; en un duelo salir ya es perder sin soltar nada; el staff con `networksurvival.combate.saltar` (op) no se bloquea. Módulo `combate` en `/ns reload`.
- [ ] **T1.9 PRUEBA-EN-VIVO economía**
  Dep: T1.1–T1.8. Probar venta, tramos, subasta, duelo y pago de mobs en Java y en Bedrock. Anotar los fallos como tareas nuevas. `PARAR`

## Fase 2 · Progresión RPG

- [x] **T2.1 Bloques naturales (bitset en PDC del chunk)**
  Dep: T0.3. Marcar los bloques colocados por jugadores y limpiar la marca al romperlos. Hecho cuando: test de la serialización del bitset. Aplicar: reiniciar Survival.
  Hecho: `PlacedBits` (un bit por bloque, solo secciones 16×16×16 con marcas, 512 bytes cada una; formato versionado; datos dañados = sin marcas) y `PlacedBlocks` (PDC del chunk, caché de chunks cargados, se escribe al descargar el chunk, cada 5 min y al apagar; los pistones mueven la marca y las explosiones la borran). `Fun` usa la marca en vez del conjunto en memoria de 50,000 bloques que se perdía al reiniciar. `PlacedBitsTest` 4/4. Supuestos: los bloques que caen (arena, grava) pierden la marca al caer; los bloques puestos antes de esta versión cuentan como naturales.
- [x] **T2.2 Habilidades 1–50 con write-behind**
  Dep: T2.1, T0.4. GDD: `## Capa RPG`. Ref: `habilidades`. Caché y volcado cada 30 s. Hecho cuando: hay test de la curva de XP. Aplicar: reiniciar Survival.
  Hecho: `SkillCurve` (100 × nivel^1.6, configurable en `habilidades.curva-base` y `curva-exponente`, máximo 50) y `SkillSync` (lo cambiado se vuelca cada 30 s a la tabla `skills` en otro hilo, y al apagar; al encender se toma lo mayor entre la tabla y PlayerStore). La curva vieja era 50 × nivel^1.6: la primera vez (tabla vacía, marcador `habilidades-curva-v2.txt`) se duplica la XP de todos, así nadie cambia de nivel. `SkillCurveTest` 4/4 (fórmula, niveles ↔ totales, curva creciente, duplicar XP = mismo nivel). Supuestos: se conservan las habilidades, perks y profesiones que ya había en `Progress`; PlayerStore sigue guardando también la XP (copia de respaldo). Módulo `habilidades` en `/ns reload`.
- [x] **T2.3 Árbol de talentos**
  Dep: T2.2, T0.5. Elegir 1 de 2 cada 5 niveles; un reset gratis por temporada. Implementar los talentos del nivel 10 de la tabla del GDD; el resto como stubs configurables. Hecho cuando: el menú funciona en las dos versiones y hay test de elegibilidad. Aplicar: reiniciar Survival.
  Hecho: `TalentRules` (escalones múltiplos de 5, nivel requerido, una vez por escalón, opción B opcional, reinicio gratis una vez por temporada), `Talents` (tablas `talents` y `talent_resets` en la migración V3; caché por jugador conectado; `/talentos` con la capa `Menu`: cofre en Java y formulario en Bedrock; aviso al subir de nivel) y `TalentEffects` con los 12 talentos del nivel 10: Veta (doble botín 8 %, no con Fortuna), Topo, Leñador ágil, Reforestador, Mano verde, Pastor, Paciencia, Cazatesoros, Guardián, Arquero, Arqueólogo e Ingeniero (pala II gratis una sola vez por jugador). Las cumbres del nivel 50 son de texto ("Próximamente"). `TalentRulesTest` 5/5. Supuestos: reiniciar borra todos los talentos de todas las habilidades; Paper no tiene evento de cepillado, así que Arqueólogo detecta el objeto que sale del bloque que el jugador cepilla; los escalones 5, 15… 45 se pueden añadir en `talentos.arbol` sin tocar código. Falta probar el menú en Java y Bedrock (T2.9).
- [x] **T2.4 Esencias virtuales, Polvo y Estrellas con tope semanal**
  Dep: T2.2. Ref: `esencias`. Una tirada por golpe en herramientas de área y multiplicador máximo ×2. Hecho cuando: hay test del tope semanal y del apilado. Aplicar: reiniciar Survival.
  Hecho: `EssenceRules` (tope semanal de estrellas, apilado de multiplicadores con tope ×2, semana ISO, polvo → estrellas) y `EssenceWallet` (tabla `essences` + `essence_ledger`; en memoria con el jugador conectado, cada cambio se escribe como suma en otro hilo; lo que llega mientras carga se aplica al terminar; estrellas de premios con tope de 4 por semana en `weekly_counters`). `Items` usa el monedero para contar, cobrar y dar (sin MariaDB sigue con objetos como antes); las esencias que aún son objetos se convierten solas al recogerlas, al cerrar un inventario, al entrar y cada minuto. Herramientas de área: una sola tirada de esencia por golpe. Trébol ×2 y el evento "esencias" se multiplican con tope ×2. Polvo Estelar nuevo: vuelve a la fuente (3 de polvo, como en el diseño) y `/esencias convertir` cambia 10 por 1 estrella (sin tope). `EssenceRulesTest` 4/4. Config v9. Supuestos: el tope semanal no se aplica a la conversión de polvo ni a lo que da el staff; las esencias guardadas en cofres se convierten cuando el jugador las saca.
- [x] **T2.5 Herramientas I–III con desgaste y reparación**
  Dep: T2.4, T1.1. Ref: `herramientas`. UUID en PDC + `tool_registry`, sin Mending, área bloque a bloque y blacklist. Hecho cuando: hay test de los costos de reparación y de la blacklist. Aplicar: reiniciar Survival.
  Hecho: `ToolRules` (costo de reparar = base del nivel 200/500/1000 + $400 por cada 1000 de desgaste, tope $3,000; lista negra del área) y `ToolForge` (UUID en el PDC y fila en `tool_registry` al usarla por primera vez, al mejorarla y al repararla; sin Mending: no repara con XP, el yunque no se la pone y se quita al mejorar o reparar; `/reparar` con la capa `Menu`, solo en el pueblo). El área ya rompía bloque a bloque con `breakBlock` (pasa por las protecciones); ahora además salta la lista negra. Mending quitado del nivel III en `mejoras`. `ToolRulesTest` 3/3. Config v10. Supuestos: el desgaste es el daño actual de la herramienta; las herramientas viejas con Mending lo conservan hasta repararlas o mejorarlas, pero ya no reparan con XP. Quedan como estaban (anotado en Ideas): martillo 3×3 en vez de 2×3 y Fortuna en toda el área.
- [x] **T2.6 Accesorios (menú de 3 ranuras) y vocaciones**
  Dep: T2.4, T0.5. Ref: `accesorios`, `profesiones`. Hecho cuando: el menú funciona en las dos versiones y hay test del cooldown de 7 días. Aplicar: reiniciar Survival.
  Hecho: `AccessorySlots` (ranuras en la tabla `accessories`; poner saca el ítem, quitar lo devuelve o al buzón; menú dual con `Menu`), `V4__accesorios.sql` (ENUM → VARCHAR para usar los ids del config), `VocationRules` + `VocationRulesTest` (espera de 7 días, venta por fuente, descuento), `VocationEffects` (explorador), menú dual de `/profesion` con confirmación, vocación Artesano, config v11.
  Supuesto: las ranuras son `accesorios.maximo-activos` (3, tope 6). Los accesorios en el inventario ya no dan efecto; al entrar se avisa que hay que ponerlos. Sin MariaDB sigue el modo viejo (desde el inventario).
  Supuesto: `/accesorios` abre las ranuras en cualquier sitio; solo `/accesorios fabricar` es del spawn. La v11 cambia solo esa entrada de `solo-spawn` y el botón del Joyero.
  Supuesto: el +10 % de dinero ahora es por fuente (minerales, madera, cosechas, pescado; monstruos ya estaba). Antes el bonus de minero se aplicaba a toda venta. El descuento del artesano es solo en dinero, no en esencias.
  Supuesto: explorador cobra $50–150 (con el factor de inflación) la primera vez que se genera el botín de un cofre de estructura (`LootGenerateEvent`) y hace +10 % de daño a jefes. Las misiones propias de cada vocación quedan en Ideas.
- [x] **T2.7 Bestiario, Diario y logros**
  Dep: T2.2. Hecho cuando: los rangos del bestiario suman un bonus máximo de 5 % (test). Aplicar: reiniciar Survival.
  Hecho: `BestiaryRules` + `BestiaryRulesTest` (rangos 10/50/250/1000/5000, +1 % por rango con tope duro de 5 %, familias, capítulos, categorías), `Bestiary` (tabla `bestiary`, suma en memoria y vuelca cada 30 s con `kills = kills + ?`; bonus de daño; títulos de familia; `/bestiario` dual con familias, páginas y entradas), `Journal` (`/bitacora`: páginas como papel con clave en PDC que salen en cofres de estructuras; clic derecho la guarda en `journal_pages`; capítulo completo = título), `Titles` (`player_titles`), `/logros` pasa a menú dual con 5 categorías y puntos; tipos nuevos de logro `bestiario`, `paginas`, `titulos`. `V5__bestiario_y_bitacora.sql`, config v12.
  Supuesto: "Diario" se llama Bitácora del Explorador y usa `/bitacora` porque `/diario` ya es la recompensa diaria. Hay 2 capítulos y 14 páginas de ejemplo (no 120); se añaden en el config. Un título se gana con todos los mobs de la familia en rango 2 (`rango-para-familia`). Los títulos se ven en menús y en /logros; mostrarlos en el chat queda en Ideas. No cuentan mobs de jaula ni jefes. La recompensa "cosmética" de capítulo es el título por ahora.
- [x] **T2.8 Tutorial "Brote" con el Guía de Viajes (10 pasos)**
  Dep: T2.3, T2.5. Hecho cuando: la cadena se completa en un servidor de prueba. Aplicar: reiniciar Survival.
  Hecho: `TutorialRules` + `TutorialRulesTest` (orden de pasos, fin, arranque solo para nuevos), `Tutorial` (fila en `missions_active` ranura 20 clave "brote"; avanza con `UPDATE ... WHERE progress = ?`; paga cada paso con `Shop.pay` salvo AFK; al final $500 y un martillo; `/brote` dual con la lista de pasos y "Saltar" con confirmación). Disparadores desde `Npcs` (tocar aldeano), `Progress.addXp` y `Fun.sold`. Botón "Tutorial Brote" en el Guía de viajes (config v13).
  Supuesto: los 10 pasos son 8 aldeanos + subir una habilidad + vender; la "mentoría" y la ficha de /ciudades quedan para cuando existan (Fase 3). Los jugadores que ya habían entrado no lo empiezan solos; pueden con /brote.
  Falta: completar la cadena en la PC con un jugador (va en la prueba en vivo T2.9).
- [ ] **T2.9 PRUEBA-EN-VIVO progresión** `PARAR`

## Fase 3 · Ciudades y comunidad base

- [x] **T3.1 Índice espacial de ciudades y parcelas**
  Dep: T0.4. GDD: `### Ciudades y Naciones`. Mapa chunkKey → ciudad y parcelas como AABB; listeners de protección; GriefPrevention bloqueado dentro de las ciudades y de su zona de 150 bloques. Hecho cuando: hay tests de consulta punto→parcela y de solapamiento. Aplicar: reiniciar Survival.
  Hecho: `CityIndex` + `CityIndexTest` 5/5 (territorio = cuadrado de radio por nivel alrededor del núcleo, zona reservada, punto→ciudad, punto→parcela, parcelas que se pisan o salen de la ciudad, distancia entre ciudades), `CityLands` (carga `cities`/`city_members`/`plots`/`plot_trust` del V1 en el índice; protege romper, poner, cubos, cofres, marcos, explosiones, pistones, fuego y líquidos; cancela crear o agrandar terrenos de GriefPrevention que toquen la zona reservada, por reflexión). Permiso `networksurvival.ciudades.saltar`. Config v14 (`ciudades.zona-reservada`, `ciudades.niveles.*.radio`).
  Supuesto: las ciudades viejas (sobre terrenos de GriefPrevention, tablas `botanic_*`) siguen igual; las nuevas llegan con la Piedra de Fundación (T3.2). Pasar las viejas al sistema nuevo es una decisión aparte (en Ideas). Mientras `cities` esté vacía, nada cambia en el servidor. Permisos provisionales por rol hasta T3.3.
  Falta: confirmar en la PC el nombre de los eventos de terrenos de la versión de GriefPrevention instalada (el log lo dice al encender).
- [x] **T3.2 Piedra de Fundación, Contrato de Fundación y validaciones**
  Dep: T3.1, T1.1. Token PDC de un solo uso, inmovible (pistones y explosiones), chequeo de integridad, vista previa con partículas. Hecho cuando: hay test de que una lodestone renombrada se rechaza. Aplicar: reiniciar Survival.
  Hecho: `FoundationRules` + `FoundationRulesTest` 4/4 (la piedra se reconoce solo por el token del PDC que existe en `foundation_tokens`). `FoundationStore` + `FoundationStoreTest` (MariaDB: el contrato solo compra si alcanza; vencido se devuelve entero; 8 colocando la misma piedra a la vez → 1 ciudad y la piedra ya no vale otra vez). `CityFoundation`: `/ciudad fundar [aportar|comprar|cancelar|recuperar]` (Contrato de Fundación del clan, se devuelve si vence a los 7 días o se cancela; el líder compra la piedra y lo aportado se destruye), vista previa agachado + clic derecho (territorio y zona reservada con partículas), al colocarla revisa token, clan (miembros, horas, personas distintas, conectados) y lugar (mundo, spawn, otras ciudades) y funda en una transacción; la piedra no se rompe ni se mueve (pistones, explosiones, withers) y cada 5 min se repone si falta (queda en `city_audit`). Config v16 (`ciudades.fundacion`). Decisión de Moises: reemplaza a `/ciudad crear`.
  Supuesto: los clanes son los de `/clan` (`botanic_clans`), no la tabla `clans` de V1. Funda solo el líder del clan; los miembros del clan entran como ciudadanos. Las ciudades viejas siguen con sus comandos hasta pasarlas al sistema nuevo (hay que saber cuántas hay). Sin `item_model` en la piedra hasta que el pack la tenga (si no, se vería morada).
  Falta: probarlo en vivo con 3 cuentas.
- [x] **T3.3 Roles, permisos y auditoría pública**
  Dep: T3.1. Bitmask por rol, `/ciudad permiso`, `city_audit` y alcalde inactivo. Hecho cuando: hay test de que el Alcalde no puede editar una parcela vendida. Aplicar: reiniciar Survival.
  Hecho: `CityPerms` + `CityPermsTest` (4 tests: el Alcalde no edita una parcela vendida ni con todos los permisos extra; congelada solo sacar cosas; herencia de roles y permisos extra; expulsar y alcalde inactivo). `CityLands` usa `CityPerms` (zona central de 15 alrededor de la piedra, público, cofres públicos, parcelas) y carga permisos extra, piedra, nivel, estado, alcalde y tesorería. `CityGov`: `/ciudad` (menú dual), `info`, `invitar`, `unirse`, `salir`, `expulsar`, `rol` (incluye ceder la alcaldía), `permiso <jugador> <permiso> <si|no>`, `registro` (últimas 10 líneas de `city_audit`); todo cambio va a la auditoría en la misma transacción. Alcalde 21 días sin entrar → el Asistente más antiguo (cada hora se revisa). Fuego amigo apagado también dentro de la misma ciudad nueva. Config v17.
  Supuesto: quien está en una ciudad vieja sigue con los comandos viejos; el resto usa los nuevos. Los bits de `perms` siguen el orden de `CityPerms.Perm` (no reordenar). Sin Asistente no se cambia el Alcalde.
  Falta: probarlo en vivo.
- [x] **T3.4 Parcelas: venta, alquiler, impuestos y morosidad**
  Dep: T3.3. Ref: `ciudades.parcelas`. Hecho cuando: hay tests de la quema del 10 %/5 % y de gracia → congelada → desalojo. Aplicar: reiniciar Survival.
  Hecho: `PlotRules` + `PlotRulesTest` (3 tests: quema 10 %/5 % con redondeo; gracia 7 d → congelada → desalojo a los 21 d; desde cuándo debe y renovar el alquiler). `V7__parcelas_y_trabajos.sql` (`server_jobs`, `cities.daily_tax`, `plots.tax_debt_since`); `Jobs.claim` + `JobsTest` (un trabajo corre una vez por periodo aunque se reinicie). `CityPlots`: `/ciudad parcela` (info donde estás, `esquina` ×2, `crear <tipo> <venta|alquiler> <precio>`, `comprar|alquilar`, `pagar`, `vender <precio>` (reventa), `precio`, `dejar`, `confiar <jugador> <nivel>`, `quitar`, `lista`) y `/ciudad impuesto <dinero>`. El dinero se cobra antes y la fila se cambia con la parcela bloqueada (`FOR UPDATE`); si otro se adelantó, se devuelve. Cobro diario: impuestos × tipo y estado por morosidad; al desalojar, los cofres de la parcela (solo su mitad en cofres dobles) van al buzón. Todo a `city_audit`. Máximo de parcelas por nivel. Config v18.
  Supuesto: parcelas de suelo a cielo (toda la altura). Desalojo = 7 días de gracia + 14 congelada. Los impuestos se pagan a mano (`/ciudad parcela pagar`), no se cobran solos del monedero. La zona central no puede ser parcela.
  Falta: probarlo en vivo.
- [x] **T3.5 Niveles, mantenimiento escalonado y edificios municipales**
  Dep: T3.4. Ref: `ciudades.niveles|mantenimiento|edificios`. Hecho cuando: hay test de los escalones de impago 1→4. Aplicar: reiniciar Survival.
  Hecho: `UpkeepRules` + `UpkeepRulesTest` (3 tests: escalones de impago 1 DEUDA → 2 SUSPENDIDA → 3 EMBARGADA → 4 DISUELTA y pagar vuelve a ACTIVA; cobro y requisitos de mejora; periodo semanal domingo 20:00). `CityUpkeep`: cobro semanal una sola vez (`server_jobs`) de la tesorería (nivel + parcela ocupada + ciudadano, se destruye); en DISUELTA los miembros quedan libres y las parcelas pagadas siguen protegidas (lo público queda abierto, ya no reserva zona). `/ciudad ir` (solo al día), `donar`, `mejorar` (tesorería + estrellas del Alcalde + ciudadanos mínimos + espacio libre), `edificio [construir <id>]`. Beneficios que ya funcionan: sin daño de caída, yunque irrompible y Velocidad I dentro de tu ciudad; Taller: −15 % en /reparar. Aviso al entrar si la ciudad debe. Config v19.
  Supuesto: la tesorería nunca se retira a jugadores. Granero, Tablón, Mercado municipal, Embajada, Banquero, Nación y Comerciante propio se pueden construir/listar pero su efecto llega con sus tareas (dice "próximamente").
  Falta: probarlo en vivo (cambiar `ciudades.mantenimiento.dia/hora` para forzar un cobro).
- [x] **T3.6 Prestigio semanal y /ciudades (registro público)**
  Dep: T3.5. Hecho cuando: hay test del cálculo de prestigio. Aplicar: reiniciar Survival.
  Hecho: `PrestigeRules` + `PrestigeRulesTest` (2 tests: cálculo con todas las fuentes y valores de config; ciudadano activo con 3 h). `V8__prestigio_y_registro.sql` (`city_activity`, `city_profile`). `CityPrestige`: cuenta minutos activos (no AFK) de los ciudadanos por semana (se guardan cada 5 min); al cobrar el mantenimiento calcula el prestigio de la semana cerrada (`prestige_week`, suma a `prestige_season`, queda en el registro). `/ciudades` (menú dual: Faro primero, luego prestigio; ficha al tocar) y `/ciudad perfil <descripcion|estilo|idioma|novatos>`. Config v20.
  Supuesto: encargos, KOTH, eventos y objetivos comunitarios suman 0 hasta que existan esos sistemas. Premios mensuales y "Ciudad Acogedora" quedan para la temporada (T5.6).
  Falta: probarlo en vivo.
- [x] **T3.7 Contratos P2P, mentoría, reputación (/gracias)**
  Dep: T1.6. Hecho cuando: hay test del escrow de contrato. Aplicar: reiniciar Survival.
  Hecho: `V6__contratos_mentoria_gracias.sql`; `ContractStore` + `ContractStoreTest` (12 que entregan y el dueño que cancela a la vez → 1 solo cierre; el dueño no cobra su propio contrato; vencido no se cumple y se devuelve una vez; comisión). `Contracts` (`/contrato`: pago en garantía al publicar; al entregar se quitan los objetos primero y, si el UPDATE gana, se paga menos la comisión destruida y los objetos van al buzón de quien pidió; cancelar y vencer devuelven el pago; barrido cada 10 min; menú dual con tablón, mis contratos y confirmación). `Social` (`/gracias` 1 al día por persona, no a sí mismo ni a cuentas con la misma IP, pide 1 h activa; `/mentor apadrinar|aceptar`, veterano 50 h, novato menos de 10 h, máximo 3; hitos herramienta II, mazmorra ganada y ciudadanía pagan $500 al mentor y con los 3 de un ahijado gana el título). `AntiAlt.totalActive` y `samePerson`.
  Supuesto: los contratos piden materiales vanilla normales (sin nombre ni encantamientos); publicar exige poder usar /pagar (cuentas nuevas no). "XP del Pase" del mentor queda para cuando exista el Pase. La reputación se ve en /gracias y /mentor; el perfil (/perfil) aún no existe.
- [ ] **T3.8 PRUEBA-EN-VIVO ciudades** `PARAR`

## Fase 4 · Contenido PvE y modelos

- [x] **T4.1 ModelProvider con fallback vanilla**
  Dep: T0.3. GDD: `## Contenido extra`. Interfaz con implementación BetterModel (por defecto) y stub para ModelEngine; el mob base siempre visible para quien no tiene el pack. Hecho cuando: hay test de selección de proveedor por config. Aplicar: reiniciar Survival.
  Hecho: `ModelSelect` + `ModelSelectTest` 3/3 (lo pedido si está disponible; si no, vanilla; valor raro = bettermodel), `Models` (interfaz `Provider` con `Vanilla`, `ModelEngineStub` y `BetterModelProvider` por reflexión: `BetterModel.model(nombre)` → `getOrCreate(BaseEntity.of(mob))` → `close()` al morir o si el mob desaparece). `ns reload modelos` (y `ns reload ciudades` para el índice de T3.1). BetterModel en softdepend. Config `modelos.proveedor`.
  Supuesto: sin dependencia nueva al compilar (reflexión, como GriefPrevention); la API se tomó de la documentación de BetterModel 2.x. El mob base nunca se oculta.
  Falta: probarlo con BetterModel instalado y un modelo (T4.8).
- [x] **T4.2 Grietas de la Marchitez**
  Dep: T4.1, T2.4. Aparición fuera de ciudades y reclamos, oleadas, Corazón, crecimiento a las 2 h, reparto por participación, `/grietas`. Hecho cuando: hay test de validación de ubicación. Aplicar: reiniciar Survival.
  Hecho: `RiftRules` + `RiftRulesTest` 4/4 (ubicación: mundo, borde, spawn, ciudad, reclamo, otra grieta, suelo; nivel cada 2 h; reparto por daño con mínimo 3 %; tamaño de oleada), `Rifts` (busca sitio cargando el chunk en asíncrono; revisa centro y 4 esquinas contra ciudades nuevas y terrenos de GriefPrevention; oleadas con equipo según nivel; Corazón = shulker quieto, invulnerable hasta acabar las oleadas, con modelo si hay BetterModel; barra de jefe; premio de esencias, Polvo y página de Bitácora al 25 %; `/grietas` dual; `/grietas abrir|cerrar` para admins). Config `grietas`.
  Supuesto: viven en memoria (un reinicio las cierra y borra sus mobs). Los mobs especiales del GDD (Brotespina, Polilla, Hongo, Gólem) son por ahora mobs vanilla con equipo; sus habilidades van con los modelos (T4.7). Sin dinero en el premio (solo esencias, Polvo y páginas), como dice el GDD.
- [x] **T4.3 Instancias de mazmorra + mazmorras Normales**
  Dep: T4.1, T1.8. Mundo vacío, pegado de esquemas con FAWE, oleadas, puzle y jefe. Hecho cuando: Cueva de las Raíces se completa de principio a fin. Aplicar: reiniciar Survival + `ns reload esquemas`.
  Hecho: `DungeonRules` + `DungeonRulesTest` (2 tests: huecos de instancia, espera entre partidas, puzle de orden). `Dungeons`: hasta `mazmorras.instancias` (3) salas por mazmorra (cada grupo la suya, a 256 bloques), espera por jugador y mazmorra (`espera-minutos`: 30/45/60), puzle entre oleadas y jefe (bloques de colores en el orden anunciado con título; un error reinicia; los bloques originales se restauran). `Schematics`: pega `esquemas/<id>.schem` con FAWE o WorldEdit por reflexión (sin dependencia); `ns reload esquemas` relee y la sala se rehace al usarse; sin esquema o si falla, la sala del plugin. `mazmorras.yml` se lee y escribe fuera del hilo principal. Los monstruos aparecen en el centro si el anillo choca con paredes del esquema. Config v21.
  Supuesto: el origen del esquema va en el centro del suelo de la sala. Las salas viejas (instancia 0) no se reconstruyen. La espera entre partidas se guarda en memoria (se borra al reiniciar).
  Falta: probarlo en vivo (Cueva de las Raíces de principio a fin) y dibujar los esquemas.
- [x] **T4.4 Pesadilla I–V, afijos semanales y ranking**
  Dep: T4.3. Ref: `mazmorras.pesadilla`. Penalización destruida con tope de $5,000. Hecho cuando: hay tests de la escala por nivel y de la rotación de afijos. Aplicar: reiniciar Survival.
  Hecho: `NightmareRules` + `NightmareRulesTest` (4 tests: entrada ×2 y +25 % por nivel, vida/daño +80 % y +20 %, afijos 1/2/3 por nivel, castigo 25 % con tope $5,000, rotación igual toda la semana y distinta entre semanas, ranking por nivel y luego tiempo). `NightmareStore` + `NightmareStoreTest` (BD: requisito de Normal sin morir, tope de 12 premios por semana, ranking solo con victorias sin morir, título sin duplicar) sobre las tablas de V1 (`dungeon_runs`, `dungeon_run_players`, `weekly_counters`, `player_titles`). `Nightmare`: `/mazmorra entrar <id> <1-5>` (o I–V) con requisitos (Combate 15 y Normal ganada), monstruos y jefe con más vida y daño, los 7 afijos (Vampírico, Explosivo, Enjambre, Raíces, Niebla, Furioso, Reflejo), castigo destruido al morir, tope semanal de premios, `/mazmorra ranking` y título "Cazador de Pesadillas" al primero de la semana pasada (trabajo semanal una sola vez entre servidores). Todas las partidas (también Normal) se guardan en `dungeon_runs`. Config v22.
  Supuesto: "monedero" = el saldo que usa la tienda (no hay monedero separado en el juego todavía). Premio de dinero en Pesadilla = premio Normal × (1 + 0,5 × nivel); llaves y esencias como en Normal. Solo cuentan para el requisito y el ranking quienes terminan sin morir. Las partidas de Normal jugadas antes de esta versión no cuentan como requisito.
  Falta: probarlo en vivo (Pesadilla I con 2 cuentas, morir y ver el cobro, `/mazmorra ranking`).
- [x] **T4.5 Jefes del Mundo (4) con contribución por daño**
  Dep: T4.1. Ref: `jefe_mundo`. Telegrafiado con partículas y título. Hecho cuando: hay test del reparto top 3/≥3 %. Aplicar: reiniciar Survival + `mm reload` si usa MythicMobs.
  Hecho: `BossRules` + `BossRulesTest` (3 tests: escalones top 1 / top 2-3 / participante, mínimo 3 % también para el top, vida y rotación). `Bosses`: 4 jefes nuevos (guardian-espinas, reina-colmena, titan-musgo, ahogado-abisal) que rotan en orden, aviso 10 min antes, mínimo de personas distintas con `AntiAlt.samePerson`, vida +12 % por persona, premio por escalones desde `jefe-mundo.recompensas`, aviso con título y partículas 1.5 s antes de cada habilidad, los jefes no arden con el sol. `/ns jefe mundo` lo hace aparecer sin mínimo. Config v15.
  Supuesto: sin MythicMobs (monstruos vanilla, como los jefes de antes). El aviso de habilidades también vale para los jefes de mazmorra. En servidores ya instalados `minimo-jugadores` se queda en el valor del dueño (3); la rotación nueva solo entra si la lista era la de fábrica. La rotación vuelve al primero tras reiniciar. Quien está desconectado al morir el jefe se queda sin premio (como antes).
  Falta: probarlo en vivo (`/ns jefe mundo` con 2+ cuentas pegando).
- [x] **T4.6 KOTH**
  Dep: T1.8, T3.6. Ref: `koth`. Accesorios de movimiento desactivados y 20 % a la tesorería de la ciudad. Hecho cuando: hay test de captura. Aplicar: reiniciar Survival.
  Hecho: `KothRules` + `KothRulesTest` (3 tests: captura a los 180 s, disputada y vacía se congelan, robar primero baja el contador del otro, bando ciudad > clan > jugador, participación mínima, 20 % para la ciudad, intervalo). `KothStore` + `KothStoreTest` (BD) y `V9__koth.sql` (`koth_events.winner_city` y `prestige_week`). `Koth`: cada 3 h con 4+ conectados aparece una zona al azar en el mundo de recursos (aviso con coordenadas, anillo de partículas, barra de progreso); en la zona se quitan los efectos de accesorios de movimiento (velocidad, salto, delfín) y las élitras; premios desde `koth.recompensas` (capturador: dinero, estrellas, llave rara; su bando: 30 % de estrella; participantes 120 s+: polvo); la ciudad del capturador recibe 20 % extra en la tesorería (con registro) y el KOTH cuenta en su prestigio semanal (`CityPrestige` usa `KothStore.captures`). `/koth` dice dónde está; `/ns koth [parar]`. Config nueva `koth`.
  Supuesto: el punto se elige al azar entre 300 y 1,500 bloques del centro del mundo de recursos (sin construir nada). Los AFK no capturan ni suman participación. Sin MythicMobs ni modelo. El PvP en la zona depende de GriefPrevention (la naturaleza sin reclamar ya tiene PvP). El 20 % sale del dinero que cobró de verdad (con el factor de inflación). El primer KOTH llega 3 h después de arrancar.
  Falta: probarlo en vivo (`/ns koth` con 2 cuentas de bandos distintos).
- [x] **T4.7 Pack Marchitez y pipeline de modelos**
  Dep: T4.1. Pack Java aparte (≤ 6 MB, URL versionada + SHA-1), pack Bedrock en la carpeta de Geyser, formulario completo/ligero. Hecho cuando: `ns reload pack` cambia el hash sin reiniciar. Aplicar: `ns reload pack`.
  Hecho: `PackZip` + `PackZipTest` (4 tests: mismo contenido = mismo SHA-1 y nombre `marchitez-<sha1>.zip`, el viejo no se borra, la última carpeta gana, se saltan ocultos, rechaza sin pack.mcmeta o > máximo). `MarchitezPack`: `ns reload pack` arma el zip fuera del hilo principal y, si el hash cambió, se lo vuelve a ofrecer a los conectados (id fijo, distinto del pack de insignias del proxy); al entrar se ofrece. `/pack` (cofre en Java, formulario en Bedrock) para elegir con o sin pack de modelos (se guarda en el jugador). Enlace desde `url-base` o con el servidor HTTP opcional del plugin (solo sirve `marchitez-<hash>.zip`). Copia los `.mcpack` de `pack/bedrock` a la carpeta de Geyser sin reemplazar ninguno. Viene apagado (`pack-marchitez.activado: false`).
  Supuesto: "completo/ligero" en Java = con o sin pack de modelos. La carpeta del pack que genera BetterModel se añade a mano a `fuentes` (no la adiviné). Geyser carga los packs nuevos al reiniciarse.
  Falta: en Bedrock la elección completo/ligero por jugador necesita una extensión de Geyser (en el proxy); hoy el formulario de Bedrock solo explica. Probar en vivo: activar, `ns reload pack`, cambiar un archivo, `ns reload pack` otra vez y ver el hash nuevo en el log; hace falta un enlace (CDN o el puerto abierto en el router).
- [ ] **T4.8 PRUEBA-EN-VIVO PvE** (Java con pack, Bedrock con pack, sin pack). `PARAR`

## Fase 5 · Mundo vivo, naciones y temporada

- [x] **T5.1 Proyectos de la Aldea (donación colectiva y construcción por fases)**
  Dep: T4.3 (esquemas). Ref: GDD "La Aldea que crece", `aldea`. 3 proyectos por temporada en config (materiales vanilla, esencias y dinero por proyecto), `/aldea proyectos` dual (cofre/formulario) para donar desde el inventario, barra de progreso, fases que pegan `esquemas/proyectos/<id>-<fase>.schem` si existe, placa con los 10 mayores donantes y función desbloqueada (Puerto = torneo de pesca, Observatorio = lluvia de estrellas, Coliseo = duelos clasificatorios; las funciones llegan en T5.3). Donación = sumidero (los objetos se destruyen) en una transacción con registro. Hecho cuando: hay tests del reparto por fases y del top de donantes. Aplicar: reiniciar Survival.
  Hecho: `ProjectRules` + `ProjectRulesTest` (2 tests: cada requisito pesa igual, lo de más no cuenta, fases a 1/3, 2/3 y 3/3, solo se acepta lo que falta, puntos de donante y top 10). `ProjectStore` + `ProjectStoreTest` (BD: tope por requisito con la fila bloqueada, orden de donantes, la fase sube una sola vez) y `V10__proyectos_aldea.sql` (avance, donantes y registro). `VillageProjects`: `/proyectos` (menú dual) dona del inventario (solo objetos normales), del monedero de esencias o dinero por toques; lo que no hace falta se devuelve (inventario o buzón). Cartel flotante con barra, fase y 10 mayores donantes. Al abrir una fase la anuncia y, si está configurado, pega `esquemas/proyectos/<id>-<fase>.schem`. `unlocked(funcion)` para T5.3. Config nueva `aldea-proyectos` (Puerto, Observatorio, Coliseo).
  Supuesto: las cantidades de los 3 proyectos son mías (no hay en la referencia). El cartel va junto al spawn si no se configura `placa`; no se pega nada sin `construccion` (no adiviné dónde construir). Donar da 1 punto de temporada.
  Falta: elegir el lugar de cada edificio y hacer los esquemas; probarlo en vivo.
- [x] **T5.2 Gremios de oficio y Encargos de Gremio**
  Dep: T2.6 (vocaciones). Ref: GDD "Gremios de oficio". 5 gremios (Mineros, Leñadores, Granjeros, Pescadores, Aventureros) según la vocación; Encargo semanal colectivo que cuenta lo que hacen los miembros (bloques, peces, monstruos); al cumplirlo, quien aportó gana polvo estelar (y XP del Pase cuando exista T5.6); el mejor del mes elige el evento extra. `/gremio` dual. Hecho cuando: hay tests del conteo y del reparto. Aplicar: reiniciar Survival.
  Hecho: `GuildRules` + `GuildRulesTest` (2 tests: gremio por vocación, qué habilidad cuenta, premio solo con Encargo cumplido y aporte mínimo, mejor gremio del mes). `GuildStore` + `GuildStoreTest` (BD: Encargo cumplido una sola vez, premio una sola vez, ganador y elección del mes solo por el elector) y `V11__gremios.sql`. `Guilds`: cuenta cada acción desde `Progress.addXp` (en memoria, se guarda cada minuto), anuncia el Encargo cumplido y paga polvo al momento o al volver a entrar; cada mes elige el gremio ganador y quien más aportó elige el evento extra (`/gremio elegir`, `chosenEvent()` para T5.3). `/gremio` menú dual. Config nueva `gremios`.
  Supuesto: los Encargos cuentan acciones de habilidad (minerales y no piedra). Objetivos fijos por config. El XP del Pase por Encargo llega con T5.6 (por ahora da puntos de temporada). La semana cuenta para el mes en que cae su lunes.
  Falta: probarlo en vivo.
- [x] **T5.3 Eventos horarios y calendario semanal fijo**
  Dep: T5.1, T5.2. Ref: `eventos_horarios`, GDD "Calendario semanal fijo". Ampliar `Events` (sin quitar los 4 de ahora) con la rotación de la referencia y un calendario de 20:00 por día (Pesadilla y Gaceta el lunes, pesca el martes, Mercado nocturno el miércoles, Grietas ×2 el jueves, KOTH especial el sábado, cierre el domingo). `/calendario` dual. Hecho cuando: hay test de qué toca a cada hora y día. Aplicar: reiniciar Survival.
  Hecho: `CalendarRules` + `CalendarRulesTest` (2 tests: qué evento toca cada día, a la hora y dentro de la ventana, una vez por día, semana del gremio). `Events` amplía sin quitar los 4 de antes: tipos `esencias`, `invasion` (criaturas del pantano cerca de los jugadores, lejos del spawn y fuera de las ciudades; los monstruos pagan más), `tesoro` (cofre en el mundo de recursos con pista de coordenadas; el primero que lo abre gana), `grietas` (doble de Grietas activas e intentos extra) y `pesca` (torneo, premios a los 3 primeros); `solo-calendario`, `requiere` (Proyecto construido) y duración por evento. `WeeklyCalendar`: a las 20:00 de México anuncia lo del día y lanza su evento o el KOTH especial del sábado, una sola vez por día aunque reinicie (`server_jobs`); los primeros 7 días del mes, a las 21:00, el evento que eligió el gremio ganador. `/calendario` menú dual. Config v23 (eventos nuevos) y sección `calendario`.
  Supuesto: la Caravana Mercante es el "Mercado nocturno" (el Mercado paga 50 % más), sin tienda de cosméticos (llega con T6.2). Lunes y domingo solo avisan (la Gaceta llega con T5.7; la lotería y los cierres ya corren solos). La lluvia de estrellas del Observatorio y los duelos clasificatorios del Coliseo quedan en Ideas.
  Falta: probarlo en vivo (`/ns evento carrera-del-tesoro`, `/ns evento invasion-pantano`, `/calendario`).
- [x] **T5.4 Naciones, tributo y Maravillas**
  Dep: T3.6. Ref: `naciones`. Sobre las ciudades nuevas (tablas `nations`, `nation_wonders` de V1): fundar nación con requisitos, tributo semanal (la mitad destruida), Maravillas con donación por requisito y su efecto. El sistema viejo de naciones de `Cities` se mantiene hasta pasar sus datos (como con las ciudades). Hecho cuando: hay tests del tributo y de los requisitos de Maravilla. Aplicar: reiniciar Survival.
  Hecho: `NationRules` + `NationRulesTest` (2 tests: tributo con la mitad destruida sin perder centavos, rango del tributo, requisitos para fundar y unirse, nación activa desde 2 ciudades, Maravilla completa). `NationStore` + `NationStoreTest` (BD: fundar cobrando de la tesorería, nombre repetido, unirse/salir, la capital no paga ni sale, tributo, donación con tope y Maravilla terminada una sola vez) sobre `nations`, `cities.nation_id` y `nation_wonders` de V1. `Nations`: `/nacion` (menú dual) con fundar, invitar, unirse, salir, expulsar, tributo, maravillas e ir; el tributo se cobra en la transacción del mantenimiento semanal (`CityUpkeep`). Efectos: Árbol del Mundo (Velocidad I en sus ciudades y `/nacion ir`), Faro Abisal (respiración acuática en sus ciudades), Forja Ancestral (−25 % en `/reparar`). `/nacion` sigue con el sistema viejo para quien no es de una ciudad nueva. Config v24 (`naciones.nuevas`).
  Supuesto: el costo sale de la tesorería de la capital y las estrellas del Alcalde. La estatua en la Aldea y la skin exclusiva de la Forja quedan para cuando haya modelos/cosméticos (T6.2). Las naciones viejas no se pasan solas (igual que las ciudades viejas).
  Falta: probarlo en vivo con 2 ciudades nuevas.
- [x] **T5.5 Guerras de Asedio en arena instanciada**
  Dep: T5.4, T4.3. Ref: `naciones.guerra_de_asedio`. Declaración con 48 h de anticipación y costo destruido, ventana del sábado, arena instanciada (ningún bloque del mundo cambia), premio de región en el mundo de recursos (+10 % esencias 7 días). Hecho cuando: hay tests de la ventana y de la declaración. Aplicar: reiniciar Survival.
  Hecho: `SiegeRules` + `SiegeRulesTest` (2 tests: ventana "SABADO 19:00-21:00", primera ventana con 48 h de anticipación, motivos para no declarar, ganador). `SiegeStore` + `SiegeStoreTest` (BD: declarar cobra de la tesorería de la nación, no repite guerra pendiente, empezar y terminar una sola vez, premio vigente) y `V12__asedios.sql`. `Sieges`: `/nacion guerra [declarar <nación>|unirse|salir]`, aviso 10 min antes, arena de 61×61 construida en el mundo vacío `asedio` (una por guerra, separadas), captura del núcleo como el KOTH (el atacante gana si lo mantiene 300 s; si no, el defensor), morir no cuesta nada (se reaparece en la base), al terminar todos vuelven a donde estaban. Premio: +10 % de probabilidad de esencias en el mundo de recursos para la nación ganadora 7 días (`Items.roll`, respetando el tope). Config v25 (`naciones.nuevas.asedio`).
  Supuesto: la "región del mundo de recursos" es todo el mundo de recursos (no hay regiones). Solo pelean naciones nuevas. Si el servidor estuvo apagado toda la guerra, gana el defensor.
  Falta: probarlo en vivo con 2 naciones.
- [x] **T5.6 Temporada, Pase (60 niveles) y podio**
  Dep: T4.4, T4.6. Ref: `temporada`. Pase con XP desde las fuentes de la referencia (misiones, mazmorras, Pesadilla, jefe, KOTH, voto), pista gratis y premium (solo cosméticos), cierre de temporada que reinicia rankings, Pase y prestigio de temporada sin tocar mundo, ciudades, dinero ni herramientas; podio del top 3. Tablas `seasons` y `season_progress` de V1. Hecho cuando: hay tests de XP por nivel y del cierre. Aplicar: reiniciar Survival.
  Hecho: `PassRules` + `PassRulesTest` (2 tests: nivel por XP con tope de 60, XP al siguiente, premio gratis por nivel, niveles reclamados como bits y una sola vez). `PassStore` + `PassStoreTest` (BD: temporada por nombre, XP acumulada, reclamar una sola vez, top, temporada nueva desde cero) sobre `seasons` y `season_progress` de V1. `BattlePass`: XP desde misiones, todas las misiones, mazmorra Normal/Pesadilla, jefe del mundo, KOTH, Grietas, Encargos de Gremio, votos, mentoría y /gracias (`temporada.pase.fuentes-xp`), se guarda cada minuto; `/pase` menú dual con nivel y "Reclamar premios" (polvo cada nivel, llave común cada 5, título cada 10). Cierre al pasar `temporada.fin` (una sola vez): título de podio a los 3 con más XP y `prestige_season` de las ciudades a 0. La temporada vieja de puntos y su premio a los 3 primeros siguen como estaban. Config v26 (`temporada.pase`).
  Supuesto: la "misión semanal" no existe todavía; en su lugar cuenta "todas las misiones del día". La pista premium (solo cosméticos) se activa con la tienda (T6.1) y sus premios llegan con T6.2.
  Falta: probarlo en vivo.
- [x] **T5.7 Gaceta Botánica (libro + Discord) e integración con BlueMap**
  Dep: T5.6. Gaceta semanal generada de la base de datos (récords, ciudad destacada, Pesadilla, KOTH) como libro en el juego y, si hay webhook configurado, en Discord. Marcadores de ciudades y Grietas en BlueMap solo si el plugin está instalado (por reflexión, sin dependencia nueva). Hecho cuando: hay test del armado de la Gaceta. Aplicar: reiniciar Survival.
  Hecho: `GazetteRules` + `GazetteRulesTest` (secciones a páginas de libro sin pasar el límite, texto para Discord con tope de caracteres). `GazetteStore` + `GazetteStoreTest` (BD: arma la semana con récords de Pesadilla, ciudad destacada por prestigio, capturas de KOTH, encargos de Gremio y Guerras de Asedio; guarda y lee la última) y `V13__gaceta.sql`. `Gazette`: cada lunes después de `calendario.hora` arma la de la semana anterior una sola vez (`server_jobs`), añade los proyectos de la Aldea, avisa en el chat y la manda a Discord si `gaceta.discord-webhook` tiene URL; `/gaceta` la abre como libro (Java) o texto (Bedrock); `/ns gaceta` la rehace a mano. `BlueMapBridge`: si BlueMap está instalado, marcadores de ciudades nuevas y Grietas activas cada 5 min, por reflexión con la API de su wiki; si la API no cuadra, avisa una vez y se apaga.
  Supuesto: la Gaceta cubre la semana anterior al lunes (lunes a domingo). Los marcadores de BlueMap no se probaron (BlueMap no está instalado aquí).
  Falta: probarlo en vivo (con `/ns gaceta`) y, si se instala BlueMap, ver los marcadores.
- [x] **T5.8 Jefes vanilla remezclados (eventos) y raid de temporada**
  Dep: T4.5. GDD "Jefes vanilla remezclados". Wither de Raíces (mensual) y Guardián Profundo (instancia), con avisos telegrafiados; el Dragón Marchito queda para el reinicio del End. Solo en eventos programados. Hecho cuando: hay test de la programación del evento. Aplicar: reiniciar Survival.
  Hecho: `RemixRules` + `RemixRulesTest` (2 tests: próxima fecha y ventana en curso con "primer sábado", "último sábado" y "todos los domingos", aviso previo, vida a la que cae cada cabeza). `RemixBosses` (`/desafio [unirse|salir]`): Wither de Raíces el primer sábado del mes, aviso 30 min antes (una sola vez por fecha con `server_jobs`), arena redonda con cúpula de barrera en el mundo vacío `jefes-evento` (no se pierde el inventario), mínimo de personas distintas, vida según jugadores, 30 min para vencerlo, título "Podador del Wither" a quien le hizo daño. `Bosses`: jefes con `cabezas` (cada tramo de vida es una cabeza; al caer, 5 s protegido y raíces), habilidades nuevas avisadas `raices` (marca el suelo; quien no se mueva queda atrapado) y `pulso-sculk`, el Warden no se entierra, los jefes y sus calaveras no rompen bloques, el Wither usa la barra del plugin. Guardián Profundo: mazmorra `ciudad-antigua` (Warden, sin oleadas) que solo abre los domingos 17:00–20:00 y solo en Normal; `premio.titulo` nuevo en mazmorras ("Eco de lo Profundo"). `/ns desafio wither|guardian` para probar. Config v27.
  Supuesto: "cada cabeza se derrota por separado" = la vida va en 3 tramos, uno por cabeza (el Wither vanilla es una sola entidad). El botín cosmético por ahora es un título; los cosméticos llegan con T6.2. La raid de temporada (Corazón de la Marchitez, 10–20 jugadores, 4 partes rompibles) no entra aquí: la tarea solo pide los dos jefes; queda en Ideas.
  Falta: probarlo en vivo (`/ns desafio wither` y `/ns desafio guardian`).
- [ ] **T5.9 PRUEBA-EN-VIVO comunidad** `PARAR`

## Fase 6 · Tienda

- [x] **T6.1 Tienda propia con Stripe y Clip (antes: webhook Tebex) y entrega idempotente**
  Ref: `monetizacion.rangos`. Entrega por id de transacción (una sola vez aunque llegue repetida), rangos BROTE/FLOR/ROBLE con LuckPerms si está (por comandos de consola, sin dependencia nueva). Sin ventajas de dinero ni accesorios. Hecho cuando: hay test de idempotencia. Aplicar: reiniciar Survival. Necesita las claves de Moises (no se inventan).
  Cambio (Moises, 2026-12-11): sin Tebex por sus comisiones; tienda propia cobrando con Clip y Stripe.
  Hecho: `StoreRules` + `StoreRulesTest` (2 tests: estados de Stripe y Clip, OXXO pendiente, monto distinto no se entrega, aviso mensual). `StoreStore` + `StoreStoreTest` (BD: la misma compra se entrega una sola vez, una vencida no se entrega, gasto del mes) y `V14__tienda.sql` (estado EXPIRADO). `Store` (`/apoyar`, alias `/donar`): menú dual de paquetes, elige Stripe o Clip, crea el cobro (Stripe Checkout Session; Clip `POST /v2/checkout`) y da el enlace; cada 30 s pregunta por los pendientes (sin abrir puertos) y entrega en la misma transacción que marca ENTREGADO (booster a la cola, cosmético); los `comandos` de consola van después. Página estática `tools/tienda/index.html` (cómo comprar, paquetes, reglas, preguntas). Viene apagada (`tienda.activado: false`).
  Supuesto: la API de Clip se tomó de su documentación pública y del plugin oficial de WooCommerce (base `https://api.payclip.com`, Basic con clave:secreto, estado `CHECKOUT_COMPLETED`); no se probó sin claves. Los rangos no vienen como paquete: se agregan con `comandos` cuando existan los grupos en LuckPerms. Desde Bedrock el enlace sale como texto para copiarlo.
  Falta: poner las claves (de prueba primero) y probar una compra de cada uno (T6.4). La pista premium del Pase espera a que tenga premios.
- [x] **T6.2 Cosméticos (skins `item_model`, sombreros, mascotas, gestos) y boosters en cola**
  Dep: T6.1, T4.7. Ref: `monetizacion.boosters`. Tabla `cosmetics_owned` de V1. Boosters en cola (no se apilan), tope diario de esencia. Hecho cuando: hay tests de la cola de boosters. Aplicar: reiniciar Survival.
  Hecho: `BoosterRules` + `BoosterRulesTest` (2 tests: uno por tipo a la vez, el siguiente al terminar, posición en la cola, multiplicador solo activo, tope de horas de esencia por día). `BoosterStore` + `BoosterStoreTest` (BD: cola con FOR UPDATE, gracias una vez y nunca al propio, puntos). `Boosters` (`/booster`): globales (XP de habilidades en `Progress.addXp`; esencia dentro del tope de `EssenceRules.stack`), aviso al empezar, `/ns booster <jugador> <tipo> [min]`. `CosmeticStore` + `CosmeticStoreTest` y `Cosmetics` (`/cosmeticos`, menú dual): sombreros (bloque en la cabeza solo con el casco vacío; no se mueve, no cae, no se guarda al salir), estelas (partículas al caminar) y aspectos de herramienta (`item_model`, la herramienta no cambia); `/ns cosmetico <jugador> <id>`.
  Supuesto: mascotas y gestos necesitan modelos y animaciones (BetterModel) y quedan para cuando existan. Los aspectos de ejemplo usan modelos vanilla de cobre; con el pack Marchitez se cambian por modelos propios. Los cosméticos "de juego" por ahora se dan a mano en eventos.
  Falta: probarlo en vivo.
- [x] **T6.3 Puntos de Gratitud y aviso de gasto responsable**
  Dep: T6.1. Ref: `monetizacion.boosters.gracias`, `limite_gasto_mensual_aviso`. Hecho cuando: hay test del aviso mensual. Aplicar: reiniciar Survival.
  Hecho: `/booster gracias` agradece los boosters activos (una vez cada uno): quien agradece gana XP del Pase (fuente `gracias`) y el comprador Puntos de Gratitud (`gratitude_points`, V14); `/booster canjear` los cambia por títulos (`boosters.gracias.titulos`), puntos y título en la misma transacción. Aviso de gasto responsable al crear un cobro si el mes llega a `tienda.aviso-gasto-mensual` ($1,800 MXN ≈ 100 USD); solo avisa. Test del aviso en `StoreRulesTest`.
  Supuesto: el polvo estelar para quien agradece está en 0 en la referencia, así que no se da.
- [ ] **T6.4 PRUEBA-EN-VIVO tienda en modo sandbox** `PARAR`

## Fase 7 · Ideas elegidas (Moises, 2026-12-11)

- [x] **T7.1 Jefes del Mundo: 3 fases y mecánicas propias; rotación guardada**
  GDD "Jefes del Mundo" y tabla de criaturas. Hecho cuando: hay test de la fase según la vida. Aplicar: reiniciar Survival.
  Hecho: `BossRules.phase` + test (la vida se parte en fases y nunca se vuelve atrás). `Bosses`: `jefes.<id>.fases` (habilidades por fase), aviso de cambio de fase con título; mecánicas nuevas avisadas y sin tocar bloques: `muro-espinas` (anillo de 6 s), `zanganos` (abejas enojadas), `charcos-miel`, `golpe-sismico` (saltar lo esquiva), `rocas`, `lluvia-tridentes` (no se pueden recoger) y `marea`. La rotación se guarda en `server_jobs` ("jefe-rotacion"). Config v28.
  Supuesto: "sube el agua" es la marea (lentitud y arrastre) sin agua real, para no cambiar el mundo de recursos. Los mobs base siguen siendo los del config (no los del GDD).
  Falta: probarlo en vivo (`/ns jefe mundo`).
- [x] **T7.2 Observatorio: noches de lluvia de estrellas**
  GDD "Proyectos de la Aldea" (el Observatorio desbloquea las noches de lluvia de estrellas). Hecho cuando: hay test de la recompensa por mirar el cielo. Aplicar: reiniciar Survival.
  Hecho: `StargazeRules` + test (mirar arriba sin techo, polvo cada 3 revisiones con tope por evento). Evento nuevo tipo `estrellas` ("Lluvia de estrellas", 30 min, solo calendario, requiere el Observatorio construido): estrellas fugaces sobre quien está al aire libre en el mundo normal y polvo estelar a quien mira el cielo. El calendario la lanza los viernes a las 20:00 (si el viernes no tenía otro evento). Config v29.
  Supuesto: la "noche" es la del calendario (20:00 hora real), no la del juego, para que no dependa de la hora del mundo.
  Falta: probarlo en vivo (`/ns evento lluvia-de-estrellas` con el Observatorio terminado).
- [x] **T7.3 Coliseo: duelos clasificatorios con ranking (ELO)**
  - `/duelo clasificatorio <jugador>` cuando la Aldea termina el Coliseo (función `duelos-clasificatorios`). Sin apuesta ni
    escrow; el resto igual que un duelo normal (nadie pierde equipo, límite por pareja al día, misma IP bloqueada).
  - Si el Coliseo tiene `construccion`, los dos deben estar a menos de `duelos.clasificatorio.radio-coliseo` bloques.
  - ELO por temporada (`temporada.nombre`) en `duel_ratings` (V15): liga Mixta siempre y liga Bedrock si los dos son
    Bedrock. `DuelRules.elo` + `RatingStore` con pruebas. `/duelo ranking [bedrock]`.
  - Títulos `coliseo:<id>` al llegar a cierta puntuación (`duelos.clasificatorio.titulos`). Config v30.
- [x] **T7.4 Títulos en el chat e Índice Botánico en la Gaceta** (elegido por Moises, 2026-12-12)
  Hecho: `/titulo` (menú dual, 5 por página + "Sin título" + "Más títulos"; `/titulo quitar`) guarda el título en el PDC
  del jugador (`networksurvival:chat-title`). NetworkCore Paper lo manda al proxy detrás de cada mensaje; NetworkCore
  Velocity lo pone antes del nombre (o donde esté `<title>` en el formato), solo con colores y estilos, y lo recuerda
  para /g, /l y /sc mientras siga en ese servidor. Compatible en los dos sentidos: un Velocity viejo ignora el título y
  un Paper viejo no lo manda. `TitleRules` + test. Gaceta: sección "Índice Botánico" (dinero en circulación, cambio de
  la semana y factor de premios) con test. Config v31.
  Aplicar: reiniciar Survival y, cuando convenga, Velocity (hasta entonces el chat sigue igual, sin título).
  Supuesto: el título solo sale al escribir desde Survival (el Lobby no tiene títulos).
  Falta: probarlo en vivo.

- [x] **T7.5 Raid de temporada "Corazón de la Marchitez"** (elegido por Moises, 2026-12-12)
  GDD › Jefes y PvE (raid de 60–90 min, 10–20 jugadores, desde la semana 10). Hecho cuando: hay test del desbloqueo y del premio.
  Hecho: `RaidRules` + test (semana de la temporada, desbloqueo, próxima fecha, cupo, premio por daño). `Raid` (`/raid`,
  `/raid unirse|salir`, `/ns raid` para probar): se abre cada semana en su ventana desde la semana 10 hasta el fin de la
  temporada (una vez por fecha con `server_jobs`), arena con cúpula y un árbol colosal de bloques en el mundo de jefes de
  evento (x=200, lejos del Wither). Las 4 partes (Raíz Este, Raíz Oeste, Corona Marchita, Corazón) se rompen en orden;
  cada una es un jefe de `jefes.raid-*` quieto (sin IA), escalado y con modelo si se configura, con sus habilidades
  avisadas, y cada una es una fase con título. Vida +10 % por persona. Sin perder inventario. Si se acaba el tiempo o
  todos se van 1 minuto, se pierde. Premio a quien hizo ≥ 2 % del daño: dinero de una bolsa según su daño, título
  `raid:<temporada>`, el sombrero cosmético "Corona Marchita", XP del Pase (`raid`) y puntos de temporada. Config v32.
  Supuesto: "multi-hitbox" = 4 entidades separadas, una por fase (sin modelos todavía se ven como mobs vanilla grandes).
  Supuesto: la estatua en el podio queda pendiente (necesita un esquema o modelo).
  Falta: probarlo en vivo (`/ns raid` con 2 o 3 personas).

- [x] **T7.6 Arreglos chicos: martillo 2x3 y revisión de YAML en el CI** (elegido por Moises, 2026-12-12)
  Hecho: el martillo pica 3 de ancho y 2 de alto (`herramientas.martillo.ancho`/`alto`; en el suelo, hacia donde mira el
  jugador) y la Fortuna solo cuenta en el bloque picado: el resto del área suelta lo mismo que sin Fortuna
  (`fortuna-en-area: false`, se cambia en `BlockDropItemEvent`). La pala sigue 3x3. `ToolRules.areaOffsets` + test.
  Textos que decían "martillo 3x3" actualizados (config v33, solo si no se habían editado).
  CI: `tools/ci/check_yaml.py` revisa todos los `config.yml` y `plugin.yml` de los plugins (que se lean, sin claves
  repetidas, plugin.yml con name/version/main) antes de compilar.
  Supuesto: "2x3" = 3 de ancho × 2 de alto (un túnel por el que se camina). Los martillos ya hechos conservan su texto
  viejo en la descripción del objeto.
  Falta: probarlo en vivo.

- [x] **T7.7 Reliquias y Runas** (elegido por Moises, 2026-12-12)
  GDD › Reliquias y Runas. Hecho cuando: hay test del máximo de runas y de la probabilidad.
  Hecho: `RelicRules` + test. `Relics` (`/reliquias` menú dual, `/ns reliquia <jugador> <runa>`): pieza vanilla con la
  runa en el PDC (`relic-rune`). 6 runas de utilidad, nunca daño: raices (botas, los monstruos no te empujan),
  luciernaga (casco, brillas 5 s), eco (arco, marca 3 s), savia (peto, curar al matar), pluma (pantalones, mitad de
  daño por caída) y guia (espada, marca a los monstruos cercanos). Cuentan 2 a la vez y se apagan con marca de combate.
  Caen en la Pesadilla (8 % + 3 % por nivel), de jefes fuera de mazmorras (12 %, con ≥ 5 % del daño) y en la raid
  (100 %). Si no cabe, al buzón. Config v34.
  Supuesto: "desactivadas en PvP" = apagadas mientras hay marca de combate, y sus efectos solo saltan contra monstruos.
  Falta: probarlo en vivo.

- [x] **T7.8 Bienvenida de regreso y Pase sin presión** (elegido por Moises, 2026-12-12)
  GDD › Volver es fácil. Hecho cuando: hay test del regreso, del progreso y de la XP del final.
  Hecho: `WelcomeRules` + test. `AntiAlt` guarda la última vez que se vio al jugador antes de conectarse. `WelcomeBack`
  (`/regreso` menú dual): tras 14 días fuera, resumen (ciudad y su nivel o problema, parcelas protegidas o con pagos
  pendientes, dinero, buzón, temporada y Proyectos de la Aldea) y 3 misiones de regreso por 7 días que cuentan con las
  fuentes de XP del Pase (diarias, Grieta, mazmorra); al terminar, dinero, llaves y polvo. Progreso en el PDC. El Pase da
  XP ×2 en los últimos 7 días de la temporada. Config v35.
  Supuesto: la "Protección del ausente" (60 días) ya la cumplen las parcelas y reclamos actuales; no se tocó.
  Falta: probarlo en vivo.

- [x] **T7.9 Misiones de vocación** (elegido por Moises, 2026-12-12)
  GDD › Vocaciones ("misiones propias"). Hecho cuando: hay test de la misión del día.
  Hecho: `VocationRules.dailyPick` y el estado guardado + test. `Fun`: cada vocación tiene su lista en
  `misiones.vocacion.<vocación>` (mismo formato que las normales; tipo nuevo `excavar` = minar). Una al día, siempre la
  misma ese día, aparte de las 3 normales; sale en /misiones (cofre en Java, formulario en Bedrock). Al completarla: su
  dinero, 2 de Polvo Estelar, XP del Pase (`mision-vocacion`) y puntos de temporada. Progreso en el PDC del jugador
  (cambiar de vocación cambia la misión). Config v36.
  Falta: probarlo en vivo.

- [x] **T7.10 Kit de Anfitrión** (elegido por Moises, 2026-12-12)
  GDD › Herramientas sociales. Hecho cuando: hay test de quién puede organizar y de que el premio sale una sola vez.
  Hecho: `HostRules` + test, `HostStore` + test con BD y `V16__anfitrion.sql`. `Hosts` (`/anfitrion` menú dual con los
  eventos abiertos; `crear <premio> <minutos> <nombre>`, `premiar <jugador>`, `cancelar`, `ir <id>`): reputación 10+,
  zona de 20 bloques alrededor del anfitrión (nadie más rompe ni pone bloques, sin PvP), anuncio con botón para ir, premio
  de su dinero en garantía (con ledger). Cada cierre es un UPDATE condicionado a ABIERTO: premiar, cancelar o vencer
  pagan una sola vez, también tras un reinicio. No se puede premiar a una cuenta propia ni a alguien fuera de la zona.
  Config v37.
  Supuesto: la zona protegida es un cuadrado de toda la altura; GriefPrevention y las ciudades siguen protegiendo encima.
  Falta: probarlo en vivo.

## Fase 8 · Staff y lo básico del servidor (Moises, 2026-12-12)

- [x] **T8.1 Modo staff en el Survival**
  Hecho cuando: hay test del guardado del inventario y de a quién se puede congelar, y test con BD del registro.
  Hecho: `StaffRules` + test (inventario en bytes ida y vuelta, datos dañados rechazados, movimiento congelado, objetivos),
  `StaffStore` + test con BD y `V17__registro_staff.sql`. `StaffMode` (`/staff`, alias modostaff y sm; permiso
  `networksurvival.staff`): al entrar guarda inventario, modo de juego y lugar en el PDC del jugador (mismo archivo que el
  inventario: un cierre del servidor no lo pierde; al volver a entrar se devuelve solo) y da herramientas: ir a un
  jugador, inspeccionar, congelar, jugador al azar, registro, invisible y salir. Clic derecho a un jugador o al aire (lista
  de jugadores en cofre o formulario, sirve en Bedrock). Inspeccionar = foto de solo lectura (cofre en Java, lista en
  Bedrock); cofre de ender con `networksurvival.staff.ender`. En el modo no rompe, no pone, no recoge, no tira, no pega,
  no recibe daño, los mobs no lo siguen y no usa comandos de economía (`modo-staff.comandos-bloqueados`). Congelar:
  no se mueve ni usa comandos (salvo `congelado.comandos-permitidos`), no recibe ni hace daño, sigue congelado si sale y
  vuelve, y salir congelado avisa al staff. Todo queda en `staff_actions` (`/staff registro [jugador]`) y en la consola.
  Al salir del servidor o al apagar se devuelve el inventario. Config v38.
  Supuesto: ban, mute, kick, reportes y staffchat ya están en NetworkCore (Velocity) y no se duplicaron. La invisibilidad
  es la del servidor Survival (el jugador no lo ve en el mundo ni en la lista del servidor); la lista de TAB de la
  network puede seguir mostrando el nombre. No hay modo creativo en el modo staff (se podrían sacar objetos).
  Falta: probarlo en vivo (entrar, inspeccionar a alguien, congelar, salir y apagar el servidor estando en el modo).

- [x] **T8.2 Lo que le faltaba al servidor para el staff**
  Revisión: el servidor ya tiene moderación (NetworkCore), anticheat (Grim), registro de bloques (CoreProtect), terrenos
  (GriefPrevention), copias de seguridad, mantenimiento, reportes y anti-xray. Faltaba:
  Hecho: `ranks.txt` da a HELPER el modo staff, CoreProtect para inspeccionar y buscar (`coreprotect.inspect`, `lookup`,
  `teleport`, `help`) y los avisos de Grim (`grim.alerts`); a MODERATOR el cofre de ender y `coreprotect.rollback` y
  `restore`. Chunky en los plugins del Survival (`network.config.json`) para pregenerar el mundo y que no dé lag al explorar.
  Aplicar: `setup.ps1` (baja Chunky si tiene versión para la versión de Minecraft; si no, avisa y sigue), reiniciar
  Velocity y `networkcore setupranks`.
  Supuesto: los permisos de Chunky solo los tiene OWNER (`*`). Los nombres de permisos de CoreProtect y Grim son los de su
  documentación (docs.coreprotect.net, guía de Grim).
  Falta: probarlo en vivo (que un HELPER use `/co i` y vea avisos de Grim) y pregenerar: `/chunky radius 5000` y
  `/chunky start` en el Survival.

- [x] **T8.3 Menos ruido al entrar y una sola estética** (Moises, 2026-12-12)
  Hecho: (1) Un solo bloque de avisos al entrar: `JoinDigest` en el Survival y en el Lobby; la recompensa diaria, las
  misiones, la Navidad y el estado de la ciudad ya no salen sueltos sino juntos ("❀ Botanic · Para hoy:" y una viñeta
  por aviso, `entrada.espera-segundos`); sin avisos no sale nada. (2) Survival: el saludo trae el botón `/menu` (se quitó el
  aviso aparte). (3) Proxy: sin banner de 4 líneas (`welcome` vacío; el "llegó al jardín" se queda porque a Moises le gusta) y
  los consejos del chat salen cada 15 min con el prefijo de la marca (antes `[☀]` cada 5). Un `config.json` ya creado se
  actualiza una sola vez (`styleVersion: 1`, copia `config.json.bak-estilo`) y solo donde sigue el texto de fábrica.
  (4) EssentialsX (plantilla v5): sin mensaje del día (venía en inglés), sin aviso de vuelo ni de correo al entrar.
  (5) Estética: una paleta para todo (verde `#4A8B5C`, cielo `#7EB8D4`, crema `#F5F0E6`, dorado `#F4C430`, salvia
  `#9CB89A`) aplicada al leer cualquier texto en el Survival (`Botanic`), el Lobby y el proxy (`Palette`), y un solo
  prefijo `[❀ Botanic]` (el Survival decía `[❀ Survival]`). Config del Survival v39.
  (6) Plugins de terceros, con los archivos reales de la PC: EssentialsX con los colores de la marca (`message-colors`);
  GriefPrevention con sus 234 mensajes en español (`templates/survival/griefprevention-messages.yml`, generado por
  `tools/estilo/gp_mensajes.py`; `setup.ps1` lo copia una vez con copia del anterior); Grim con el prefijo `[❀ Grim]`.
  Supuesto: GriefPrevention pone el color de cada tipo de mensaje (error, aviso, éxito) y no admite los colores de la
  marca; solo es texto. No se tocaron CoreProtect (solo staff, su color viene fijo del plugin), QuickShop (sus archivos
  de mensajes están vacíos: se pueden llenar cuando se vea qué textos salen), WorldEdit y LuckPerms (solo staff).
  (7) A pedido de Moises, también CoreProtect (language.yml en español, `templates/survival/coreprotect-language.yml`),
  QuickShop-Hikari y EssentialsX: `setup.ps1` saca de sus propios jars los textos en español (`lang/es-ES/messages.yml` y
  `messages_es.properties`), cambia los colores fijos por los de la marca y los deja como override
  (`QuickShop-Hikari\overrides\es_es\messages.yml`, `Essentials\messages\messages_es.properties`), una sola vez y solo si
  no hay uno tuyo. WorldEdit y LuckPerms ya salen en español según el idioma del cliente y solo los ve el staff: no se tocaron.
  Supuesto: el override de QuickShop usa las mismas claves que su archivo del jar (lo dice su documentación: se puede copiar
  entero); `/quickshop reload` o reiniciar el Survival para verlo.
  Falta: probarlo en vivo con el bot (qué sale al entrar y en una tienda).
  (8) Segunda pasada tras probar con el bot: EssentialsX pone `[❀ Botanic]` delante de sus mensajes de respuesta
  (`setup.ps1` regenera `messages_es.properties` con el prefijo; no toca listas, formatos ni descripciones); `/list` muestra
  "Jugadores" y no "DEFAULT" (plantilla de Essentials v6); QuickShop en `es_es` para todos (`game-language` y
  `enabled-languages` en su config.yml); el proxy cambia "Botánica" por "Botanic" en sus mensajes (styleVersion 3).
  **Escudo de comandos** (NetworkCore-Paper, `CommandShield`): los jugadores no ven ni usan `/?`, `/help`, `/plugins`, `/version`,
  `/lp`, `/we`, `/papi`... ni ningún comando con espacio de nombres (`/minecraft:help`); ni al escribirlos ni en las sugerencias.
  El staff (`networksurvival.staff`), el permiso `networkcore.commandshield.bypass` y los OP los conservan; la lista y el aviso
  están en `plugins/NetworkCore/config.yml` (`command-shield`). Sin resolver: el prefijo "CoreProtect - " es fijo del plugin
  y los mensajes de GriefPrevention no llevan prefijo (GP no admite los colores de la marca).

- [x] **T8.4 Economía v40: el dinero cuesta trabajo** (Moises, 2026-12-12)
  Hecho: esquema en `docs/survival/economia.md`. Menos dinero regalado (diario, misiones ×0.6, logros, tutorial, votos,
  fuente, cajas, interés y saldo inicial a la mitad; tope del Comerciante $6,000/día) y precios más altos (Mercado a 5 ×
  lo que paga, viajes ×2, herramientas ×3, mejoras y accesorios ×2.5, reparación, taberna, mazmorras y lotería ×2,
  fundar clan y ciudad ×3, comisiones de subasta 8 % y contrato 3 %). `version-economia` 40 copia esos valores (lista
  `ECONOMIA_V40`) con copia `config.yml.bak-economia-v40`. Banco: depositar y retirar se anotan como `TRANSFER`, no como
  grifo y sumidero. Essentials: "Error:" ya no se antepone (el mensaje de dentro trae el prefijo).
  v41 (Moises: "las herramientas son muy baratas"): herramientas $12,000–25,000 y mejoras $7,500–50,000.
  Supuesto: monstruos, jefes y premios de temporada no se tocan (son trabajo o retos de grupo). Falta: probarlo en vivo.

- [x] **T8.5 Texturas de Grok y luz dinámica** (Moises, 2026-12-12)
  Hecho: `tools/resourcepack/texturas/` (25 PNG de 16x16 de Grok; `items.py` las usa en vez de dibujarlas) y
  `tools/resourcepack/extra/` (pasto, hojas, sol, luna y nubes, tal cual). El proxy de la PC baja el paquete de esta
  rama. Luz dinámica (`DynamicLights`, config `luz-dinamica`, `/ns reload luz`, version-economia 42): quien lleva una
  antorcha, linterna, etc. en la mano manda un bloque LIGHT falso a los jugadores cercanos; solo en aire.
  Falta: verlo con un cliente Java real (el bot no carga paquetes ni ve la luz) y en Bedrock.

- [x] **T8.6 Siempre encendido y reinicio sin sacar a nadie** (Moises, 2026-12-13)
  Hecho: proxy `ServerFallback`: si el Survival o SkyWars se apaga o se cae, los jugadores pasan al lobby con aviso
  (`server-restart-to-lobby`); un ban o kick del staff sigue sacándolos. Panel: vuelve a encender solo lo que se cae
  (hasta 3 veces en 10 min), botón "Reiniciar Survival (jugadores al lobby)" y "Encender al prender la PC" (acceso
  directo en Inicio que abre `panel.bat --auto`; sin admin). Para entrar desde Internet: Moises abre 25565/TCP y
  19132/UDP en el router y corre `firewall.bat` como admin. Supuesto: si Totalplay usa CGNAT, hará falta un túnel.
- [x] **T8.7 Panel tipo hosting, sin ventanas y con cuentas** (Moises, 2026-12-13)
  Hecho: el panel corre oculto (`scripts/panel-oculto.vbs`; `abrir-panel.vbs` / acceso "Panel Botanic" lo abre con la
  sesión del dueño) y enciende también el túnel playit (`runtime/playit/playitd.cmd`) con `windowsHide`; cierra árboles
  con `taskkill /T`. Cuentas con scrypt y roles dueño/admin/moderador/observador (`tools/panel/lib/auth.js`), cookie
  HttpOnly + cabecera CSRF, registro de actividad, CPU/RAM por proceso (`lib/metrics.js`), jugadores por ping
  (`lib/slp.js`), archivos de `runtime/` con copia al guardar y secretos ocultos (`lib/files.js`), tareas programadas
  (`lib/scheduler.js`), copias. Datos en `runtime/panel/`. Acceso remoto (Moises eligió Tailscale): apagado por defecto; activado escucha además en la IP 100.x de Tailscale, nunca en 0.0.0.0.
- [x] **T8.8 Anti-xray fuerte y mazmorras protegidas y más difíciles** (Moises, 2026-12-13)
  Hecho: `AntiXray` en modo 3 con `air` (menas falsas también en cuevas; sube el modo 1 que escribíamos antes, respeta lo
  hecho a mano; copia `paper-world.yml.bak-antixray`). `XrayWatch` + `XrayRules`: aviso al staff si hay muchas vetas
  con poca piedra (`anti-xray.alertas`, `ns reload xray`). `DungeonGuard`: cubos, fuego, pistones, líquidos, endermen,
  camas/anclas, cofres/puertas/botones, marcos/cuadros/soportes, hojas, hielo y PvP. `DungeonPowerRules`: vida y daño
  por oleada, armadura, élites (más tiradas de botín), jefes más duros, nota S/A/B/C que multiplica el premio y tabla de
  botín por mazmorra (`mazmorras.dificultad`, `mazmorras.notas`, `lista.<id>.botin`). Migración v44.
- [x] **T8.9 Vendedores con modelos 3D (BetterModel)** (Moises eligió BetterModel, 2026-12-13)
  Hecho: `tools/modelos/build_vendedores.py` genera `vendedor-<id>.bbmodel` (aldeano botánico con ropa y objeto del
  oficio, animación idle); `setup.ps1` los copia a `plugins/BetterModel/models`. `aldeanos-plaza.lista.<id>.modelo`
  y `Npcs` lo pone con `Models.attach` (sin plugin o sin modelo: aldeano vanilla, igual que en Bedrock). BetterModel
  añadido al Survival en `network.config.json`. Supuesto: el pack que genera BetterModel se junta con botanica-pack.
  Después: nombre (TextDisplay montado) sobre cada vendedor, modelo del Comerciante del Mercado, hologramas del pueblo
  que solo se ven de cerca (v45, v46). BetterModel guarda el "-" de los nombres como "2d" (`Models.similarKey`).
- [x] **T8.10 Combate, tumbas, sonidos y guardianes** (pedido de Moises, 2026-12-14)
  Hecho: `CombatTag` bloquea perlas, fruta coral y élitra en combate (`combate.bloquear-*`) y avisa a `Graves`.
  `Graves`: tumba (cabeza del jugador + PDC, sin I/O) con letrero; privada `tumbas.minutos-privada`, pública si fue PvP
  o desconexión en combate, se vacía al suelo a `minutos-expira`; protegida de explosiones, pistones y líquidos.
  `Npcs`: NPC siempre en silencio y con `sonido:` propio (clic y de vez en cuando), guardias con `modelo: guardian`
  (`tools/modelos/build_guardian.py`, animaciones idle y walk) que patrullan `patrulla:` bloques y nunca atacan a
  jugadores. Migración v47. Supuesto: mover cosas a la tumba no pasa por el ledger (igual que soltar al morir).
- [x] **T8.11 Dinero en efectivo** (pedido de Moises, 2026-12-15)
  Hecho: `Cash`: monedas ($1-$10, pepita de oro) y billetes ($20-$1,000, papel) con PDC `cash`, pila de 99 y textura
  (`tools/resourcepack/items.py`). Tarjeta (saldo de siempre) ↔ efectivo en un cajero: pueblo, junto al Banquero
  (`efectivo.npcs-cajero`) o cajeros del staff (`/efectivo cajero poner`, con letrero). Comisión fuera del pueblo,
  límite diario (PDC del jugador). `/efectivo dar` cara a cara con cambio automático, agachado + clic derecho da un
  billete, efectivo en el suelo muestra su valor, se destruye en lava/explosión/al desaparecer (`botanic_cash` cuenta
  emitido − depositado − destruido y entra en la masa del Índice). `Shop.withdraw` paga con efectivo si a la tarjeta
  no le alcanza. Ledger `EFECTIVO_*` = TRANSFER. Config migrada una vez con `efectivo.version-config` (no toca
  `version-economia`). Supuesto: el efectivo va a la tumba como cualquier objeto (en PvP la tumba es pública).

> Las pruebas en vivo de todas las fases siguen pendientes (ver "Estado y cómo retomar" arriba).

---

## Notas
(Claude Code anota aquí los supuestos y el estado del repo.)

### Estado del repo frente al plan (T0.1, 2026-12-11)

| Módulo del plan | Estado | Dónde está hoy |
| --- | --- | --- |
| core (Module, registro, reload por módulo) | Falta | Todo se crea en `NetworkSurvival.onEnable`; `/ns reload` recarga la config entera |
| db (HikariCP, AsyncDb, Flyway) | Parcial | `BotanicDb`: una conexión y un hilo propio, tablas `botanic_*` con `CREATE TABLE IF NOT EXISTS`; sin pool ni migraciones versionadas |
| economy | Parcial | `Shop` (Vault de EssentialsX, dinero en `double`, precios fijos), `Bank`, `Ledger` (`botanic_transactions`), `Auctions`, `Crates`. Sin centavos, tramos, precios dinámicos ni regulador |
| antialt | Falta | — |
| skills / talents | Parcial | `Progress`: habilidades, profesiones, logros, temporada. Sin niveles 1-50 con curva, sin talentos |
| essences / tools / accessories | Parcial | `Items` (esencias como objetos, accesorios con efectos), `Tools` (herramientas de área I-III con Mending en nivel III) |
| cities / nations | Parcial | `Cities` (ciudades, naciones, terrenos por chunk), `Clans`, `GpBridge` |
| content (grietas, mazmorras, jefes, KOTH) | Parcial | `Dungeons` (salas generadas, oleadas y jefe), `Bosses` (4 jefes, jefe del mundo). Faltan grietas, Pesadilla, afijos, KOTH |
| models | Falta | — |
| community | Parcial | Pueblo (`Village`, `VillageGuard`, `Npcs`, `NpcMenu`, `Plaza`, `SpawnRules`), `Fun` (diario, misiones, rankings), `Events`. Faltan proyectos de Aldea, gremios, contratos, mentoría, Gaceta |
| season | Parcial | En `Progress` (puntos y premios top 3). Falta el Pase |
| store | Falta | — |
| ui (Menu dual) | Parcial | Cada función tiene su menú de cofre y su `*Forms` de Bedrock, sin una clase común |

- Supuesto: se conserva el paquete `com.minecaftnetwork.survival` y las clases existentes; cada tarea las adapta en lugar de reescribirlas (regla del dueño: no reemplazar lo que funciona).
- Supuesto: la red corre en Windows (PowerShell, sin tmux ni bash), así que los scripts de T0.2 son `.ps1`.
- Supuesto: el trabajo se hace desde una sesión en la nube; los commits se suben solo a la rama de trabajo del PR (nunca a la rama principal ni a producción) para que la PC los instale.
- Supuesto: Java se compila con `release 25` (lo que ya usa el proyecto), no 21.

## Ideas
Reinicio diario automático del Survival a una hora fija (con aviso en el chat 5 y 1 minuto antes)
- Raid de temporada: modelos 3D de las 4 partes del Corazón y la estatua en el podio (T7.5 usa mobs vanilla grandes).

(Refactors o mejoras fuera de alcance; no se implementan sin tarea propia.)
- Publicar el Índice Botánico en el tablón de la Plaza (la Gaceta ya lo trae desde T7.4).
- Pasar NpcMenu, MainMenu y los menús de tienda/banco/subastas a la capa `Menu` para no tener dos versiones de cada uno. Revisado 2026-12-12: todos ya tienen su formulario de Bedrock (`ShopForms`, `AuctionForms`, `BankForms`, `CrateForms`, `FunForms`, `ItemForms`, `MenuForms`, `NpcForms`, `ToolForms`), así que solo sería ordenar el código; no se hace mientras funcionen (además `Menu` admite 7 botones y la tienda y las subastas usan páginas de 54 huecos).
- Convertir Shop, Fun, Events, Crates, Mine, etc. en `Module` completos (enable/disable propios) en vez de envolverlos con `Module.of`.
- El menú de fabricar accesorios pasado a la capa `Menu` (las misiones de vocación ya están, T7.9).
- Las 120 páginas de la Bitácora; páginas también en mazmorras, jefes y eventos.
- Extensión de Geyser para elegir pack completo/ligero en Bedrock por jugador.
- Migrar las ciudades viejas (terrenos de GriefPrevention, `botanic_cities`) al sistema nuevo de Piedra de Fundación, o dejarlas convivir. Decisión de Moises.
