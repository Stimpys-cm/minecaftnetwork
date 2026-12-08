# BotanicaBot: asistente técnico de Botánica Network

Este documento recoge el análisis de lo que existe hoy, el diseño por módulos y el estado real de cada fase.
Solo se marca algo como hecho cuando se probó. Lo que no se pudo probar se marca como pendiente.

## 1. Lo que había antes de este módulo (análisis)

| Pieza | Qué hace de verdad | Límite |
|---|---|---|
| `tools/bot/bot.js` (Mineflayer 4.39, cliente **Java** 26.1) | Entra por el proxy de pruebas `127.0.0.1:25600`. Lee tareas de `runtime/bot/inbox/*.json` y escribe resultados en `outbox/` (`.json` y `.md`). Acciones: `test`, `command`/`chat`, `tp`, `inspect`, `build` (bloques, rellenos, comandos), `server`. | Solo ve lo que ve un jugador: no lee archivos, logs ni configuración. Sus permisos dependen del rango `bot` de LuckPerms. No es cliente Bedrock. |
| `tools/panel/panel.js` (Node, sin dependencias, solo `127.0.0.1` y con clave) | Enciende y apaga los servicios en orden y guarda sus consolas. Escribe en la entrada de cada consola. Acciones rápidas. | Hasta ahora no analizaba nada. |
| `scripts/*.ps1` | Instalación con versiones fijadas (`versions.lock.json` con sha256), copias de seguridad y firewall. | Se ejecutan a mano o desde el panel. |
| Claude (este chat) con acceso a tu carpeta | Lee logs, configuraciones e informes. Investiga la documentación, escribe código y lo copia a tu carpeta. | Solo cuando tú escribes. No ve tu localhost de Windows: lee los archivos que el bot y el panel dejan. |

**Conclusión clave:** el bot y el panel son programas deterministas, no una IA. La parte de "investigar la causa, buscar
documentación y decidir la solución" la hace Claude cuando le pides revisar un informe. Por eso el diseño se centra en que el bot
deje **evidencia completa y legible** (informes, historial y logs) para que cada revisión parta de datos reales.

## 2. Arquitectura

```
                 tú (navegador)                       Claude (chat, lee/escribe la carpeta)
                      │                                         │
              panel.js  (127.0.0.1 + clave)                     │
   ┌──────────┬───────┴─────────┬────────────────┐              │
 consolas   acciones      tools/audit (N1)   bot inbox/outbox ◄─┘
 (stdin/out)  rápidas     solo lectura        (Mineflayer, Java)
   │                           │                     │
 Paper / Velocity / MariaDB   runtime/audit/       runtime/bot/
                              reports/ + latest    outbox/ + bot.log
```

Módulos (cada uno se puede usar por separado):

1. **Auditoría** `tools/audit/audit.js`: nivel 1, solo lectura. Se ejecuta con `node tools/audit/audit.js` o con el botón del panel.
2. **Pruebas en el juego** `tools/bot/bot.js`: el bot ejecuta las pruebas desde un cliente Java.
3. **Reparación con aprobación** (pendiente): cada arreglo será una receta con respaldo, aplicación, prueba y forma de revertir. El panel la propone y tú la apruebas.
4. **Constructor seguro** (pendiente): plano → inspección de la zona → vista previa → aprobación → construcción con respaldo → inspección después.
5. **Pruebas Bedrock** (pendiente): necesitan un cliente Bedrock automatizado o pruebas manuales guiadas.
6. **Base de conocimiento**: este documento, `README.md`, `MASTER-ROADMAP.md` y el historial de informes.

### Política de autonomía aplicada al código

| Nivel | Qué incluye | Cómo se aplica |
|---|---|---|
| 1 Autónomo | Leer logs y configuración, puertos, `tps`, `mspt`, informes. | La auditoría solo escribe en `runtime/audit/`. Las consolas solo aceptan comandos de una lista blanca de lectura: `tps`, `mspt`, `list`, `plugins` y `version`. Cualquier otro comando se rechaza. |
| 2 Con aprobación | Editar archivos, permisos, plugins, construir y reiniciar. | Solo se hace con un botón que pulsas tú en el panel o cuando lo pides en el chat. Los hallazgos traen la propuesta marcada "(nivel 2)". |
| 3 Prohibido | Borrar mundos o la base de datos, tocar credenciales, abrir puertos o ejecutar comandos del sistema arbitrarios. | Ningún módulo tiene código para hacerlo. El bot no puede ejecutar nada del sistema y el chat del juego nunca llega a la consola. El borrado en tu carpeta está desactivado. |

## 3. Fase 1: auditoría (implementada y probada)

Revisa:

