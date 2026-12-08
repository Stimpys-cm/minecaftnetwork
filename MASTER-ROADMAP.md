# MASTER ROADMAP — Minecaft Network

Network **Java-first** con **crossplay real** (Bedrock como plataforma de primera clase), **multiversión**
y modalidades independientes sobre servicios compartidos.

> Estado del documento: **Fase 0 (auditoría) — propuesta pendiente de aprobación.**
> Ningún cambio de infraestructura descrito aquí se aplica hasta que se apruebe.
> Última revisión: 2026-12-07.

---

## 1. Decisiones fijas (no se cambian sin consultar)

| # | Decisión |
|---|---|
| A1 | Java es la plataforma principal. |
| A2 | Bedrock tiene soporte de primera clase como plataforma complementaria. |
| A3 | Acceso multiversión (no todos obligados a la misma versión). |
| A4 | Modalidades iniciales: Lobby, Survival y SkyWars. |
| A5 | Infraestructura: Velocity (proxy) + Paper (backends). |
| A6 | Bedrock entra con Geyser + Floodgate. |
| A7 | Se pueden agregar modalidades sin rehacer la arquitectura. |

---

## 2. Auditoría de lo que ya existe

### 2.1 Qué hay hoy

| Área | Estado | Dónde |
|---|---|---|
| Proxy Velocity + Lobby/Survival/SkyWars en Paper 26.1.2 | Configurado, **sin probar en servidor real** | `templates/`, `scripts/` |
| Instalador Windows (descarga, secretos, MariaDB portátil) | Escrito, **sin probar en Windows** | `scripts/setup.ps1` |
| Reenvío *modern* de Velocity con secreto | Configurado | `velocity.toml`, `paper-global.yml` |
| Backends solo en `127.0.0.1` y `online-mode=false` | Configurado | `templates/*/server.properties` |
| LuckPerms en MariaDB compartida, 9 rangos, `ranks.txt` | Configurado, sin probar | `templates/shared/luckperms.yml`, `ranks.txt` |
| NetworkCore (chat global/local, /msg, /ignore, socialspy, staffchat, antispam, anuncios, antibots, guardián de sanciones, log de staff) | **Compila** (GitHub Actions), sin probar en juego | `plugins/` |
| LibertyBans (sanciones) en el proxy | Se descarga, configuración por defecto | `network.config.json` |
| TAB en el proxy (tabulador global, scoreboard por modalidad) | Configurado, sin probar | `templates/proxy/tab/` |
| Survival: EssentialsX, VaultUnlocked, GriefPrevention | Se descargan, **sin configurar** (kits, economía) | `network.config.json` |
| SkyWars | Solo servidor vacío | — |

### 2.2 Problemas encontrados

| # | Problema | Riesgo | Corrección propuesta |
|---|---|---|---|
| P1 | El instalador descarga siempre **la última** versión de Velocity, Geyser y cada plugin. Una actualización puede romper la network sin aviso. | Alto | Fijar versiones exactas en un archivo `versions.lock.json`; actualizar solo a propósito y después de probar. |
| P2 | **Geyser emula un cliente Java 26.3**, pero los backends son 26.1.2. Geyser pide ViaVersion **en los backends** que no son 26.3. Hoy ViaVersion está solo en el proxy. | Alto (Bedrock podría no entrar) | Mover ViaVersion + ViaBackwards a cada backend Paper y quitarlos del proxy. |
| P3 | ViaBackwards 5.12.3 declara soporte de Velocity solo hasta **4.2.1**, y el instalador baja Velocity 4.3.x. | Alto | Con P2 resuelto, Via ya no depende de la versión de Velocity. Además, fijar Velocity a la versión que soporten **todos** los plugins del proxy. |
| P4 | Floodgate solo está en el proxy. Sin Floodgate en los backends no se puede saber quién es Bedrock ni mostrarle menús nativos (formularios). | Medio | Floodgate también en backends, con la misma `key.pem` y `send-floodgate-data: true` en el proxy. |
| P5 | Los permisos de duración de LibertyBans no están activados; solo los limita NetworkCore. | Medio | Activar los permisos de duración de LibertyBans además del guardián (doble capa). |
| P6 | LibertyBans debe bloquear /msg, /r, /global, /local a jugadores silenciados; no está verificado. | Medio | Revisar su lista de comandos bloqueados y probar. |
| P7 | No hay copias de seguridad ni guía de firewall. | Alto al publicar | Fase 1: backups automáticos (MariaDB + mundos) y reglas de firewall. |
| P8 | El clic en el nombre del chat (abre /msg) no existe en Bedrock. | Bajo | Ya existe /msg; agregar menú de jugador en Bedrock (Fase 3). |
| P9 | La scoreboard de TAB usa colores hex; Bedrock los aproxima. | Bajo | Validar en Bedrock; usar colores básicos donde se vea mal. |
| P10 | MariaDB y los servidores comparten la PC del dueño (OneDrive). | Medio | Sacar `runtime/` de OneDrive o excluirlo de la sincronización. |

