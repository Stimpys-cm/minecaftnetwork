package com.minecaftnetwork.survival;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * T6.1: tienda propia con Stripe y Clip (sin Tebex). /apoyar elige un paquete y el plugin crea el cobro en Stripe
 * (Checkout Session) o en Clip (Checkout redireccionado) y te da el enlace de pago. No hace falta abrir puertos: el
 * plugin pregunta cada 30 s por los pagos pendientes y entrega cada compra una sola vez (store_purchases).
 *
 * <p>Solo se vende lo que no da ventaja: boosters globales (ayudan a todos), cosméticos y lo que el dueño ponga en
 * "comandos" (p. ej. rangos de comodidad con LuckPerms). T6.3: aviso de gasto responsable al pasar el límite del mes.
 */
final class Store implements TabExecutor {

    private static final String STRIPE = "stripe";
    private static final String CLIP = "clip";

    private final NetworkSurvival plugin;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Set<String> checking = new HashSet<>();
    private BukkitTask task;

    Store(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("tienda");
        return c == null ? plugin.getConfig().createSection("tienda") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", false);
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(plugin.getConfig().getString("calendario.zona-horaria", "America/Mexico_City"));
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private boolean stripeOn() {
        return cfg().getBoolean("stripe.activado", true) && !cfg().getString("stripe.clave-secreta", "").isBlank();
    }

    private boolean clipOn() {
        return cfg().getBoolean("clip.activado", true) && !cfg().getString("clip.clave-api", "").isBlank()
                && !cfg().getString("clip.clave-secreta", "").isBlank();
    }

    private String currency() {
        return cfg().getString("moneda", "MXN").toUpperCase(Locale.ROOT);
    }

    /** Adónde vuelve el comprador después de pagar (obligatorio para Stripe y Clip). */
    private String returnUrl() {
        String u = cfg().getString("volver-a", "");
        String page = cfg().getString("pagina", "");
        return !u.isBlank() ? u : page.isBlank() ? "" : page + "#gracias";
    }

    /** Adónde vuelve si cancela o falla el pago. */
    private String cancelUrl() {
        String page = cfg().getString("pagina", "");
        return page.isBlank() ? returnUrl() : page;
    }

    void start() {
        stop();
        if (!enabled() || db() == null) {
            return;
        }
        if (!stripeOn() && !clipOn()) {
            plugin.getLogger().warning("Tienda: activada pero sin claves de Stripe ni de Clip; no se puede cobrar.");
        }
        if (returnUrl().isBlank()) {
            plugin.getLogger().warning("Tienda: falta tienda.pagina (o tienda.volver-a); Stripe y Clip la piden para volver después de pagar.");
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::poll, 20L * 20, 20L * 30);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private ConfigurationSection pkg(String id) {
        return cfg().getConfigurationSection("paquetes." + id);
    }

    private List<String> packages() {
        ConfigurationSection s = cfg().getConfigurationSection("paquetes");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    // ---------------------------------------------------------------- /apoyar

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled() || db() == null || (!stripeOn() && !clipOn()) || returnUrl().isBlank()) {
            plugin.send(p, "store-off", "page", cfg().getString("pagina", ""));
            return true;
        }
        open(p, 0);
        return true;
    }

    private void open(Player p, int page) {
        List<String> all = packages();
        int per = 5;
        int pages = Math.max(1, (all.size() + per - 1) / per);
        int pg = Math.floorMod(page, pages);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Apoya al servidor";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Todo es cosmético o ayuda a todos: nada da ventaja sobre quien no paga.");
                out.add("Pagas en la página segura de Stripe o de Clip; aquí nunca escribes tu tarjeta.");
                String page = cfg().getString("pagina", "");
                if (!page.isBlank()) {
                    out.add("Más información: " + page);
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String id : all.subList(pg * per, Math.min(all.size(), pg * per + per))) {
                    ConfigurationSection c = pkg(id);
                    Material icon = Material.matchMaterial(c.getString("icono", "EMERALD"));
                    long cents = StoreRules.cents(c.getDouble("precio", 0));
                    List<String> desc = new ArrayList<>();
                    desc.add("<white>$" + String.format(Locale.ROOT, "%.2f", cents / 100.0) + " " + currency());
                    for (String line : c.getStringList("descripcion")) {
                        desc.add("<gray>" + line);
                    }
                    out.add(new Button(c.getString("nombre", id), icon == null ? Material.EMERALD : icon, desc, v -> choose(v, id)));
                }
                if (pages > 1) {
                    out.add(new Button("<yellow>Más paquetes (" + (pg + 1) + "/" + pages + ")", Material.ARROW, List.of(), v -> open(v, pg + 1)));
                }
                return out;
            }
        });
    }

    private void choose(Player p, String id) {
        if (stripeOn() && clipOn()) {
            plugin.menus().open(p, new Menu() {
                @Override
                String title() {
                    return "<gold>¿Cómo quieres pagar?";
                }

                @Override
                List<Button> buttons(Player viewer) {
                    return List.of(
                            new Button("<aqua>Stripe", Material.PAPER, List.of("<gray>" + cfg().getString("stripe.texto", "Tarjeta u OXXO")), v -> checkout(v, id, STRIPE)),
                            new Button("<green>Clip", Material.PAPER, List.of("<gray>" + cfg().getString("clip.texto", "Tarjeta de débito o crédito")), v -> checkout(v, id, CLIP)));
                }
            });
        } else {
            checkout(p, id, stripeOn() ? STRIPE : CLIP);
        }
    }

    /** Aviso de gasto (si toca), crea el cobro, guarda la compra PENDIENTE y manda el enlace. */
    private void checkout(Player p, String id, String provider) {
        ConfigurationSection c = pkg(id);
        if (c == null) {
            return;
        }
        long cents = StoreRules.cents(c.getDouble("precio", 0));
        if (cents <= 0) {
            plugin.send(p, "store-error");
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        long month = StoreRules.monthStart(LocalDate.now(zone()), zone());
        long limit = StoreRules.cents(cfg().getDouble("aviso-gasto-mensual", 1800));
        String name = Botanic.MM.stripTags(c.getString("nombre", id));
        db.onMain(db.query(conn -> StoreStore.spentSince(conn, me, month)), spent -> {
            if (StoreRules.warn(spent, cents, limit)) {
                plugin.send(p, "store-spending-warning", "spent", String.format(Locale.ROOT, "%.2f", spent / 100.0),
                        "limit", String.format(Locale.ROOT, "%.2f", limit / 100.0), "currency", currency());
            }
            plugin.send(p, "store-creating");
            CompletableFuture<String[]> created = provider.equals(STRIPE) ? createStripe(me, id, name, cents) : createClip(me, id, name, cents);
            created.whenComplete((r, err) -> {
                if (err != null || r == null) {
                    plugin.getLogger().warning("Tienda: no se pudo crear el cobro en " + provider + " para " + me + ": "
                            + (err == null ? "sin respuesta" : AsyncDb.unwrap(err).getMessage()));
                    Bukkit.getScheduler().runTask(plugin, () -> plugin.send(p, "store-error"));
                    return;
                }
                String tx = StoreRules.transactionId(provider, r[0]);
                long now = System.currentTimeMillis();
                db.onMain(db.transaction(conn -> {
                    StoreStore.create(conn, tx, me, id, cents, currency(), now);
                    return true;
                }), ok -> {
                    if (!p.isOnline()) {
                        return;
                    }
                    p.sendMessage(plugin.text("store-link", "package", name).append(Component.space())
                            .append(Botanic.MM.deserialize("<aqua><u>[Pagar aquí]</u>").clickEvent(ClickEvent.openUrl(r[1]))));
                    if (plugin.isBedrock(p)) {
                        plugin.send(p, "store-link-bedrock", "url", r[1]);
                    }
                }, "Compra de " + p.getName());
            });
        }, "Gasto de " + p.getName());
    }

    // ---------------------------------------------------------------- Stripe (Checkout Sessions)

    /** {id, url} de una Checkout Session nueva. https://docs.stripe.com/api/checkout/sessions/create */
    private CompletableFuture<String[]> createStripe(UUID player, String pkg, String name, long cents) {
        int minutes = Math.max(31, Math.min(1440, cfg().getInt("minutos-para-pagar", 60)));
        long expires = System.currentTimeMillis() / 1000 + minutes * 60L;
        String back = returnUrl();
        String body = form("mode", "payment", "success_url", back, "cancel_url", cancelUrl(), "client_reference_id", player.toString(),
                "locale", "es-419", "expires_at", String.valueOf(expires),
                "metadata[uuid]", player.toString(), "metadata[paquete]", pkg,
                "line_items[0][quantity]", "1",
                "line_items[0][price_data][currency]", currency().toLowerCase(Locale.ROOT),
                "line_items[0][price_data][unit_amount]", String.valueOf(cents),
                "line_items[0][price_data][product_data][name]", name);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.stripe.com/v1/checkout/sessions")).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + cfg().getString("stripe.clave-secreta", ""))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            JsonObject o = json(res, "Stripe");
            return new String[] {str(o, "id"), str(o, "url")};
        });
    }

    private CompletableFuture<StoreRules.Outcome> statusStripe(String id, long cents) {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.stripe.com/v1/checkout/sessions/" + enc(id))).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + cfg().getString("stripe.clave-secreta", "")).GET().build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            JsonObject o = json(res, "Stripe");
            JsonElement total = o.get("amount_total");
            return StoreRules.stripe(str(o, "status"), str(o, "payment_status"), total == null || total.isJsonNull() ? -1 : total.getAsLong(), cents);
        });
    }

    // ---------------------------------------------------------------- Clip (Checkout redireccionado)

    private String clipAuth() {
        String raw = cfg().getString("clip.clave-api", "") + ":" + cfg().getString("clip.clave-secreta", "");
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** {payment_request_id, payment_request_url}. POST https://api.payclip.com/v2/checkout */
    private CompletableFuture<String[]> createClip(UUID player, String pkg, String name, long cents) {
        JsonObject body = new JsonObject();
        body.addProperty("amount", cents / 100.0);
        body.addProperty("currency", currency());
        body.addProperty("purchase_description", name);
        JsonObject back = new JsonObject();
        back.addProperty("success", returnUrl());
        back.addProperty("error", cancelUrl());
        back.addProperty("default", cancelUrl());
        body.add("redirection_url", back);
        JsonObject meta = new JsonObject();
        meta.addProperty("me_reference_id", player + ":" + pkg);
        body.add("metadata", meta);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.payclip.com/v2/checkout")).timeout(Duration.ofSeconds(20))
                .header("Authorization", clipAuth()).header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            JsonObject o = json(res, "Clip");
            return new String[] {str(o, "payment_request_id"), str(o, "payment_request_url")};
        });
    }

    private CompletableFuture<StoreRules.Outcome> statusClip(String id) {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.payclip.com/v2/checkout/" + enc(id))).timeout(Duration.ofSeconds(20))
                .header("Authorization", clipAuth()).header("Accept", "application/json").GET().build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            JsonObject o = json(res, "Clip");
            String st = str(o, "status");
            return StoreRules.clip(st.isEmpty() ? str(o, "resource_status") : st);
        });
    }

    // ---------------------------------------------------------------- revisar pagos y entregar

    private void poll() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long maxAge = (long) (cfg().getDouble("dias-maximos-pendiente", 4) * 86_400_000L);   // OXXO tarda días
        db.onMain(db.transaction(c -> {
            StoreStore.expire(c, null, now - maxAge);
            return StoreStore.pending(c, now - maxAge, 50);
        }), list -> {
            for (StoreStore.Purchase p : list) {
                if (!checking.add(p.transactionId())) {
                    continue;
                }
                String prov = StoreRules.provider(p.transactionId());
                String pid = StoreRules.providerId(p.transactionId());
                CompletableFuture<StoreRules.Outcome> f = prov.equals(STRIPE) && stripeOn() ? statusStripe(pid, p.cents())
                        : prov.equals(CLIP) && clipOn() ? statusClip(pid) : null;
                if (f == null) {
                    checking.remove(p.transactionId());
                    continue;
                }
                f.whenComplete((out, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        checking.remove(p.transactionId());
                        plugin.getLogger().fine("Tienda: no se pudo revisar " + p.transactionId() + ": " + AsyncDb.unwrap(err).getMessage());
                        return;
                    }
                    switch (out) {
                        case PAID -> deliver(p);
                        case EXPIRED -> db.onMain(db.transaction(c -> StoreStore.expire(c, p.transactionId(), 0)),
                                n -> checking.remove(p.transactionId()), "Tienda");
                        default -> checking.remove(p.transactionId());
                    }
                }));
            }
        }, "Tienda");
    }

    /**
     * Pasa la compra a ENTREGADO y, en la misma transacción, encola el booster y da el cosmético. Solo quien la cambió
     * entrega (idempotente). Los comandos de consola van después, en el hilo principal.
     */
    private void deliver(StoreStore.Purchase p) {
        AsyncDb db = db();
        ConfigurationSection c = pkg(p.packageKey());
        String booster = c == null ? "" : c.getString("booster", "").toUpperCase(Locale.ROOT);
        int minutes = c == null ? 0 : c.getInt("minutos", plugin.boosters() == null ? 60 : plugin.boosters().defaultMinutes(booster));
        String cosmetic = c == null ? "" : c.getString("cosmetico", "");
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(conn -> {
            if (!StoreStore.markDelivered(conn, p.transactionId(), now)) {
                return false;
            }
            if (Boosters.TYPES.contains(booster)) {
                BoosterStore.enqueue(conn, booster, p.player(), Math.max(1, minutes), now);
            }
            if (!cosmetic.isEmpty()) {
                CosmeticStore.grant(conn, p.player(), cosmetic, "TIENDA", now);
            }
            return true;
        }), mine -> {
            checking.remove(p.transactionId());
            if (!Boolean.TRUE.equals(mine)) {
                return;
            }
            String who = String.valueOf(Bukkit.getOfflinePlayer(p.player()).getName());
            plugin.getLogger().info("Tienda: entregado " + p.packageKey() + " a " + who + " (" + p.transactionId() + ").");
            if (c == null) {
                plugin.getLogger().warning("Tienda: el paquete " + p.packageKey() + " ya no está en el config; solo se marcó como entregado.");
                return;
            }
            for (String cmd : c.getStringList("comandos")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("<player>", who).replace("<uuid>", p.player().toString()));
            }
            if (plugin.boosters() != null && Boosters.TYPES.contains(booster)) {
                plugin.boosters().start();   // que la cola lo vea ya
            }
            Player online = Bukkit.getPlayer(p.player());
            if (online != null) {
                if (!cosmetic.isEmpty() && plugin.cosmetics() != null) {
                    plugin.cosmetics().grant(p.player(), cosmetic, "TIENDA", x -> { });   // refresca su lista (ya lo tiene)
                }
                plugin.send(online, "store-delivered", "package", Botanic.MM.stripTags(c.getString("nombre", p.packageKey())));
            }
        }, "Entrega " + p.transactionId());
    }

    // ---------------------------------------------------------------- utilidades

    private static JsonObject json(HttpResponse<String> res, String who) {
        if (res.statusCode() / 100 != 2) {
            String body = res.body() == null ? "" : res.body();
            throw new IllegalStateException(who + " respondió " + res.statusCode() + ": " + body.substring(0, Math.min(300, body.length())));
        }
        return JsonParser.parseString(res.body()).getAsJsonObject();
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String form(String... kv) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (b.length() > 0) {
                b.append('&');
            }
            b.append(enc(kv[i])).append('=').append(enc(kv[i + 1]));
        }
        return b.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return List.of();
    }
}
