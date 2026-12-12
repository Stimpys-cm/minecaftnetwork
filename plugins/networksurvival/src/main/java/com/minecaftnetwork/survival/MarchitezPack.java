package com.minecaftnetwork.survival;

import com.sun.net.httpserver.HttpServer;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * T4.7: Pack Marchitez (Java) aparte del pack base de insignias que ofrece el proxy.
 *
 * <p>{@code ns reload pack} junta las carpetas de {@code pack-marchitez.fuentes} con {@link PackZip} (fuera del hilo
 * principal), deja el zip con la versión en el nombre en {@code carpeta-salida}, y se lo vuelve a ofrecer a quien
 * esté conectado: si el contenido cambió, cambia el SHA-1 sin reiniciar. El zip se sirve desde {@code url-base}
 * (donde el dueño sube esa carpeta) o, si se activa, desde un servidor HTTP pequeño del propio plugin.
 *
 * <p>Cada jugador de Java elige con /pack si quiere el pack de modelos (por defecto sí). Sin pack se ve el mob vanilla de
 * base. Bedrock: los .mcpack de {@code bedrock.fuente} se copian a la carpeta de packs de Geyser (sin reemplazar
 * ninguno que ya exista); Geyser los carga al reiniciarse.
 */
final class MarchitezPack implements Listener, TabExecutor {

    /** Id fijo del pack: el cliente reemplaza la versión vieja por la nueva. Distinto del pack de insignias. */
    static final UUID PACK_ID = UUID.nameUUIDFromBytes("botanica-network:marchitez".getBytes(StandardCharsets.UTF_8));
    private static final Pattern SERVED = Pattern.compile("[a-z0-9-]+-[0-9a-f]{10}\\.zip");
    private static final String MCMETA = "{\n  \"pack\": {\n    \"description\": \"Botanic Network - Pack Marchitez\",\n"
            + "    \"min_format\": 84,\n    \"max_format\": 99\n  }\n}\n";

    private final NetworkSurvival plugin;
    private final NamespacedKey optOut;
    private volatile Path outDir;
    private volatile Current current;   // null: no hay pack que ofrecer
    private HttpServer http;
    private ExecutorService httpPool;
    private int httpPort = -1;

    record Current(String fileName, String sha1, URI uri, long bytes) {}

    MarchitezPack(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.optOut = new NamespacedKey(plugin, "pack_marchitez_no");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("pack-marchitez");
        return c == null ? plugin.getConfig().createSection("pack-marchitez") : c;
    }