Nada de lo anterior se ha cambiado todavía.

---

## 3. Arquitectura propuesta

```
                Internet
   Java (TCP 25565)   Bedrock (UDP 19132)
          \               /
           v             v
   ┌─────────────────────────────────────┐
   │ VELOCITY (único punto público)      │
   │ Geyser · Floodgate · LuckPerms      │
   │ LibertyBans · TAB · VSA · SignedVel │
   │ NetworkCore-Velocity                │
   └──────────────┬──────────────────────┘
                  │ 127.0.0.1 (modern forwarding + secreto)
     ┌────────────┼────────────┐
     v            v            v
   LOBBY       SURVIVAL     SKYWARS       (+ nuevas modalidades)
   Paper       Paper        Paper
   ViaVersion · ViaBackwards · Floodgate · LuckPerms · PlaceholderAPI
   TAB-Bridge · SignedVelocity · NetworkCore-Paper (en todos)
                  │
          ┌───────┴────────┐
          v                v
       MariaDB          Redis (opcional, Fase 6+)
   (solo 127.0.0.1)
```

### 3.1 Qué va en cada lugar

| Componente | Proxy | Backends | Motivo |
|---|---|---|---|
| Geyser | ✅ | ❌ | Un solo punto de entrada Bedrock; no se duplica. |
| Floodgate | ✅ | ✅ (misma clave) | Proxy autentica; backends detectan Bedrock y muestran formularios. |
| ViaVersion / ViaBackwards | ❌ | ✅ | Geyser y clientes nuevos necesitan Via donde el servidor no es la versión del cliente (P2, P3). |
| ViaRewind (1.8–1.12) | ❌ | ❌ por ahora | Alto costo de CPU y mecánicas distintas; se evalúa después. |
| LuckPerms | ✅ | ✅ | Comandos en proxy, permisos en cada backend; misma base de datos. |
| LibertyBans | ✅ | ❌ | Las sanciones aplican al entrar a la network. |
| SignedVelocity | ✅ | ✅ | Necesario para que los mutes funcionen con chat firmado. |
| TAB | ✅ | ❌ | Tabulador global. TAB no debe instalarse en proxy y backend a la vez. |
| TAB-Bridge + PlaceholderAPI | ❌ | ✅ | Llevan datos del backend (economía, stats) a TAB. |
| VelocityScoreboardAPI | ✅ | ❌ | Requerido por TAB en Velocity para ordenar el tabulador. |
| NetworkCore | ✅ | ✅ | Chat, social y servicios compartidos (proxy) + puente y datos (backend). |
| EssentialsX, VaultUnlocked, GriefPrevention | ❌ | Solo Survival | Exclusivos de esa modalidad. |

### 3.2 Redis: cuándo sí

No hace falta ahora. Con **un solo proxy**, la mensajería de plugins de Velocity y MariaDB alcanzan.
Se agrega Redis cuando ocurra cualquiera de estas cosas:
- Más de un proxy (por ejemplo, para más jugadores o regiones).
- Party, amigos y notificaciones en tiempo real entre servidores (Fase 6), si la mensajería de plugins se queda corta.
- Colas de partidas de SkyWars con varios servidores de juego.

