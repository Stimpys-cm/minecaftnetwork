# Botanic Survival · NetworkSurvival

Plugin propio (Java, compilado con `release 25`; Paper API 26.1.2) que implementa un servidor survival
**vanilla + RPG + comunidad**, Java y Bedrock (Geyser/Floodgate) detrás de Velocity 4.3.1.
Persistencia en MariaDB. Idioma del código: inglés. Idioma de mensajes, config y commits: español.

## Fuentes de verdad (leer SOLO la sección que necesite la tarea)

| Archivo | Para qué | Cómo leerlo |
|---|---|---|
| `docs/TAREAS.md` | Backlog ordenado. **Aquí empieza cada sesión.** | Completo (es corto) |
| `docs/GDD.md` | Diseño completo (~30 KB) | Nunca entero: `grep -n "^##" docs/GDD.md` y lee solo la sección citada por la tarea |
| `docs/config.yml` | Valores de balance de referencia | Solo la clave que toques: `grep -n "clave:" docs/config.yml` |
| `docs/schema.sql` | Esquema MariaDB de referencia | Solo la tabla que toques: `grep -n "CREATE TABLE nombre" -A 30` |

Si el GDD y una tarea se contradicen, manda la tarea. Si algo no está definido, elige lo más
simple y anótalo en la tarea como `Supuesto:`; no preguntes salvo que sea irreversible.

## Flujo de trabajo por sesión

1. Abre `docs/TAREAS.md` y toma la **primera tarea sin marcar** (`- [ ]`) cuyas dependencias estén hechas.
2. Lee solo los archivos que la tarea nombra. Para encontrar código usa `rg -n "Simbolo" src/` antes de abrir archivos.
3. Implementa la tarea completa.
4. Verifica **una sola vez al final** (ver "Verificación").
5. Aplica el cambio en el entorno según la **Matriz de reinicio** (solo lo afectado).
6. Marca `- [x]`, añade una línea `Hecho:` con lo relevante (archivos, supuestos) y haz commit:
   `git add -A && git commit -m "T<n>: <resumen>"`.
7. Sigue con la siguiente tarea sin pedir permiso, salvo que la tarea diga `PARAR`.

## Reglas de ahorro de tokens (obligatorias)

- **No re-leas un archivo que acabas de editar** para "confirmar". La herramienta de edición ya falla si no aplicó.
- **No abras archivos completos de más de 300 líneas**; usa `rg -n` y lee con rango de líneas.
- **No explores el repo** con `ls -R`, `find .` o `tree`. Usa el "Mapa del proyecto" de abajo; si cambia la estructura, actualiza el mapa.
- **No compiles después de cada edición.** Compila una vez cuando la tarea esté completa. Si falla, corrige solo los errores reportados y recompila.
- **No corras toda la suite de tests** en cada paso. Corre solo la clase de test del módulo tocado.
- **No arranques el servidor para verificar lógica** que un test unitario puede cubrir.
- **No pegues logs completos**: `tail -n 40` o `rg -n "ERROR|Exception" logs/latest.log | tail -n 20`.
- **No uses subagentes** salvo que la tarea lo pida.
- **No resumas lo que hiciste paso a paso.** Al terminar una tarea: 1–3 líneas (qué cambió, qué reiniciaste, supuestos).
- No reescribas archivos enteros para cambios pequeños: edita solo el bloque afectado.
- Usa `git diff --stat` en vez de releer archivos para revisar tu trabajo.

## Verificación (una vez por tarea)

| Cambió | Verificación mínima |
|---|---|
| Código Java | Desde `plugins/`: `./gradlew :networksurvival:compileJava -q --offline` y, si la tarea tiene test, `./gradlew :networksurvival:test --tests "*<Clase>Test" -q --offline`. Si no hay red ni caché de Gradle, la verificación es el CI del PR (`Compilar plugins`, que corre `build` con tests) |
| Solo `config.yml` / mensajes | Validar YAML: `python3 -c "import yaml,sys;yaml.safe_load(open(sys.argv[1]))" <archivo>` |
| Migración SQL | Aplicar solo la migración nueva en la BD de desarrollo (ver matriz) |
| Pack de recursos | Validar JSON de los archivos tocados: `python3 -m json.tool <archivo> > /dev/null` |
| Solo documentación | Nada |

