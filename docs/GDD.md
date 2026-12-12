# Botanic Survival — GDD v3: Vanilla + RPG + Comunidad

Dec 10, 2026 · @Moises Eduardo Cruz Meza

## Visión y pilares

Botanic Survival es un survival que se siente 100% Minecraft vanilla en los primeros 10 minutos y revela, semana a semana, una capa RPG y una vida comunitaria que ningún SMP vanilla tiene. La promesa en una frase: **"Tu mundo de siempre, con una historia que vivir y un pueblo que construir juntos."**

Público objetivo: jugadores hispanohablantes de 14 a 30 años (LATAM y España), Java y Bedrock, que vienen de SMPs vanilla, Towny o Skyblock y se aburren cuando el mundo se queda vacío a la tercera semana.

| Pilar | Regla de diseño | Qué evita |
| --- | --- | --- |
| 1. Vanilla es sagrado | Nada reemplaza una mecánica vanilla; todo se suma encima de ella. Granjas, redstone, aldeanos, Elytra y encantamientos funcionan como siempre. | Que el jugador vanilla se sienta en "otro juego" y se vaya. |
| 2. RPG = profundidad, no inflación | Las habilidades dan identidad y comodidad (elecciones de talento), no multiplicadores de daño. El equipo más fuerte del servidor sigue siendo netherita encantada. | Power creep, jugadores nuevos que no pueden alcanzar a nadie. |
| 3. La comunidad es el motor | Cada sistema importante (ciudades, mazmorras, Maravillas, la Aldea) rinde más en grupo que en solitario, pero el solitario siempre tiene un camino. | Mundo vacío, jugadores aislados que abandonan. |
| 4. Crossplay justo | Toda interfaz existe en cofre (Java) y en formulario (Bedrock); el contenido PvP está balanceado para ambos clientes. | Bedrock como "ciudadano de segunda". |
| 5. Cero Pay-to-Win | Se vende solo comodidad menor, cosmética y boosters globales que benefician a todos. | Desconfianza, economía rota, reputación tóxica. |
| 6. Un mundo que no se borra | El mundo principal persiste entre temporadas; lo que se reinicia son rankings, el Pase y el Mundo de Recursos. | Perder el trabajo de meses; la sensación de que nada importa. |

Diferenciador clave frente a otros servidores: **la Aldea crece con la comunidad.** Botanic Village se amplía físicamente cada temporada con edificios que los propios jugadores financian con donaciones colectivas, y la historia de la temporada (la Marchitez) avanza según lo que el servidor logra en conjunto.

## Reglas de oro vanilla+

La regla es simple: si un jugador vanilla no lo notaría como raro, se puede tocar; si cambia cómo se juega Minecraft, no se toca. Todo el contenido custom usa ítems y bloques vanilla con `item_model` y datos en PDC, así Bedrock lo ve vía Geyser sin mods.

| Sistema | Decisión | Detalle |
| --- | --- | --- |
| Dificultad | Se mantiene | Difícil, ciclo día/noche normal. Dormir: 30% de jugadores del mundo. |
| Muerte | Se ajusta | Sin keepInventory. Se crea una **Tumba** con tus ítems, privada 15 min y pública después. XP: se guarda el 50%. |
| Granjas y redstone | Se mantiene | Permitidas. Límites técnicos: 24 entidades por bloque, 40 tolvas por chunk, aldeanos con IA reducida si no hay jugadores cerca. |
| Aldeanos y encantamientos | Se mantiene | Comercio vanilla intacto. Es parte de la economía. |
| Elytra y End | Se mantiene | El End principal se reinicia cada temporada con el evento "Caída del Dragón" (las islas exteriores con ciudades del End se conservan). |
| Teletransporte | Se ajusta | /tpa y /home (2 base) con 3 s de calentamiento y bloqueo en combate. /rtp en el Mundo de Recursos. Sin /back tras morir. |
| Vuelo, /kit, /god | No existe | Ningún comando que salte la supervivencia, ni para rangos VIP. |
| Fantasmas | Se ajusta | Se pueden desactivar por jugador con /insomnio (calidad de vida). |
| Ítems custom | Se añade con cuidado | Herramientas de área, accesorios y reliquias usan materiales vanilla y nunca superan a la netherita encantada en daño o protección. |
| Generación del mundo | Se añade | Datapack de estructuras propias (Ruinas Botánicas, Raíces de la Marchitez) sobre la generación vanilla. Sin biomas custom. |