---

## 4. Versión base y matriz de compatibilidad

### 4.1 Versión base elegida (recomendación)

| Elemento | Elección | Motivo |
|---|---|---|
| **Paper (backends)** | **26.1.2**, build estable fija (hoy 74) | EssentialsX 2.22.0 soporta oficialmente **solo 26.1.2**. Es estable y lleva meses en producción. |
| Java Runtime | **Java 25** (Temurin JDK) | Las APIs de Paper 26.x y Velocity 4.x exigen Java 25. |
| Velocity | **4.x fijada** a la versión que soporten todos los plugins del proxy | Se decide con pruebas en Fase 1 (P3). |
| Geyser / Floodgate | Versión fija para **Java 26.3 / Bedrock 26.40–26.66** | Lo que soporta Geyser hoy. |
| ViaVersion / ViaBackwards | 5.12.x fija, en backends | Soportan Paper hasta 26.3. |

Alternativa descartada por ahora: **Paper 26.3** (más nuevo, Geyser no necesitaría Via) porque EssentialsX no lo
declara compatible. Se revisa cuando EssentialsX lo soporte.

### 4.2 Matriz de compatibilidad

Estado: ✅ comprobado con prueba real · 📄 documentado por el proyecto, falta probar · ❌ excluido · ⏳ pendiente

| Componente | Versión objetivo | Necesita | Compatible con | Estado |
|---|---|---|---|---|
| Paper | 26.1.2 b74 | Java 25 | — | 📄 |
| Velocity | 4.x (a fijar) | Java 25 | — | ⏳ |
| Geyser (proxy) | última para Java 26.3 | Velocity | Bedrock 26.40–26.66 | 📄 |
| Floodgate | la que corresponda a Geyser | Geyser | Proxy + backends | 📄 |
| ViaVersion | 5.12.x | — | Paper 1.10–26.3 | 📄 |
| ViaBackwards | 5.12.3 | ViaVersion | Paper 1.10–26.3 | 📄 |
| LuckPerms | a fijar | MariaDB | Velocity + Paper | ⏳ |
| LibertyBans | a fijar | SignedVelocity (mutes) | Velocity 3–4 | 📄 |
| SignedVelocity | a fijar (≥ 1.3.0 por seguridad) | — | Velocity + Paper | 📄 |
| TAB + VSA | a fijar | VelocityScoreboardAPI | Velocity | ⏳ |
| EssentialsX | 2.22.0 | Vault(Unlocked) | **Paper 26.1.2** | 📄 |
| GriefPrevention | a fijar | — | 26.1.x–26.3 | 📄 |
| NetworkCore | 1.0.0 | Paper API 26.1.2, Velocity API 4.3.1 | — | ✅ compila · ⏳ en juego |

### 4.3 Versiones de cliente admitidas

| Plataforma | Rango propuesto | Estado |
|---|---|---|
| Java | **1.20.5 a 26.3** (ViaVersion hacia arriba, ViaBackwards hacia abajo) | ⏳ probar cada versión clave: 1.20.6, 1.21.4, 1.21.11, 26.1.2, 26.3 |
| Java 1.8–1.20.4 | **Excluido por ahora** | Requiere ViaRewind, mecánicas de combate distintas y mucho CPU. Se reevalúa en Fase 10. |
| Bedrock | **26.40 a 26.66** (lo que soporte Geyser) | ⏳ móvil, Windows, consolas |
| Bedrock en consolas | Vía **MCXboxBroadcast** (recomendado) o BedrockConnect | ⏳ las consolas no pueden escribir una IP directamente |

Ninguna versión se marca ✅ hasta probarla con un cliente real.

---

## 5. Identidad de jugadores

