# Minecaft Network

Network de Minecraft con **Lobby**, **Survival** (con economía, protecciones, kits y subastas) y **SkyWars**.
Se puede jugar desde **Java y Bedrock**, y en varias versiones de Java.

Por ahora todo se construye y se prueba en tu PC. Subirlo a un hosting será un paso aparte al final.

## Cómo está armada

| Parte | Software | Puerto | RAM |
|---|---|---|---|
| Proxy (entrada de jugadores) | Velocity + Geyser + Floodgate + ViaVersion + ViaBackwards + LuckPerms | 25565 (Java), 19132 (Bedrock) | 512 MB |
| Lobby | Paper + LuckPerms | 25566 (solo interno) | 1 GB |
| Survival | Paper + LuckPerms + EssentialsX + VaultUnlocked + GriefPrevention | 25567 (solo interno) | 3 GB |
| SkyWars | Paper + LuckPerms | 25568 (solo interno) | 2 GB |

- **Velocity** reparte a los jugadores entre los servidores, con reenvío "modern" (seguro).
- **Geyser + Floodgate** dejan entrar a Bedrock (celular, consola, Windows) sin cuenta de Java.
- **ViaVersion + ViaBackwards** dejan entrar con versiones de Java más nuevas o más viejas.
- La versión base de los servidores está en `network.config.json` (`minecraftVersion`).

## Requisitos

- Windows 10 u 11 con unos 8 GB de RAM libres.
- **Java 25** ([Eclipse Temurin](https://adoptium.net)). Marca la opción de agregarlo al PATH al instalar.

## Instalar

1. Descarga el repositorio (botón **Code → Download ZIP**, o `git clone`).
2. Abre la carpeta `scripts` y haz doble clic en **`setup.bat`**.
   - Te pedirá aceptar el [EULA de Minecraft](https://aka.ms/MinecraftEULA).
   - Descarga Velocity, Paper y los plugins, y deja todo en la carpeta `runtime/`.
   - Puedes volver a ejecutarlo cuando quieras para actualizar jars y plugins.

## Encender

1. Doble clic en **`scripts/start-all.bat`**. Se abre una ventana por servidor.
2. **La primera vez**: cuando el proxy termine de arrancar, escribe `end` en la ventana `MCN-proxy`
   y vuelve a ejecutar `start-all.bat` (solo el proxy hace falta). Así Geyser queda configurado con Floodgate.
3. Entra al juego:
   - **Java**: servidor `localhost`.
   - **Bedrock en otro dispositivo de tu red** (celular, consola): la IP local de tu PC, puerto `19132`.
   - **Bedrock en la misma PC**: Windows bloquea esa conexión por defecto. Abre PowerShell como
     administrador y ejecuta una vez:
     `CheckNetIsolation LoopbackExempt -a -n="Microsoft.MinecraftUWP_8wekyb3d8bbwe"`

Para moverte entre servidores dentro del juego: `/server lobby`, `/server survival`, `/server skywars`.

Para apagar: escribe `stop` en cada ventana de Paper y `end` en la del proxy.

## Darte permisos de administrador

En la ventana `MCN-proxy` y en la de cada servidor:

```
lp user TuNombre permission set * true
```

(El sistema de rangos completo llega en el paso 2.)

## Estructura del repositorio

```
network.config.json   Versión de Minecraft, puertos, RAM y plugins de cada servidor
scripts/              setup y start-all (Windows)
templates/            Configuración base de Velocity y de cada servidor
runtime/              (se crea al instalar; no se sube a GitHub) jars, mundos y logs
```

Las plantillas se copian solo la primera vez. Si cambias una plantilla y quieres aplicarla,
ejecuta `scripts\setup.bat -Force` (sobrescribe esos archivos en `runtime/`).

## Plan

1. **Base de la network** (este paso): proxy, Lobby, Survival y SkyWars, Java + Bedrock + multiversión.
2. **Rangos**: LuckPerms con base de datos compartida, rangos Usuario, VIP, Mod, Admin y Owner, prefijos en chat y tab.
3. **Plugins propios y modos de juego**: lobby con selector de modos, SkyWars, y en el Survival economía,
   kits de venta, tiendas y subastas.
4. **Página web**, probada en local.
5. Después: subir todo a un hosting o VPS.