El paquete de recursos de \~30 KB es opcional en Java y en Bedrock: sin él, los ítems custom se ven como su material base con nombre y lore, y todo sigue funcionando.

## Capa RPG

El RPG de Botanic da **identidad, historia y metas**, no números gigantes: un jugador nivel 50 es más cómodo y versátil que uno nivel 5, pero no lo mata de dos golpes.

### Historia: la Marchitez

Una plaga antigua, la Marchitez, pudre las raíces del mundo. Botanic Village es el último jardín sano. Cada temporada es un capítulo: las mazmorras son raíces infectadas, los jefes son sus guardianes y las Grietas que aparecen en el mapa son su avance. La historia se cuenta con NPCs de la Aldea, páginas de diario escondidas en estructuras y el desenlace depende de metas comunitarias.

### Habilidades con árbol de talentos

Seis habilidades (Minería, Excavación, Tala, Agricultura, Pesca, Combate), nivel 1 a 50, que suben solo con bloques y mobs naturales. Cada 5 niveles el jugador **elige 1 de 2 talentos**; la elección se puede rehacer una vez por temporada gratis o con $5,000.

| Habilidad | Talento A (nivel 10) | Talento B (nivel 10) | Talento cumbre (nivel 50) |
| --- | --- | --- | --- |
| Minería | Veta: 8% de mineral extra en menas naturales (no se suma a Fortuna) | Topo: Prisa I bajo Y=0 | Corazón de Piedra: brújula que señala la geoda o mena de diamante más cercana una vez al día |
| Tala | Leñador ágil: los troncos caen al inventario | Reforestador: los brotes se replantan solos | Espíritu del Bosque: semillas de árboles gigantes decorativos |
| Agricultura | Mano verde: 10% de crecimiento extra cerca del jugador | Pastor: animales crecen 15% más rápido | Cosecha Eterna: azada que planta en 5×5 |
| Pesca | Paciencia: −20% tiempo de espera | Cazatesoros: +tesoros, −peces | Leyenda del Mar: acceso a peces legendarios (trofeos) |
| Combate | Guardián: el escudo recupera 20% más rápido | Arquero: 30% de recuperar flechas | Veterano: +1 corazón solo en PvE |
| Excavación | Arqueólogo: +50% botín de sospechosos | Ingeniero: pala de 3×3 nivel II gratis | Cartógrafo: mapa de Ruinas Botánicas cercanas |

### Vocaciones (profesiones)

Una vocación activa (cambio cada 7 días): Minero, Leñador, Granjero, Pescador, Cazador, Explorador o **Artesano** (nueva: −10% en mejoras de herramientas y recetas de accesorios). Dan +10% de ingreso de su fuente y misiones propias.

### Esencias, herramientas y accesorios

Se mantiene el sistema de v2 (5 esencias + Polvo Estelar + Fragmentos de Estrella, herramientas I–III sin Mending, 3 ranuras de accesorio con tope de multiplicador ×2). Valores exactos en el `config.yml` v2.

### Reliquias y Runas

Las Reliquias son piezas vanilla (armadura, espada, arco) que caen en Pesadilla y jefes con **una Runa** fija: efectos de flavor y utilidad, nunca daño bruto. Ejemplos: Runa de Raíces (botas: no te empujan en PvE), Runa de Luciérnaga (casco: brillas 5 s al recibir daño, útil en grupo), Runa del Eco (arco: la flecha marca al objetivo 3 s). Máximo 2 runas equipadas, desactivadas en PvP.

### Bestiario y Diario del Explorador

- **Bestiario:** cada mob tiene 5 rangos (10/50/250/1,000/5,000 muertes). Cada rango da +1% de daño contra ese mob (máx. 5%) y desbloquea su entrada ilustrada. Completar familias (no-muertos, artópodos, acuáticos) da títulos.
- **Diario:** 120 páginas de lore repartidas en estructuras, mazmorras y eventos. Colección por temporada con recompensa cosmética al completar cada capítulo.
- **Logros propios:** 150 logros en 5 categorías; el puntaje total aparece en el perfil (/perfil) y alimenta el podio de temporada.

## Contenido PvE

El PvE tiene cuatro capas que cubren todos los tamaños de sesión: 5 minutos (Grietas), 20 minutos (mazmorra Normal), 45 minutos (Pesadilla o jefe) y la noche entera (raid de temporada).

