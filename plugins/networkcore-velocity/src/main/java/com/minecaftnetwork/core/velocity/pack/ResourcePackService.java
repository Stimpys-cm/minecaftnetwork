package com.minecaftnetwork.core.velocity.pack;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.social.BedrockUi;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paquete de recursos con las insignias de rango, solo para Java.
 * Al arrancar descarga el zip una vez para calcular su SHA-1 (así el cliente lo guarda en caché),
 * lo ofrece al entrar a la network y recuerda quién lo cargó para que el chat le muestre las insignias.
 */
public final class ResourcePackService {

    /** Id fijo del paquete: el cliente lo reconoce aunque cambie el enlace. */
    public static final UUID PACK_ID = UUID.nameUUIDFromBytes("botanica-network:badges".getBytes(StandardCharsets.UTF_8));
    private static final long MAX_BYTES = 50L * 1024 * 1024;

    private final ProxyServer proxy;
    private final Logger logger;
    private final ConfigManager configs;
    private final BedrockUi bedrock;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private volatile ResourcePackInfo info;

    public ResourcePackService(ProxyServer proxy, Logger logger, ConfigManager configs, BedrockUi bedrock) {
        this.proxy = proxy;
        this.logger = logger;
        this.configs = configs;
        this.bedrock = bedrock;
    }

    /** Prepara el paquete en segundo plano. Si falla, todo sigue igual y el chat usa el prefijo de texto. */
    public void load() {
        CoreConfig.ResourcePack c = configs.get().resourcePack;
        info = null;
        if (c == null || !c.enabled || c.url == null || c.url.isBlank()) {
            logger.info("Paquete de recursos desactivado: el chat usa los prefijos de texto.");
            return;
        }
        String url = c.url.trim();
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            logger.warn("El enlace del paquete de recursos no es válido: {}", url);
            return;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            logger.warn("El enlace del paquete de recursos debe empezar por https://: {}", url);
            return;
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "NetworkCore-Velocity")
                .GET()
                .build();
        http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
                .thenApply(response -> {
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException("respuesta HTTP " + response.statusCode());
                    }
                    try (InputStream in = response.body()) {
                        return sha1(in);
                    } catch (IOException e) {
                        throw new IllegalStateException(e.getMessage(), e);
                    }
                })
                .thenAccept(hash -> {
                    info = proxy.createResourcePackBuilder(url)
                            .setId(PACK_ID)
                            .setHash(hash)
                            .setShouldForce(c.force)
                            .setPrompt(Text.MM.deserialize(c.prompt == null ? "" : c.prompt))
                            .build();
                    logger.info("Paquete de recursos listo (SHA-1 {}). Se ofrecerá a los jugadores de Java al entrar.",
                            HexFormat.of().formatHex(hash));
                })
                .exceptionally(e -> {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    logger.warn("No se pudo descargar el paquete de recursos ({}): {}. El chat usa los prefijos de texto.",
                            url, cause.getMessage());
                    return null;
                });
    }

    /** SHA-1 del zip, comprobando que de verdad es un zip y que no es enorme. */
    private static byte[] sha1(InputStream in) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 no disponible", e);
        }
        byte[] buf = new byte[8192];
        long total = 0;
        boolean first = true;
        int n;
        while ((n = in.read(buf)) > 0) {
            if (first) {
                if (n < 4 || buf[0] != 'P' || buf[1] != 'K' || buf[2] != 3 || buf[3] != 4) {
                    throw new IOException("el archivo descargado no es un zip");
                }
                first = false;
            }
            total += n;
            if (total > MAX_BYTES) {
                throw new IOException("el paquete pesa más de 50 MB");
            }
            digest.update(buf, 0, n);
        }
        if (first) {
            throw new IOException("el archivo descargado está vacío");
        }
        return digest.digest();
    }

    /** true si este jugador cargó el paquete (nunca en Bedrock). */
    public boolean hasPack(Player p) {
        return p != null && loaded.contains(p.getUniqueId());
    }

    @Subscribe
    public void onFirstServer(ServerPostConnectEvent event) {
        if (event.getPreviousServer() != null) {
            return; // solo al entrar a la network; el cliente conserva el paquete al cambiar de modalidad
        }
        Player p = event.getPlayer();
        ResourcePackInfo pack = info;
        if (pack == null || bedrock.isBedrock(p) || loaded.contains(p.getUniqueId())) {
            return;
        }
        p.sendResourcePackOffer(pack);
    }

    @Subscribe
    public void onStatus(PlayerResourcePackStatusEvent event) {
        UUID id = event.getPackId();
        if (id == null && event.getPackInfo() != null) {
            id = event.getPackInfo().getId();
        }
        if (!PACK_ID.equals(id)) {
            return;
        }
        UUID player = event.getPlayer().getUniqueId();
        switch (event.getStatus()) {
            case SUCCESSFUL -> loaded.add(player);
            case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> loaded.remove(player);
            default -> {
                // ACCEPTED y DOWNLOADED son pasos intermedios
            }
        }
    }

    @Subscribe
    public void onQuit(DisconnectEvent event) {
        loaded.remove(event.getPlayer().getUniqueId());
    }
}