| Tema | Diseño |
|---|---|
| UUID Java | UUID de Mojang (online-mode en el proxy). |
| UUID Bedrock | Floodgate genera un UUID propio a partir del XUID; **no es igual al de Java**. Nombre con prefijo `.` para no chocar con nombres Java. |
| Vinculación | **Global linking de Floodgate** activado: si una persona vincula sus cuentas, Bedrock entra con su UUID de Java y comparte rangos, stats, sanciones y progreso. |
| Clave de datos | Todo se guarda por UUID efectivo (el de Java si está vinculado). Nunca por nombre. |
| Evitar duplicar recompensas | Recompensas diarias y códigos se marcan por UUID **y** por cuenta vinculada; se revisa XUID/IP en recompensas de alto valor. |
| Evitar evasión de sanciones | Bans de alto nivel por IP (ADMIN+), `/alts` de LibertyBans para ver cuentas relacionadas, y sanción a la cuenta vinculada. |

---

## 6. Seguridad de infraestructura

| Punto | Estado hoy | Objetivo |
|---|---|---|
| Velocity modern forwarding | ✅ configurado | Probar que un backend rechaza conexiones directas. |
| Secretos | ✅ generados localmente, fuera de Git | Rotar al pasar a hosting. |
| Backends | ✅ solo `127.0.0.1` | En hosting: red privada o firewall, nunca expuestos. |
| Puertos públicos | — | Solo **25565/TCP** (Java) y **19132/UDP** (Bedrock). Todo lo demás cerrado. |
| Autenticación Java | ✅ online-mode en el proxy | — |
| Floodgate | Solo proxy | Clave compartida con backends (P4), no se sube a Git. |
| MariaDB | ✅ solo `127.0.0.1`, usuario propio | Backups diarios. |
| Logs | Log de staff ✅; logs de servidores por defecto | Rotación y retención. |
| Backups | ❌ | Fase 1: script de backup (MariaDB + mundos + configs) con retención. |
| Firewall | ❌ | Fase 1: reglas de Windows Firewall para pruebas y guía para Linux/hosting. |

---

## 7. Datos globales vs. por modalidad

| Sistema | Alcance | Dónde vive |
|---|---|---|
| Rangos y permisos | Global (permisos por modalidad con contexto `server=`) | MariaDB (LuckPerms) |
| Sanciones | Global | LibertyBans (pasar a MariaDB en Fase 1) |
| Chat global, privados, ignore | Global | NetworkCore (proxy) |
| Perfiles, amigos, party, clanes | Global | MariaDB (NetworkCore, Fase 6) |
| Notificaciones | Global | MariaDB + mensajería (Redis si hace falta) |
| Logros y misiones | Global con misiones por modalidad | MariaDB (Fase 7) |
| Economía de Survival | **Solo Survival** | EssentialsX / Vault |
| Moneda de la network (cosméticos) | Global | MariaDB (Fase 5) |
| Estadísticas | Globales (tiempo total, nivel) + por modalidad (kills de SkyWars, etc.) | MariaDB (Fase 5) |
| Inventario, mundo, casas | Solo Survival | Mundo de Survival |

---

## 8. Experiencia por plataforma

### Java (prioridad)
Chat con hover/clic, scoreboard dinámica, TAB con colores hex, menús de cofre, NPCs, hologramas, partículas,
animaciones, cosméticos, estadísticas y sistemas sociales. No se limitan por Bedrock.

### Bedrock (alternativas)

| Función Java | En Bedrock | Alternativa |
|---|---|---|
| Menús de cofre | Funcionan, pero sin clic derecho/izquierdo distinto | **Formularios nativos** de Floodgate (botones grandes, táctiles) |
| Selector de modalidades | Menú de cofre poco cómodo en móvil | Formulario con botón por modalidad |
| Clic en el chat | No existe | Comandos directos y menú de jugador |
| Autocompletar comandos | No existe | Menús de ayuda y comandos cortos |
| Scoreboard | Funciona; ancho distinto | GeyserIntegratedPack + líneas cortas |
| Colores hex | Aproximados | Paleta de colores básicos validada |
| Partículas y cosméticos | Parciales | Variantes compatibles por cosmético |
| Consolas | No pueden escribir IP | MCXboxBroadcast |