| Contenido | Duración | Grupo | Frecuencia | Recompensa principal |
| --- | --- | --- | --- | --- |
| Grietas de la Marchitez | 5–10 min | 1–8, abierto | 3–4 activas a la vez en zonas salvajes | Esencias, Polvo Estelar, páginas de Diario |
| Mazmorra Normal (3 al inicio, +1 por temporada) | 15–25 min | 1–5 | Libre, cooldown 30–60 min | Polvo, llaves comunes, materiales de Reliquia |
| Pesadilla I–V con afijos semanales | 30–45 min | 2–5 | Hasta 12 corridas con botín por semana | Fragmentos de Estrella, Reliquias, ranking semanal |
| Jefe del Mundo (4 en rotación) | 10–15 min | Todo el servidor | Cada 6 h, anunciado 10 min antes | Estrellas para el top 3, botín por contribución ≥3% |
| Raid de Temporada | 60–90 min | 10–20 | Se desbloquea en la semana 10 | Cosmético exclusivo de temporada, título, estatua |
| Pesca legendaria | Libre | 1 | 12 peces trofeo por temporada | Trofeos para la casa, logros |

### Grietas de la Marchitez (contenido abierto)

Zonas de 24 bloques de radio que aparecen en el Mundo de Recursos y en zonas salvajes del Mundo Principal (nunca dentro de ciudades ni reclamos). La vegetación se marchita visualmente con partículas, salen oleadas de mobs vanilla con equipo y un "Corazón" que hay que destruir. Cualquiera puede unirse; la recompensa se reparte por participación. Si nadie las limpia en 2 horas, crecen y suben de nivel: el servidor ve cómo la amenaza avanza en el mapa (/grietas, y en BlueMap).

### Mazmorras

Instancias generadas desde esquemas en un mundo vacío, sin afectar el mapa principal. Cada una tiene un tema, 3–5 oleadas, una sala de puzle vanilla (palancas, redstone, parkour corto) y un jefe final con mecánicas que se leen en el chat y con títulos ("¡Las raíces se tensan!" = salir del círculo). Afijos semanales en Pesadilla: Vampírico, Explosivo, Enjambre, Raíces Atrapantes, Niebla, Furioso y Reflejo.

### Jefes del Mundo

Guardián de Espinas, Reina Colmena, Titán de Musgo y Ahogado Abisal. Tres fases cada uno, vida que escala +12% por jugador y ataques telegrafiados con partículas para que Bedrock y Java reaccionen igual.

## Contenido extra: modelos 3D, jefes modificados y criaturas

Los modelos 3D animados aparecen solo donde está la Marchitez: Grietas, mazmorras, jefes, raids y eventos. El mundo abierto conserva sus mobs vanilla, así el pilar «vanilla es sagrado» se mantiene y la Marchitez se siente ajena y peligrosa. La regla técnica clave: **toda criatura custom es un mob vanilla por debajo**. El modelo es solo la apariencia, y quien no tenga el pack ve el mob base escalado, con nombre y partículas, y puede jugar igual.

### Herramientas