Las pruebas en servidor real (Java + Bedrock + sin pack) se hacen **solo** en las tareas marcadas `PRUEBA-EN-VIVO`.

## Matriz de reinicio: reinicia SOLO lo que cambiaste

Nunca reinicies Velocity, MariaDB ni el Lobby si el cambio no los toca. Nunca recrees la base de datos.

| Cambió | Acción | NO hagas |
|---|---|---|
| `config.yml` o `messages.yml` del plugin | En consola del Survival: `ns reload <modulo>` (p. ej. `ns reload economia`) | Reiniciar el servidor |
| Código de NetworkSurvival | `dev/deploy` (compila `:networksurvival:shadowJar`, copia `NetworkSurvival.jar` a `runtime/survival/plugins/` y reinicia **solo el backend Survival**) | Reiniciar Velocity/Lobby/MariaDB; usar `/reload` o PlugMan |
| Migración SQL nueva | Ejecutar **solo** ese archivo `V<n>__*.sql` (o dejar que Flyway lo aplique al arrancar el Survival) | `DROP DATABASE`, re-ejecutar migraciones viejas |
| Esquema de mazmorra/Aldea (`.schem`) | `ns reload esquemas` | Reiniciar |
| Modelo 3D / pack de recursos | Regenerar solo el pack afectado, subir con nombre versionado, actualizar hash en config → `ns reload pack` | Reiniciar servidores |
| Config de MythicMobs | `mm reload` | Reiniciar |
| Config de Velocity/Geyser | Reiniciar **solo Velocity** | Tocar el backend |
| Solo docs/tests | Nada | — |

Comandos del entorno de desarrollo (los crea T0.2; la red corre en Windows, en la carpeta del proyecto con `runtime/`):
- Reiniciar Survival: `dev/restart.ps1 survival`
- Consola Survival: `dev/console.ps1 survival "<comando>"`
- Compilar, copiar y reiniciar: `dev/deploy.ps1`
- Logs: `Get-Content runtime/survival/logs/latest.log -Tail 40`

## Mapa del proyecto

> Repo real, revisado en T0.1 (no volver a explorar; si cambia la estructura, actualizar aquí).
> El Survival vive en `plugins/networksurvival`, paquete plano `com.minecaftnetwork.survival` (no `net.botanic.survival`).
> Las tareas nuevas reutilizan estas clases; un subpaquete nuevo solo si la tarea crea un módulo nuevo.