- **Servicios:** si responden en su puerto. Si todo está apagado, lo marca "no verificable", no "fallido".
- **Logs de cada servidor:**
  - Errores, excepciones, plugins que no cargan, puertos ocupados, falta de memoria, base de datos y lag.
  - Los avisos conocidos se **explican**, no se esconden. Por ejemplo, el modo offline detrás de Velocity o el aviso de que Paper está desactualizado: la versión está fijada a propósito.
- **Plugins:** los jars instalados frente a `network.config.json`. También detecta jars sin versión fijada en `versions.lock.json` y plugins duplicados.
- **Seguridad:**
  - Reenvío de Velocity: activado y con el mismo secreto que el proxy. El secreto nunca se muestra.
  - `server-ip=127.0.0.1`, RCON y OP.
  - `online-mode` del proxy público y `bind` del proxy de pruebas.
  - `.gitignore` de los secretos.
  - Puertos que escuchan hacia fuera, con `netstat`. Solo se comprueba en Windows.
- **Permisos:** busca permisos sensibles en `ranks.txt` y comprueba que el bot tenga privilegios mínimos (todo limitado a `server=lobby`).
- **Rendimiento:**
  - RAM asignada frente a la RAM de la PC, y uso de disco de cada servidor y de las copias.
  - Con el panel: TPS, MSPT y RAM real de cada proceso Paper.
- **Juego:** resultados de la última batería de pruebas del bot.
- **Bedrock:** siempre aparece como "no verificable" mientras no haya prueba Bedrock.

Cada hallazgo tiene gravedad (CRÍTICO, ALTO, MEDIO, BAJO o MEJORA), detalle, evidencia (archivo y línea), archivo afectado y propuesta.
Cada prueba tiene nombre, objetivo, resultado esperado, resultado obtenido, estado (aprobado, fallido o no verificable) y evidencia.
El informe se guarda en `runtime/audit/reports/<fecha>.md` y `.json`, y se compara con el anterior (hallazgos nuevos y resueltos).

### Pruebas realizadas de la fase 1

| Prueba | Dónde | Resultado |
|---|---|---|
| Auditoría con tus archivos reales (logs, configuración, `ranks.txt`, plugins) | Linux, sobre tu carpeta | Funciona. La primera pasada dio 5 falsos positivos: los nombres de los jars de Geyser y el *Connection reset* del bot al reiniciarse. Se corrigieron y la segunda pasada los dio como "resueltos", lo que también prueba el historial. |
| TPS, MSPT y lista blanca de comandos desde el panel | Servidor falso que imita la salida de Paper | Lee TPS 19.98 y MSPT 3.2 (máx 61.5) y genera las pruebas correspondientes. |
| `netstat` y RAM por proceso | — | **No probado**: solo funciona en Windows. Si falla, la prueba queda como "no verificable", no como aprobada. |
| Formato real de `tps`/`mspt` en Paper 26.1.2 | — | **No probado** con un Paper real. Si el formato cambia, la prueba queda "no verificable". |

### Lo que encontró en tu network (auditoría del 2026-12-08)

- **Seguridad correcta:**
  - El reenvío Velocity está activo y el secreto coincide en los 3 servidores.
  - El proxy público tiene `online-mode=true` y el proxy de pruebas escucha solo en 127.0.0.1.
  - Los secretos están fuera de git y no hay OP.
- **Errores en los logs:** ninguno sin explicar. Todos los avisos de Paper y Velocity son conocidos y esperados.
- **BAJO:** `config.yml` de TAB incompleto (14 secciones con valores por defecto). La propuesta es completarlo, con tu aprobación.
- **Pendiente de medir en Windows:** si la RAM asignada (7,3 GB entre los 3 servidores y los 2 proxys) cabe en tu PC. La medición de la prueba fue en Linux y no cuenta.
- **Pruebas del bot:** 4 fallos en la batería de las 03:09, antes de los arreglos de hoy. Para confirmar los arreglos hay que repetirla.

## 4. Capacidades

**Implementadas y probadas:** auditoría de solo lectura (fase 1), informe e historial, botón en el panel, y pruebas del lobby desde Java con el bot.

**Pendientes (por orden):**
1. Pruebas formales del bot con el mismo formato de prueba que la auditoría: rangos, TAB, scoreboard, chat, cambio de servidor y comandos de Survival.
2. Recetas de reparación nivel 2 con respaldo, prueba y vuelta atrás. La primera: completar `config.yml` de TAB.
3. Constructor seguro con vista previa y respaldo, usando `//schem` de WorldEdit y la copia previa de la zona.
4. Recomendaciones de experiencia de usuario: necesitan capturas o recorridos del bot y revisión de Claude.
5. Pruebas Bedrock:
   - Opción A: cliente `bedrock-protocol` (npm). Requiere comprobar que sea compatible con la versión Bedrock que acepta Geyser 2.12.1.
   - Opción B: lista de pruebas manuales guiadas desde el panel.
