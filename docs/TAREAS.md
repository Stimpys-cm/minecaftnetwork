# Backlog · Botanic Survival

Formato de cada tarea:
- **Dep**: tareas que deben estar hechas antes.
- **GDD**: sección a leer (`grep -n "^## Nombre" docs/GDD.md`). Si no hay, no leas el GDD.
- **Hecho cuando**: criterios de aceptación. Cumplir eso y nada más.
- **Aplicar**: qué reiniciar o recargar (ver la Matriz de reinicio en CLAUDE.md).
- `PARAR`: detente al terminar y espera al humano.
- `PRUEBA-EN-VIVO`: la única tarea donde se arranca el servidor para probar en Java, en Bedrock y sin pack.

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
- [ ] **T3.5 Niveles, mantenimiento escalonado y edificios municipales**
  Dep: T3.4. Ref: `ciudades.niveles|mantenimiento|edificios`. Hecho cuando: hay test de los escalones de impago 1→4. Aplicar: reiniciar Survival.
- [ ] **T3.6 Prestigio semanal y /ciudades (registro público)**
  Dep: T3.5. Hecho cuando: hay test del cálculo de prestigio. Aplicar: reiniciar Survival.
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
- [ ] **T4.3 Instancias de mazmorra + mazmorras Normales**
  Dep: T4.1, T1.8. Mundo vacío, pegado de esquemas con FAWE, oleadas, puzle y jefe. Hecho cuando: Cueva de las Raíces se completa de principio a fin. Aplicar: reiniciar Survival + `ns reload esquemas`.
- [ ] **T4.4 Pesadilla I–V, afijos semanales y ranking**
  Dep: T4.3. Ref: `mazmorras.pesadilla`. Penalización destruida con tope de $5,000. Hecho cuando: hay tests de la escala por nivel y de la rotación de afijos. Aplicar: reiniciar Survival.
- [x] **T4.5 Jefes del Mundo (4) con contribución por daño**
  Dep: T4.1. Ref: `jefe_mundo`. Telegrafiado con partículas y título. Hecho cuando: hay test del reparto top 3/≥3 %. Aplicar: reiniciar Survival + `mm reload` si usa MythicMobs.
  Hecho: `BossRules` + `BossRulesTest` (3 tests: escalones top 1 / top 2-3 / participante, mínimo 3 % también para el top, vida y rotación). `Bosses`: 4 jefes nuevos (guardian-espinas, reina-colmena, titan-musgo, ahogado-abisal) que rotan en orden, aviso 10 min antes, mínimo de personas distintas con `AntiAlt.samePerson`, vida +12 % por persona, premio por escalones desde `jefe-mundo.recompensas`, aviso con título y partículas 1.5 s antes de cada habilidad, los jefes no arden con el sol. `/ns jefe mundo` lo hace aparecer sin mínimo. Config v15.
  Supuesto: sin MythicMobs (monstruos vanilla, como los jefes de antes). El aviso de habilidades también vale para los jefes de mazmorra. En servidores ya instalados `minimo-jugadores` se queda en el valor del dueño (3); la rotación nueva solo entra si la lista era la de fábrica. La rotación vuelve al primero tras reiniciar. Quien está desconectado al morir el jefe se queda sin premio (como antes).
  Falta: probarlo en vivo (`/ns jefe mundo` con 2+ cuentas pegando).
- [ ] **T4.6 KOTH**
  Dep: T1.8, T3.6. Ref: `koth`. Accesorios de movimiento desactivados y 20 % a la tesorería de la ciudad. Hecho cuando: hay test de captura. Aplicar: reiniciar Survival.