```
plugins/                          # proyecto Gradle (gradlew aquí): networkcore-velocity, networkcore-paper, networklobby, networksurvival
  networksurvival/build.gradle.kts  # shadowJar → NetworkSurvival.jar; MariaDB JDBC, HikariCP y Flyway reubicados; tests JUnit (src/test, 69 clases)
  networksurvival/src/main/java/com/minecaftnetwork/survival/   # *Rules = lógica pura con test; *Store = SQL async con test de BD
    NetworkSurvival.java  Module  ModuleRegistry   # bootstrap, módulos con reload propio, migraciones de config (version-economia, hoy 47)
    Commands  Botanic  CommandCosts  Accounts       # /ns y comandos base; utilidades; costo de /home y /tpa
    DataLayer  AsyncDb  BotanicDb  PlayerStore  Ledger  Monitor  Jobs   # MariaDB: DataLayer (HikariCP + Flyway) y AsyncDb; BotanicDb (tablas botanic_* viejas), datos de jugador, ledger, tareas únicas
    Menu  ChestMenu  FloodgateForm  FloodgateLink  MenuRouter   # menú dual: cofre en Java, formulario en Bedrock
    EconomyService  EconomyStore  BotanicEconomy  Inflation(+Math)  FaucetPolicy  MobPayout  MobRewards   # dinero en centavos, Vault, regulador
    Shop(+Forms)  Market  MarketPricing  Bank(+Forms)  BankInterest  Auctions(+Forms)  AuctionStore  Crates(+Forms)  Mailbox  Lottery(+Draw)  Votes
    Store  StoreRules  StoreStore            # /apoyar: Stripe y Clip (llaves solo en config.yml de la PC)
    Progress  SkillCurve  SkillSync  Talents  TalentRules  TalentEffects  VocationRules  VocationEffects   # habilidades 1-50, talentos, vocaciones
    Items(+ItemForms)  EssenceRules  EssenceWallet  AccessorySlots  Tools(+ToolForms)  ToolRules  ToolForge  PlacedBlocks  PlacedBits
    Cities  CityFoundation  CityGov  CityIndex  CityLands  CityPerms  CityPlots  CityPrestige  CityUpkeep  Nations  Clans  GpBridge  Sieges  (+ *Rules/*Store)
    Dungeons  Nightmare  Bosses  RemixBosses  Rifts  Koth  Raid  Relics  Resources  Mine  Schematics  Models  ModelSelect  MarchitezPack  PackZip
    Fun(+FunForms)  Events  WeeklyCalendar  BattlePass  PassRules  PassStore  Boosters  Cosmetics  Titles  TitleRules  Gazette  WishTable  StargazeRules
    Social  Contracts  Guilds  VillageProjects  Tutorial  Bestiary  Journal  Duels  DuelRules  RatingStore  CombatTag  CombatFilter  AntiAlt  Graves
    WelcomeBack  WelcomeRules  Hosts  HostRules  HostStore   # T7.8 regreso tras 14 días, T7.10 eventos de jugadores
    JoinDigest   # T8.3 avisos al entrar juntos en un bloque (el Lobby y el proxy tienen el suyo y su Palette)
    DynamicLights  DynamicLightRules   # T8.5 luz dinámica: antorchas en la mano iluminan (bloque LIGHT falso, solo clientes)
    StaffMode  StaffRules  StaffStore   # T8.1 /staff: vanish, inspeccionar, congelar, registro (staff_actions)
    Village  VillageGuard  VillageBackup  SpawnRules  Npcs  NpcMenu(+NpcForms)  MainMenu(+MenuForms)  Plaza  BlueMapBridge  AntiXray
  networksurvival/src/main/resources/config.yml  plugin.yml  map/village.mcnmap  db/migration/V1..V17 (inmutables)
scripts/                          # setup.ps1 (instala y actualiza runtime/), start-all.ps1, backup, reset-survival
templates/                        # configs base de EssentialsX, GriefPrevention, server.properties
tools/                            # generadores: pueblo (survivalgen), lobby, paquete de recursos, panel web, tienda/ (página estática de la tienda), ci/ (revisión de YAML)
resourcepack/                     # botanica-pack.zip que sirve el proxy
docs/                             # GDD.md, TAREAS.md, config.yml y schema.sql de referencia; docs/survival/ (arquitectura, comandos.md = guía de comandos)
runtime/                          # SOLO en la PC: servidores, mundos y MariaDB (no está en git)
```

## Reglas técnicas no negociables

- **Main thread**: cero consultas SQL ni I/O. Todo vía `AsyncDb` (executor dedicado) y vuelta al main thread con el scheduler.
- **Dinero**: `long` en centavos. Nunca `double`. Toda mutación de dinero, esencias o ítems valiosos escribe en el ledger, en la misma transacción.
- **Transferencias**: `UPDATE ... SET x = x - ? WHERE id = ? AND x >= ?` y comprobar `affectedRows == 1`.
- **Ítems entregados después del COMMIT**, vía `mailbox` si el inventario está lleno.
- **Ítems custom**: identificados por clave en PDC (+ UUID en registro si son únicos). Nunca por nombre ni material.
- **Toda interfaz** existe en las dos versiones: `ChestMenu` (Java) y `FloodgateForm` (Bedrock). Ninguna tarea de UI está hecha sin ambas.
- **Herramientas de área**: disparar `BlockBreakEvent` por bloque y respetar la cancelación.
- **Criaturas con modelo**: siempre sobre un mob vanilla base. Los ataques se avisan con partículas vanilla y título.
- **Cada módulo** implementa `Module { enable(); disable(); reload(); }` para que `ns reload <modulo>` funcione sin reiniciar.
- Valores de balance siempre desde `config.yml`; nada de números mágicos en código.
- Migraciones SQL versionadas e inmutables: un cambio = un archivo nuevo `V<n>__descripcion.sql`.

## Qué NO hacer

- No añadir dependencias nuevas sin que una tarea lo pida.
- No tocar `dev/` salvo los scripts de reinicio.
- No hacer refactors fuera del alcance de la tarea actual (anótalos en `docs/TAREAS.md` › "Ideas").
- No hacer `git push` ni desplegar a producción. Única excepción (aprobada por Moises): subir commits a la rama de trabajo del PR abierto, para que el CI compile y la PC los instale. Nunca a la rama principal.