| Componente | Opción recomendada | Alternativa | Nota |
| --- | --- | --- | --- |
| Motor de modelos | ModelEngine 4 (de pago) | [BetterModel](https://hangar.papermc.io/toxicity188/BetterModel/versions/3.0.0) 3.x (gratis, MIT) | BetterModel ya soporta Paper 1.21.4–26.1.2, multi-hitbox y animación de jugador. ModelEngine tiene el camino a Bedrock más probado. |
| Bedrock | [GeyserModelEngine](https://gh.r-mj.com/TavernSMP/TavernGeyserEngine) + GeyserUtils + PackGenerator | [API de entidades custom de Geyser](https://geysermc.org/wiki/geyser/custom-entities) con una extensión propia | Geyser no dibuja display entities en Bedrock: sin extensión, Bedrock solo ve el mob base. |
| Lógica de jefes | MythicMobs (fases, habilidades, objetivos) | Código propio en NetworkSurvival usando la API del motor | MythicMobs acelera el diseño; el código propio da más control y rendimiento. |
| Modelado y animación | Blockbench | — | Animaciones mínimas: idle, caminar, atacar, morir y cambio de fase. |
| Armas y reliquias 3D | `item_model` en el pack propio | Nexo (si el catálogo crece mucho) | Bedrock las recibe por los mapeos de ítems custom de Geyser. |

Recomendación: empezar con **BetterModel**, porque es gratis y ya funciona en 26.1.2, y en la alfa validar cómo se ven las criaturas en Bedrock. Si falla, cambiar a ModelEngine 4 + GeyserModelEngine antes de la beta. Diseñar todo sobre la API de NetworkSurvival (una interfaz `ModelProvider`) permite cambiar de motor sin rehacer los jefes.

### Bestiario de la Marchitez (Temporada 1)

| Criatura | Tipo | Base vanilla | Dónde | Mecánica clave |
| --- | --- | --- | --- | --- |
| Brotespina | Mob de Grieta | Zombi | Grietas nivel 1+ | Dispara espinas que dan Lentitud I por 2 s |
| Polilla Marchita | Mob de Grieta | Vex | Grietas nocturnas | Enjambres de 4; su polvo da Ceguera 1 s |
| Hongo Errante | Mob de Grieta | Slime | Grietas nivel 2+ | Al morir se divide en 3 esporas que curan a otros mobs si no las matas |
| Gólem de Raíz | Élite de Grieta | Gólem de hierro | Grietas nivel 3+ | Carga telegrafiada; recibe el doble de daño por la espalda |
| Raíz Madre | Jefe de mazmorra | Ravager | Cueva de las Raíces | Raíces que salen del suelo marcadas con partículas 1.5 s antes |
| Bruja del Pantano | Jefe de mazmorra | Bruja | Pantano Sombrío | Se clona en 3; solo la verdadera tiene sombra |
| Rey Hueso | Jefe de mazmorra | Wither Skeleton ×2 | Fortaleza de Hueso | Escudo de huesos que se rompe con golpes de hacha |
| Guardián de Espinas | Jefe del Mundo | Ravager ×2 | Mundo de Recursos | 3 fases: embestida, muro de espinas, enraizar a la arena |
| Reina Colmena | Jefe del Mundo | Abeja ×5 | Mundo de Recursos | Invoca zánganos; charcos de miel que ralentizan |
| Titán de Musgo | Jefe del Mundo | Gólem de hierro ×3 | Mundo de Recursos | Golpe sísmico en anillo y rocas que caen marcadas |
| Ahogado Abisal | Jefe del Mundo | Ahogado ×2.5 | Lago o costa | Sube el agua de la arena; lluvia de tridentes |
| Corazón de la Marchitez | Raid de temporada | Varias entidades | Instancia de raid | Árbol colosal con 4 partes rompibles (multi-hitbox), 4 fases, 10–20 jugadores |

### Jefes vanilla remezclados (solo en eventos)

Los jefes vanilla siguen siendo vanilla en el juego normal. Sus versiones remezcladas solo salen en eventos programados, con anuncio y en una instancia o zona marcada:

- **Dragón Marchito:** evento de reinicio del End en cada temporada. Fase extra en la que la Marchitez corrompe los cristales y hay que purificarlos en grupo.
- **Wither de Raíces:** evento mensual. Invoca raíces que atrapan, y cada cabeza se derrota por separado.
- **Guardián Profundo:** desafío opcional en una Ciudad Antigua instanciada. Un Warden con nuevos ataques telegrafiados y botín cosmético.

### Extras de mundo y comunidad

- **NPCs animados en la Aldea:** el Herrero martilla, el Alquimista remueve el caldero y el Tabernero sirve. Usan la animación de jugador del motor y hacen que la Aldea se sienta viva.
- **Decoración 3D para ciudades:** faroles, bancos, fuentes y estatuas como premios de Proyectos, prestigio y Pase. Es lo que más ayuda a que las ciudades luzcan distintas.
- **Monturas y mascotas 3D:** solo cosméticas. Las monturas usan la velocidad del caballo vanilla, nunca más.
- **Gestos (emotes):** animaciones de jugador como cosmético de tienda y de Pase. Son baratas de producir y la gente las usa todo el tiempo.

### Reglas de rendimiento y compatibilidad

| Regla | Valor |
| --- | --- |
| Entidades con modelo activas en el servidor | 150 como máximo, 12 por Grieta |
| Huesos por modelo | 40 en mobs, 120 en jefes, 200 en la raid |
| Texturas | 64×64 en mobs, 128×128 en jefes |
| Paquetes de recursos | Pack base de \~30 KB + «Pack Marchitez» aparte de 6 MB como máximo (Java acepta varios packs del servidor) |
| Bedrock | Pack completo y pack «ligero» sin animaciones secundarias, elegido en un formulario |
| Hitbox y combate | La hitbox del servidor es la del mob base. GrimAC y el daño funcionan igual para todos |
| Avisos de ataque | Siempre con partículas vanilla + título o sonido, para que también se vean sin pack |
| Hosting del pack | CDN con hash SHA-1 y versión en el nombre; nunca se reemplaza un pack con el mismo nombre |

### Cómo se produce cada criatura

1. **Diseño:** ficha con silueta, mob base, 3 mecánicas y cómo se avisa cada ataque.
2. **Modelado y animación en Blockbench**, con los límites de huesos y texturas de la tabla anterior.
3. **Exportar al motor**, que genera el pack de Java.
4. **Generar el pack de Bedrock** con el PackGenerator y ponerlo en la carpeta de packs de Geyser.
5. **Programar las habilidades** en MythicMobs o en NetworkSurvival.
6. **Probar en tres clientes:** Java con pack, Bedrock con pack y cualquiera sin pack. Si con alguno no se puede jugar, no se publica.

Estimado de producción (supuesto, para un artista con experiencia): unas 6–12 h por mob de Grieta, 20–40 h por jefe y 60–100 h para la raid de temporada, contando modelo, animación y pruebas. Un buen ritmo para el equipo es 1 jefe y 3 o 4 criaturas nuevas por temporada.

## Comunidad y mundo vivo

La comunidad se diseña en cuatro círculos: el jugador, su grupo (clan o gremio), su ciudad o nación y el servidor entero. Cada círculo tiene metas propias y un lugar visible donde se celebran sus logros.

### La Aldea que crece

Cada temporada, Botanic Village abre 3 **Proyectos de la Aldea** (por ejemplo: Puerto Pesquero, Observatorio, Coliseo). Cada uno pide donaciones colectivas de materiales vanilla y esencias, con barra de progreso en la Plaza. Al completarse, el edificio se construye físicamente (pegado de esquema por fases) y desbloquea una función: el Puerto trae el torneo de pesca semanal, el Observatorio las noches de lluvia de estrellas y el Coliseo los duelos clasificatorios. Los 10 mayores donantes quedan grabados en una placa del edificio.

### Ciudades y Naciones

Se mantiene el sistema de v2: Piedra de Fundación con Contrato de Fundación colectivo, Zona Central de 30×30 con edificios municipales, parcelas en venta o alquiler, roles jerárquicos donde solo el Alcalde autoriza construir, prestigio semanal, Naciones con Maravillas y Guerras de Asedio no destructivas. Añadidos de comunidad:

- **Registro público de ciudades** (/ciudades): ficha con descripción, estilo arquitectónico, idioma, si aceptan novatos y plazas libres. Es la puerta de entrada para jugadores nuevos.
- **Ciudad Acogedora:** las ciudades que aceptan y retienen novatos (7 días activos) ganan prestigio extra. Premia a quien hace crecer la comunidad.
- **Elecciones opcionales:** una ciudad puede pasar a modo "república": cada 4 semanas los ciudadanos votan Alcalde entre los Asistentes.

### Gremios de oficio

Cinco gremios transversales a las ciudades (Mineros, Leñadores, Granjeros, Pescadores, Aventureros), con sede en la Aldea. Cualquier jugador se une al de su vocación. Cada semana el gremio tiene un **Encargo de Gremio** colectivo (“extraer 200,000 bloques de piedra”); al cumplirlo, todos los miembros que aportaron ganan Polvo Estelar y XP del Pase. El gremio con mejor resultado mensual elige el evento horario extra de la semana siguiente.

### Herramientas sociales

- **Tablón de Contratos P2P:** un jugador publica “necesito 20 stacks de roble por $3,000”; el dinero queda en garantía (escrow) y el que entrega cobra al instante. Genera comercio y conversación.
- **Mentoría:** veteranos con 50 h o más pueden apadrinar a 3 novatos. El mentor gana XP del Pase y un título cuando el novato llega a hitos (primera herramienta II, primera mazmorra, ciudadanía).
- **Reputación:** /gracias a otro jugador (1 por día por persona) suma reputación visible en el perfil. Desbloquea marcos de perfil, nunca poder.
- **Kit de Anfitrión:** jugadores con reputación alta pueden organizar eventos propios (carreras, escondite, concursos) con herramientas sencillas: zona temporal protegida, anuncio global y premios del propio organizador en escrow.
- **La Gaceta Botánica:** periódico semanal generado desde la base de datos (récords de la semana, ciudad destacada, entrevistas enviadas por jugadores). Se publica como libro en el juego y en Discord.

### Calendario semanal fijo

Un calendario predecible crea hábito: el jugador sabe qué pasa cada día. Horario en hora del centro de México (supuesto).

| Día | Evento estrella (20:00) | Para quién |
| --- | --- | --- |
| Lunes | Nuevos afijos de Pesadilla + Gaceta Botánica | Jugadores PvE |
| Martes | Torneo de pesca en el Estanque | Casuales |
| Miércoles | Mercado Nocturno en la Aldea (Caravana garantizada) | Comerciantes |
| Jueves | Noche de Grietas (Grietas ×2) | Grupos |
| Viernes | Evento de anfitrión de la comunidad | Todos |
| Sábado | Guerras de Asedio y KOTH especial | PvP y naciones |
| Domingo | Lotería, cierre de ranking semanal y cobro de ciudades | Todos |

### Discord y fuera del juego

Chat enlazado con DiscordSRV, canal de anuncios automáticos (jefes, Grietas grandes, Maravillas completadas), y mapa web en vivo con BlueMap donde se ven ciudades, naciones y Grietas activas. Comunidad también es moderación: equipo de moderadores con horario cubierto, reglas cortas y sanciones progresivas registradas.

## Economía jugador a jugador

El NPC Comerciante es el **piso y el techo** del mercado, no el mercado: paga poco y con límite diario para que lo rentable sea venderle a otros jugadores. La meta es que la masa monetaria crezca 3% semanal o menos a partir de la semana 4.

| Canal | Rol | Sumidero |
| --- | --- | --- |
| Tiendas QuickShop en parcelas comerciales | Comercio diario entre jugadores | Alquiler de parcela (5% destruido) |
| Casa de Subastas | Ítems raros y Reliquias | 2% al publicar + 5% al vender |
| Tablón de Contratos P2P | Encargos por volumen | 3% del contrato |
| Casas comerciales de la Aldea | Tiendas en el spawn | 100% de la puja ganadora |
| Comerciante NPC | Liquidez mínima | Tramos 100/50/20%, tope de $12,000/día, precios dinámicos |

Grifos y sumideros, protección anti-alt y regulador de inflación se quedan como en el `config.yml` v2. Un añadido para la comunidad: el **Índice Botánico** público en la Plaza y en la Gaceta (masa monetaria, precio medio de 10 ítems clave y volumen de comercio), para que los jugadores entiendan la economía y especulen con información real.

El comercio vanilla con aldeanos se mantiene intacto: es fuente de libros y esmeraldas, no de dinero del servidor, así que no infla la moneda.

## PvP por elección

El PvP es siempre opcional y siempre tiene un lugar claro: nadie muere a manos de otro jugador sin haber entrado a una zona marcada. Esto protege a la mayoría constructora y da al jugador competitivo un escenario con recompensas reales.

| Modo | Dónde | Riesgo | Recompensa |
| --- | --- | --- | --- |
| Duelos 1v1 / 2v2 | Coliseo de la Aldea | Sin pérdida de equipo | Ranking ELO de temporada, títulos |
| KOTH / Zona de Guerra | Mundo de Recursos, cada 3 h | Pierdes el inventario que llevas | Estrellas, llaves raras, prestigio de ciudad |
| Tierras Salvajes | Mundo de Recursos a más de 1,500 bloques del centro | PvP activo siempre | +25% de esencias y Grietas de nivel alto |
| Guerras de Asedio | Arena instanciada, sábados | Sin pérdida de equipo | Control de región (+10% esencias a la nación 7 días) |

Reglas de equidad Java/Bedrock: combate vanilla 1.9+ sin plugins de combate antiguo, GrimAC configurado para ambos clientes, accesorios de movimiento desactivados en zonas PvP, runas apagadas en PvP y combat tag de 15 s con muerte por desconexión. El ranking de duelos separa una liga "Mixta" y una "Bedrock" opcional para quien juega en táctil.

## Temporadas y retención

Cada temporada dura 12 semanas y trae un capítulo de la Marchitez, una mazmorra nueva, un jefe nuevo, 3 Proyectos de la Aldea y un Pase. El mundo principal nunca se borra; se reinician rankings, Pase, prestigio de temporada y el End.

### Los tres bucles

| Bucle | Qué hace el jugador | Qué lo trae de vuelta |
| --- | --- | --- |
| Diario (30–90 min) | 3 misiones, una Grieta, farmeo de esencias, fuente y voto | Racha de votos, misiones nuevas, evento del día |
| Semanal | Pesadilla con afijos nuevos, Encargo de Gremio, impuesto de ciudad, KOTH | Ranking semanal, Gaceta, cobro dominical |
| Temporada | Herramientas III, subir la ciudad, Maravilla, raid final, Pase completo | Cosmético exclusivo, estatua en el podio, historia que avanza |

### Ritmo de una temporada

1. **Semana 1, Brote:** cadena tutorial con el Guía de Viajes (10 pasos por todos los NPCs), mentoría, primera herramienta y ficha en /ciudades para buscar hogar.
2. **Semanas 2–3, Raíz:** vocaciones, mazmorras Normales, gremios, Contratos de Fundación y primeras ciudades.
3. **Semanas 4–6, Tallo:** se desbloquea Pesadilla, herramientas III, primer Proyecto de la Aldea completado, ciudades nivel 2.
4. **Semanas 7–9, Flor:** naciones, Maravillas, Guerras de Asedio, las Grietas suben de nivel con la historia.
5. **Semanas 10–12, Fruto:** raid de temporada, meta comunitaria final que decide el desenlace del capítulo, podio y ceremonia de cierre en vivo.

### Volver es fácil

- **Bienvenida de regreso:** quien vuelve tras 14 días sin jugar recibe un resumen de lo que pasó ("Tu ciudad subió a Villa, tu parcela sigue protegida") y misiones de reenganche.
- **Pase sin presión:** el Pase se completa con unos 45 minutos diarios en 10 semanas; quien juega menos puede alcanzar en la semana final con XP doble.
- **Protección del ausente:** las parcelas pagadas y los reclamos personales nunca se pierden por inactividad menor de 60 días.

## Monetización ética

El ingreso viene de tres fuentes recurrentes (rangos, Pase y cosméticos directos) y ninguna da poder de combate ni dinero del juego. Precios de referencia en USD vía Tebex; en MXN, multiplicar por unos 18.

| Producto | Precio | Qué incluye | Qué nunca incluye |
| --- | --- | --- | --- |
| Rango Brote | $3.99/mes | 4 homes, /mesa, +1 lote de subasta, 2 partículas, 1 mascota, color de prefijo | Vuelo, kits, descuentos de dinero |
| Rango Flor | $7.99/mes | 6 homes, /yunque, +2 lotes, 6 partículas, 3 mascotas, sombreros, color de nick | Más accesorios o daño |
| Rango Roble | $14.99/mes | 8 homes, /ec portátil, +3 lotes, 12 partículas, 6 mascotas, efecto de teletransporte, cola prioritaria | Menos calentamiento de teletransporte |
| Pase de Temporada | $6.99 (Pase+ $14.99) | 60 niveles; pista premium solo cosmética | Estrellas, dinero, Reliquias |
| Cosméticos directos | $1.99–9.99 | Skins de herramienta, sombreros, mascotas, estandartes de ciudad, skins de la Piedra de Fundación | Cajas aleatorias pagadas |
| Boosters globales | $2.99–3.99 por 60 min | XP de habilidades o esencia ×1.5 para todo el servidor, en cola | Dinero para el comprador |
| Patrocinio de Proyecto | $4.99 | Placa con tu nombre en un edificio de la Aldea + cosmético | Acelerar el proyecto |

Reglas éticas: sin cajas aleatorias de pago, probabilidades públicas en las llaves que se ganan jugando, aviso de gasto responsable a partir de $100 al mes, y cada cosmético de tienda tiene un equivalente que se gana jugando (más lento o de otro color). Revisar las Minecraft Usage Guidelines de Mojang antes de abrir la tienda.

Proyección de referencia (supuesto: 1,500 jugadores activos al mes, 4% suscritos): unos $1,250 USD al mes.

## Arquitectura técnica

Un solo backend Paper concentra todo el juego para que la economía, las ciudades y los eventos compartan memoria sin sincronización entre servidores; las mazmorras y arenas son mundos vacíos dentro del mismo backend.

```
Java (pack base 30 KB + Pack Marchitez)      Bedrock (Floodgate Forms + .mcpack vía Geyser)
                 \                              /
        Velocity 4.3.1 + Geyser + Floodgate (modern forwarding, cola, anti-bot, linking)
                 |                                   |
  Paper 26.1.2 · Survival principal            Lobby (opcional)
  - NetworkSurvival (RPG, economía, ciudades, eventos, temporada)
  - GriefPrevention (solo reclamos personales) · CoreProtect · GrimAC
  - QuickShop · EssentialsX sin economía · FAWE · BlueMap
  - Motor de modelos (BetterModel / ModelEngine) · MythicMobs
  - Mundos: principal · recursos · nether · end · instancias
        |                                   |
  MariaDB 10.11 (HikariCP, async, ledger)   Integraciones (DiscordSRV, Tebex webhook, Spark + Grafana)
```

El proxy une Java y Bedrock; todo el estado persistente vive en MariaDB con escrituras asíncronas, y el esquema completo está en `schema.sql` v2.

| Componente | Decisión | Motivo |
| --- | --- | --- |
| NetworkSurvival | Núcleo único de RPG, economía, ciudades, eventos y temporada | Un solo lugar para el estado y el balance |
| GriefPrevention | Solo reclamos personales | Ciudades y parcelas usan índice espacial propio |
| EssentialsX | Teletransporte y homes, sin economía ni /sell | Evita saltarse los límites de venta |
| FAWE | Pegado de esquemas (Aldea, ayuntamientos, mazmorras) | Pegado asíncrono sin lag |
| BlueMap | Mapa web en vivo con ciudades y Grietas | Comunidad fuera del juego |
| DiscordSRV | Chat enlazado y anuncios | Retención y avisos |
| Spark + Grafana | Perfilado y métricas (TPS, MSPT, masa monetaria) | Detectar lag e inflación a tiempo |

Supuestos de hardware para 150 jugadores simultáneos: CPU de alta frecuencia (Ryzen 7000 o similar), 32 GB de RAM (16 GB para Paper), NVMe, distancia de vista 8 y simulación 6, mundos pregenerados con Chunky. Si se superan unos 200 jugadores, se separa el Mundo de Recursos en otro backend y se añade Redis para mensajes entre servidores.

## Hoja de ruta y KPIs

Del inicio de la construcción al lanzamiento de la Temporada 1 hay unas 12 semanas, y ninguna fase avanza sin pasar su puerta de control.

```
Construcción (8 sem) --[Puerta 1: MSPT < 40 con 100 bots]--> Alfa cerrada (2 sem, 30-50 testers)
  --[Puerta 2: cero exploits críticos abiertos]--> Beta abierta (2 sem, con wipe)
  --[Puerta 3: retención D7 >= 20% en beta]--> Temporada 1 (12 sem)
```

Si una puerta no se cumple, la fase se alarga una semana en lugar de lanzar con fallos: un mal lanzamiento quema la comunidad que no vuelve.

| KPI | Meta | Cómo se mide |
| --- | --- | --- |
| Retención D1 / D7 / D30 | 40% / 20% / 10% o más | Tabla `players` (primer ingreso y última conexión) |
| Sesión media | 60 minutos o más | Tiempo activo sin AFK |
| Jugadores en ciudad | 60% de los activos en la semana 6 | `city_members` frente a activos |
| Crecimiento de la masa monetaria | 3% semanal o menos desde la semana 4 | `economy_snapshots` |
| Conversión de pago | 3–5% de los activos mensuales | `store_purchases` |
| Rendimiento | TPS 19.5 o más y MSPT p95 menor a 40 | Spark + Grafana |
| Proyectos de la Aldea | 3 de 3 completados por temporada | `community_goals` |

Prioridad de construcción, en orden: (1) correcciones críticas de la auditoría v2, (2) habilidades con talentos y tutorial, (3) ciudades e índice espacial propio, (4) Grietas y mazmorras Normales, (5) Pesadilla, jefes y KOTH, (6) Proyectos de la Aldea, gremios y Gaceta, (7) tienda y Pase.