Móvil: botones grandes y pocos pasos. Consola: navegación con mando, sin escribir. Windows: como móvil, con teclado.

---

## 9. Roadmap por fases

Cada fase se cierra solo cuando pasa la **matriz de pruebas** (sección 10) en **Java y Bedrock**.

| Fase | Contenido | Estado |
|---|---|---|
| **0** | Auditoría de versiones y arquitectura (este documento) | 🟡 Esperando aprobación |
| **1** | Infraestructura, seguridad y sincronización: fijar versiones (P1, P3), Via a backends (P2), Floodgate en backends (P4), global linking, backups, firewall, LibertyBans en MariaDB | ⏳ |
| **2** | LuckPerms, rangos y administración (P5, P6) | 🟠 Hecho en código, falta probar |
| **3** | Chat, scoreboard, TAB y Lobby (selector de modalidades Java + formulario Bedrock, NPCs, hologramas) | 🟠 Chat/TAB hechos, falta Lobby y pruebas |
| **4** | Survival (kits, economía, tiendas, subastas, protecciones) y SkyWars (plugin propio, mapas, estadísticas) | ⏳ |
| **5** | Economía global, estadísticas y progresión | ⏳ |
| **6** | Amigos, party, clanes y perfiles (Redis si hace falta) | ⏳ |
| **7** | Cosméticos, eventos, misiones y temporadas | ⏳ |
| **8** | Panel administrativo y monitoreo | ⏳ |
| **9** | Página web, tienda y Discord | ⏳ |
| **10** | Nuevas modalidades y expansión (incluye reevaluar Java 1.8) | ⏳ |

---

## 10. Matriz de pruebas

Cómo se prueba: cada caso se marca con la versión del cliente, el dispositivo, la fecha y el resultado.
**Nada se marca compatible si solo se probó desde Java.**

### Java
| Caso | 1.20.6 | 1.21.4 | 1.21.11 | 26.1.2 | 26.3 |
|---|---|---|---|---|---|
| Entrar a la network | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Cambiar de modalidad | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Chat global/local, /msg | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Scoreboard | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| TAB (orden por rango, global) | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Menús | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Comandos y rangos | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Estadísticas y economía | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |

### Bedrock
| Caso | Móvil (Android/iOS) | Windows | Xbox | PlayStation | Switch |
|---|---|---|---|---|---|
| Entrar | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Cambiar de modalidad | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Menús adaptados (formularios) | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Chat y comandos | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Rangos y estadísticas | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Controles (táctil/mando) | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |
| Reconexión | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |

### Crossplay
| Caso | Estado |
|---|---|
| Java y Bedrock en la misma partida (Survival, SkyWars) | ⏳ |
| Chat entre plataformas | ⏳ |
| Party y amigos entre plataformas | ⏳ (Fase 6) |
| Estadísticas compartidas con cuenta vinculada | ⏳ |
| Sanción a cuenta Java aplica a su Bedrock vinculada | ⏳ |
| Recompensas no se duplican entre cuentas | ⏳ |
| Rango sincronizado al cambiar de servidor | ⏳ |

> Las pruebas con clientes reales las tiene que hacer una persona con cada dispositivo. Claude prepara los casos,
> revisa los logs y corrige lo que falle.

---

## 11. Decisiones que necesitan aprobación

1. **Versión base**: mantener Paper **26.1.2** (por EssentialsX) en lugar de subir a 26.3.
2. **Fijar versiones**: el instalador usará versiones exactas (`versions.lock.json`) y dejará de bajar "lo último".
3. **ViaVersion/ViaBackwards** se mueven del proxy a los backends.
4. **Floodgate** también en los backends, con la clave compartida, y **global linking** activado.
5. **Java 1.8–1.20.4 excluido** por ahora (rango Java: 1.20.5 a 26.3).
6. **Consolas** mediante MCXboxBroadcast.
7. **Redis** queda para cuando haya varios proxies o party/amigos en tiempo real.
8. **LibertyBans** pasa a MariaDB en Fase 1.