- [x] **T4.7 Pack Marchitez y pipeline de modelos**
  Dep: T4.1. Pack Java aparte (≤ 6 MB, URL versionada + SHA-1), pack Bedrock en la carpeta de Geyser, formulario completo/ligero. Hecho cuando: `ns reload pack` cambia el hash sin reiniciar. Aplicar: `ns reload pack`.
  Hecho: `PackZip` + `PackZipTest` (4 tests: mismo contenido = mismo SHA-1 y nombre `marchitez-<sha1>.zip`, el viejo no se borra, la última carpeta gana, se saltan ocultos, rechaza sin pack.mcmeta o > máximo). `MarchitezPack`: `ns reload pack` arma el zip fuera del hilo principal y, si el hash cambió, se lo vuelve a ofrecer a los conectados (id fijo, distinto del pack de insignias del proxy); al entrar se ofrece. `/pack` (cofre en Java, formulario en Bedrock) para elegir con o sin pack de modelos (se guarda en el jugador). Enlace desde `url-base` o con el servidor HTTP opcional del plugin (solo sirve `marchitez-<hash>.zip`). Copia los `.mcpack` de `pack/bedrock` a la carpeta de Geyser sin reemplazar ninguno. Viene apagado (`pack-marchitez.activado: false`).
  Supuesto: "completo/ligero" en Java = con o sin pack de modelos. La carpeta del pack que genera BetterModel se añade a mano a `fuentes` (no la adiviné). Geyser carga los packs nuevos al reiniciarse.
  Falta: en Bedrock la elección completo/ligero por jugador necesita una extensión de Geyser (en el proxy); hoy el formulario de Bedrock solo explica. Probar en vivo: activar, `ns reload pack`, cambiar un archivo, `ns reload pack` otra vez y ver el hash nuevo en el log; hace falta un enlace (CDN o el puerto abierto en el router).
- [ ] **T4.8 PRUEBA-EN-VIVO PvE** (Java con pack, Bedrock con pack, sin pack). `PARAR`

## Fase 5 · Mundo vivo, naciones y temporada

- [ ] **T5.1 Proyectos de la Aldea (donación colectiva y construcción por fases)**
- [ ] **T5.2 Gremios de oficio y Encargos de Gremio**
- [ ] **T5.3 Eventos horarios y calendario semanal fijo**
- [ ] **T5.4 Naciones, tributo y Maravillas**
- [ ] **T5.5 Guerras de Asedio en arena instanciada**
- [ ] **T5.6 Temporada, Pase (60 niveles) y podio**
- [ ] **T5.7 Gaceta Botánica (libro + Discord) e integración con BlueMap**
- [ ] **T5.8 Jefes vanilla remezclados (eventos) y raid de temporada**
- [ ] **T5.9 PRUEBA-EN-VIVO comunidad** `PARAR`

## Fase 6 · Tienda

- [ ] **T6.1 Webhook Tebex idempotente y rangos**
- [ ] **T6.2 Cosméticos (skins `item_model`, sombreros, mascotas, gestos) y boosters en cola**
- [ ] **T6.3 Puntos de Gratitud y aviso de gasto responsable**
- [ ] **T6.4 PRUEBA-EN-VIVO tienda en modo sandbox** `PARAR`

> Las tareas de las fases 5 y 6 se detallan (dependencias, criterios, aplicar) al terminar la fase 4, con lo aprendido.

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

(Refactors o mejoras fuera de alcance; no se implementan sin tarea propia.)
- Martillo 2×3 y Fortuna solo en el bloque central (diseño de `docs/config.yml`); hoy es 3×3 con Fortuna en toda el área.
- Publicar el Índice Botánico en el tablón de la Plaza y en la Gaceta (T1.7 solo tiene `/indice`).
- Pasar NpcMenu, MainMenu y los menús de tienda/banco/subastas a la capa `Menu` para no tener dos versiones de cada uno.
- Convertir Shop, Fun, Events, Crates, Mine, etc. en `Module` completos (enable/disable propios) en vez de envolverlos con `Module.of`.
- Misiones propias de cada vocación (GDD › Vocaciones) y el menú de fabricar accesorios pasado a la capa `Menu`.
- Títulos (bestiario, bitácora) como prefijo elegible en el chat; las 120 páginas de la Bitácora; páginas también en mazmorras, jefes y eventos.
- Prueba en CI que lea plugin.yml y config.yml como YAML (un `:` sin comillas en una descripción rompió plugin.yml en T4.2 y el CI no lo vio; arreglado en T4.7).
- Jefes del Mundo: 3 fases por jefe y las mecánicas propias del GDD (muro de espinas, charcos de miel, golpe sísmico, subir el agua); guardar la rotación al reiniciar.
- Extensión de Geyser para elegir pack completo/ligero en Bedrock por jugador.
- Migrar las ciudades viejas (terrenos de GriefPrevention, `botanic_cities`) al sistema nuevo de Piedra de Fundación, o dejarlas convivir. Decisión de Moises.