6. Auditoría programada, por ejemplo cada hora mientras el panel está abierto.

**Limitaciones reales:**
- El bot no razona: ejecuta pruebas y recoge datos. La investigación y las decisiones las hace Claude cuando se lo pides.
- Claude no ve tu Windows en tiempo real: trabaja con lo que el panel y el bot dejan en la carpeta.
- Nada se considera compatible con Bedrock hasta probarlo desde Bedrock.
- Sin el panel (servidores abiertos con `start-all`), la auditoría no puede leer TPS ni MSPT.

## 5. Fase IA: BotanicaBot con la API de Claude (implementada; probada con una API simulada)

Panel → sección **BotanicaBot IA**. Pegas tu clave de la API una vez y se guarda solo en `runtime\secrets.json`. Después le escribes como en un chat.

**Cómo funciona.** `tools/ai/agent.js` llama a la Messages API con el modelo `claude-opus-5-5` y esfuerzo `medium`. El modelo decide qué herramienta usar, el panel la ejecuta en tu PC y le devuelve el resultado. Se usa la Messages API en lugar de Managed Agents porque las herramientas tienen que correr en tu PC, cada cambio necesita tu botón de aprobación y así no hay cobro extra por tiempo de sesión.

| Herramienta | Nivel | Qué hace |
|---|---|---|
| `estado_network`, `leer_log`, `auditoria`, `leer_archivo`, `listar_carpeta` | 1 | Leen el estado de la network. Los secretos se ocultan (`secrets.json`, `forwarding.secret` y las líneas con password, secret, token o key) y no puede salir de la carpeta de la network. |
| `consola_lectura` | 1 | Solo puede usar `tps`, `mspt`, `list`, `plugins` y `version`. |
| `bot` | 1 | `test`, `inspect` y `tp`. No modifican el mundo. |
| `web_search` | 1 | Busca documentación, como máximo 3 búsquedas por pregunta. |
| `proponer_cambio` | 2 | Puede editar un archivo, mandar un comando de consola, reiniciar un servicio o construir. **No se aplica hasta que pulsas Aprobar.** Antes de aplicar guarda una copia del archivo o de la zona, y después aparece el botón **Deshacer**. El resultado se le pasa a la IA en tu siguiente mensaje para que lo compruebe. |
| — | 3 | No existe ninguna herramienta para esto. Además, `stop`/`end`/`op`/`deop`/`reload` y los borrados de LuckPerms se rechazan aunque los proponga. Las construcciones grandes (más de 33×33×33) también se rechazan. |

**Control de gasto** (en `network.config.json` → `ai`):
- `dailyBudgetUSD` (1 dólar al día por defecto). Al llegar al límite deja de llamar a la API. El gasto se calcula con los precios publicados y se ve en el panel.
- `maxStepsPerQuestion` (12). Corta la pregunta si la IA da demasiadas vueltas.
- Caché del prompt: las instrucciones y herramientas se cobran a ~10 % desde la segunda llamada.
- Las salidas de las herramientas se recortan.
- **Nueva**: empieza de cero. Úsalo al cambiar de tema, porque cada mensaje reenvía la conversación entera.
- Si quieres gastar menos, cambia `model` a `claude-sonnet-5-5` o `claude-haiku-5-5`. Son más baratos, pero también menos capaces para diagnosticar.
- Recomendado: pon también un límite de gasto mensual en console.anthropic.com. Es la protección definitiva.

**Pruebas hechas** (con un servidor que imita la API, sin gastar saldo):
- Llamada con caché, effort, `fallbacks` y herramientas `strict`.
- Ejecución de varias herramientas en paralelo.
- Bloqueo de la lectura de `secrets.json`.
- Rechazo de la propuesta `stop`.
- Propuesta de edición: aprobar, copia, deshacer.
- Propuesta de construcción con un bot simulado: guardar zona, construir, deshacer.
- Rechazo de construcciones demasiado grandes o con nombres de bloque inyectados.
- Rechazo de rutas fuera de la carpeta.
- Aviso a la IA de lo que aprobaste.
- Corte por límite diario: no se hizo ninguna llamada.

**No probado todavía:**
- Una conversación real con la API.
- Que el modelo use bien las herramientas en tu network.
- La construcción con el bot real.

**Límite conocido:** al deshacer una construcción se restauran los tipos de bloque, pero no su orientación ni el contenido de cofres o carteles.