    /** Arranque y {@code ns reload pack}. */
    void load() {
        ConfigurationSection c = cfg();
        if (!c.getBoolean("activado", false)) {
            current = null;
            stopHttp();
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.removeResourcePacks(PACK_ID);
            }
            plugin.getLogger().info("Pack Marchitez desactivado (pack-marchitez.activado: false).");
            return;
        }
        Path data = plugin.getDataFolder().toPath();
        List<Path> sources = new ArrayList<>();
        for (String s : c.getStringList("fuentes")) {
            sources.add(data.resolve(s).normalize());
        }
        Path out = data.resolve(c.getString("carpeta-salida", "pack/salida")).normalize();
        long max = (long) (c.getDouble("max-mb", 6) * 1024 * 1024);
        boolean httpOn = c.getBoolean("servidor-http.activado", false);
        int port = c.getInt("servidor-http.puerto", 8164);
        String base = httpOn ? c.getString("servidor-http.enlace-publico", "") : c.getString("url-base", "");
        Path bedrockSrc = data.resolve(c.getString("bedrock.fuente", "pack/bedrock")).normalize();
        String geyser = c.getString("bedrock.carpeta-geyser", "");
        CompletableFuture<PackZip.Result> build = CompletableFuture.supplyAsync(() -> {
            try {
                ensureDefaultSource(sources);
                copyBedrock(bedrockSrc, geyser);
                return PackZip.build(sources, out, "marchitez", max);
            } catch (IOException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        });
        build.whenComplete((r, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                Throwable cause = err.getCause() == null ? err : err.getCause();
                plugin.getLogger().warning("Pack Marchitez: no se pudo armar (" + cause.getMessage() + "). Se sigue ofreciendo el anterior.");
                return;
            }
            outDir = out;
            if (httpOn) {
                startHttp(port);
            } else {
                stopHttp();
            }
            String url = PackZip.url(base, r.fileName());
            if (url.isEmpty()) {
                current = null;
                plugin.getLogger().warning("Pack Marchitez armado (" + r.fileName() + ", SHA-1 " + r.sha1() + ") pero no hay enlace: "
                        + "pon pack-marchitez.url-base o activa servidor-http. No se ofrece.");
                return;
            }
            URI uri;
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Pack Marchitez: enlace no válido " + url);
                return;
            }
            Current old = current;
            current = new Current(r.fileName(), r.sha1(), uri, r.bytes());
            plugin.getLogger().info("Pack Marchitez listo: " + r.fileName() + " (" + (r.bytes() + 1023) / 1024 + " KB, " + r.files()
                    + " archivos, SHA-1 " + r.sha1() + ") en " + url + (old != null && old.sha1().equals(r.sha1()) ? " · sin cambios" : ""));
            if (old == null || !old.sha1().equals(r.sha1())) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    offer(p);
                }
            }
        }));
    }

    void stop() {
        stopHttp();
    }

    /** Hash del pack que se ofrece ahora (o null). */
    String sha1() {
        Current c = current;
        return c == null ? null : c.sha1();
    }

    /** La primera vez crea pack-marchitez/pack.mcmeta para que haya un pack válido (no pisa nada). */
    private void ensureDefaultSource(List<Path> sources) throws IOException {
        if (sources.isEmpty()) {
            return;
        }
        Path first = sources.get(0);
        if (!Files.exists(first)) {
            Files.createDirectories(first);
            Files.writeString(first.resolve("pack.mcmeta"), MCMETA);
        }
    }

    /** Copia los .mcpack nuevos a la carpeta de Geyser. Uno que ya exista con el mismo nombre no se toca. */
    private void copyBedrock(Path src, String geyser) {
        if (geyser == null || geyser.isBlank() || !Files.isDirectory(src)) {
            return;
        }
        Path dest = Path.of(geyser);
        if (!Files.isDirectory(dest)) {
            plugin.getLogger().warning("Pack Bedrock: no existe la carpeta de Geyser " + dest);
            return;
        }
        List<String> copied = new ArrayList<>();
        try (Stream<Path> files = Files.list(src)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.getFileName().toString().endsWith(".mcpack"))::iterator) {
                Path t = dest.resolve(f.getFileName().toString());
                if (Files.exists(t)) {
                    if (!PackZip.sha1Hex(Files.readAllBytes(t)).equals(PackZip.sha1Hex(Files.readAllBytes(f)))) {
                        plugin.getLogger().warning("Pack Bedrock: " + t.getFileName() + " ya existe con otro contenido; "
                                + "no se reemplaza (ponle la versión en el nombre).");
                    }
                    continue;
                }
                Files.copy(f, t);
                copied.add(t.getFileName().toString());
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Pack Bedrock: no se pudo copiar (" + e.getMessage() + ").");
            return;
        }
        if (!copied.isEmpty()) {
            plugin.getLogger().info("Pack Bedrock copiado a Geyser: " + copied + ". Geyser lo carga cuando se reinicie.");
        }
    }

    // ------------------------------------------------------------------ ofrecer

    boolean wants(Player p) {
        return !p.getPersistentDataContainer().has(optOut, PersistentDataType.BYTE);
    }

    private void offer(Player p) {
        Current c = current;
        if (c == null || plugin.isBedrock(p) || !wants(p)) {
            return;
        }
        ConfigurationSection cfg = cfg();
        p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, c.uri(), c.sha1()))
                .required(cfg.getBoolean("obligatorio", false))
                .prompt(Botanic.MM.deserialize(cfg.getString("mensaje", "Pack Marchitez")))
                .replace(false)
                .build());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                offer(p);
            }
        }, 40L);
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!PACK_ID.equals(e.getID())) {
            return;
        }
        if (e.getStatus() == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || e.getStatus() == PlayerResourcePackStatusEvent.Status.INVALID_URL) {
            plugin.send(e.getPlayer(), "pack-failed");
            plugin.getLogger().warning("Pack Marchitez: " + e.getPlayer().getName() + " no pudo descargarlo (" + e.getStatus() + ").");
        }
    }

    // ------------------------------------------------------------------ /pack

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            Current c = current;
            s.sendMessage(Botanic.MM.deserialize(c == null ? "<gray>Pack Marchitez: no se ofrece ahora."
                    : "<gray>Pack Marchitez: <white>" + c.fileName() + "</white> · SHA-1 <white>" + c.sha1() + "</white> · " + c.uri()));
            return true;
        }
        if (args.length > 0 && (args[0].equalsIgnoreCase("si") || args[0].equalsIgnoreCase("no"))) {
            set(p, args[0].equalsIgnoreCase("si"));
            return true;
        }
        open(p);
        return true;
    }

    private void set(Player p, boolean on) {
        if (on) {
            p.getPersistentDataContainer().remove(optOut);
            plugin.send(p, current == null ? "pack-on-none" : "pack-on");
            offer(p);
        } else {
            p.getPersistentDataContainer().set(optOut, PersistentDataType.BYTE, (byte) 1);
            p.removeResourcePacks(PACK_ID);
            plugin.send(p, "pack-off");
        }
    }

    void open(Player p) {
        boolean bedrock = plugin.isBedrock(p);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_purple>Pack Marchitez";
            }

            @Override
            List<String> text(Player viewer) {
                if (bedrock) {
                    return List.of("En Bedrock el pack lo pone Geyser al entrar.", "Sin pack se ven los monstruos normales y se juega igual.");
                }
                return List.of("Modelos 3D de las criaturas de la Marchitez (grietas, jefes y mazmorras).",
                        "Sin pack se ven los monstruos normales y se juega igual.",
                        "Ahora: " + (wants(viewer) ? "activado" : "desactivado"));
            }

            @Override
            List<Button> buttons(Player viewer) {
                if (bedrock) {
                    return List.of(new Button("<gray>Cerrar", Material.BARRIER, List.of(), x -> x.closeInventory()));
                }
                return List.of(
                        new Button((wants(viewer) ? "<green>✔ " : "<white>") + "Con pack de modelos", Material.ENDER_EYE,
                                List.of("<gray>Se descarga una vez y se guarda."), x -> set(x, true)),
                        new Button((wants(viewer) ? "<white>" : "<green>✔ ") + "Sin pack de modelos", Material.GRAY_DYE,
                                List.of("<gray>Monstruos vanilla, nada que descargar."), x -> set(x, false)));
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return args.length == 1 ? List.of("si", "no") : List.of();
    }

    // ------------------------------------------------------------------ servidor HTTP opcional

    private void startHttp(int port) {
        if (http != null && httpPort == port) {
            return;
        }
        stopHttp();
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(port), 16);
            server.createContext("/", ex -> {
                try (ex) {
                    String name = ex.getRequestURI().getPath().replaceFirst("^/+", "");
                    Path dir = outDir;
                    if (!ex.getRequestMethod().equals("GET") || dir == null || !SERVED.matcher(name).matches()
                            || !Files.isRegularFile(dir.resolve(name))) {
                        ex.sendResponseHeaders(404, -1);
                        return;
                    }
                    byte[] body = Files.readAllBytes(dir.resolve(name));
                    ex.getResponseHeaders().add("Content-Type", "application/zip");
                    ex.getResponseHeaders().add("Cache-Control", "public, max-age=31536000, immutable");
                    ex.sendResponseHeaders(200, body.length);
                    try (OutputStream o = ex.getResponseBody()) {
                        o.write(body);
                    }
                }
            });
            httpPool = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "NetworkSurvival-pack-http");
                t.setDaemon(true);
                return t;
            });
            server.setExecutor(httpPool);
            server.start();
            http = server;
            httpPort = port;
            plugin.getLogger().info("Pack Marchitez: servidor HTTP en el puerto " + port + ".");
        } catch (IOException e) {
            plugin.getLogger().warning("Pack Marchitez: no se pudo abrir el puerto " + port + " (" + e.getMessage() + ").");
        }
    }

    private void stopHttp() {
        if (http != null) {
            http.stop(0);
            http = null;
            httpPort = -1;
        }
        if (httpPool != null) {
            httpPool.shutdownNow();
            httpPool = null;
        }
    }
}
