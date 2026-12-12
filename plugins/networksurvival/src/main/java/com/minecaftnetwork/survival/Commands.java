package com.minecaftnetwork.survival;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Todos los comandos del Survival, con ayuda, mensajes de uso, permisos y autocompletado.
 *
 * <pre>
 * Jugadores                                   Staff (networksurvival.admin)
 *   /survival            ayuda                  /ns ayuda | info | reload
 *   /spawn [jugador]     ir al spawn            /ns pueblo [confirmar|cancelar|restaurar]
 *   /mina [ir|info]      mina pública           /ns mina reiniciar
 *   /tienda [precios]    tienda de minerales    /ns tienda precio &lt;item&gt; &lt;compra&gt; &lt;venta&gt;
 *   /vender mano|todo|&lt;item&gt; [cantidad]          /ns tienda quitar &lt;item&gt;
 *                                               /setspawn
 * </pre>
 */
final class Commands implements TabExecutor {

    static final String ADMIN = "networksurvival.admin";
    static final String SPAWN_OTHERS = "networksurvival.spawn.others";
    private static final MiniMessage MM = Botanic.MM;

    private final NetworkSurvival plugin;

    Commands(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String a0 = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "survival" -> help(sender);
            case "spawn" -> spawn(sender, args);
            case "setspawn" -> setSpawn(sender);
            case "mina" -> mine(sender, a0);
            case "tienda" -> shop(sender, a0);
            case "vender" -> sell(sender, args);
            case "diario" -> daily(sender);
            case "misiones" -> missions(sender);
            case "top" -> top(sender, a0);
            case "evento" -> event(sender);
            case "subasta" -> auction(sender, args);
            case "banco" -> bank(sender, args);
            case "recursos" -> {
                if (sender instanceof Player p) {
                    plugin.resources().go(p);
                } else {
                    plugin.send(sender, "only-players");
                }
            }
            case "cajas" -> {
                if (sender instanceof Player p) {
                    plugin.crates().menu(p);
                } else {
                    plugin.send(sender, "only-players");
                }
            }
            case "networksurvival" -> admin(sender, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ banco

    private void bank(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "depositar", "deposit", "meter" -> {
                if (args.length < 2) {
                    plugin.send(p, "usage", "usage", "/banco depositar <cantidad|todo>");
                } else {
                    plugin.bank().deposit(p, args[1]);
                }
            }
            case "retirar", "withdraw", "sacar" -> {
                if (args.length < 2) {
                    plugin.send(p, "usage", "usage", "/banco retirar <cantidad|todo>");
                } else {
                    plugin.bank().withdraw(p, args[1]);
                }
            }
            default -> plugin.bank().show(p);
        }
    }

    // ------------------------------------------------------------------ ayuda

    /** Línea de ayuda. El comando y la descripción van como texto (los &lt;...&gt; no se leen como formato). */
    private void line(CommandSender to, String cmd, String what) {
        to.sendMessage(MM.deserialize("<dark_gray>» <yellow><cmd></yellow> <dark_gray>- <gray><what>",
                Placeholder.unparsed("cmd", cmd), Placeholder.unparsed("what", what)));
    }

    private void help(CommandSender s) {
        s.sendMessage(MM.deserialize("<color:#4A8B5C><bold>❀ Botanic Survival</bold></color> <dark_gray>· <gray>comandos"));
        line(s, "/spawn", "volver a la plaza del pueblo (los viajes cuestan dinero)");
        line(s, "/mina", "estado de la mina pública · /mina ir para ir a la entrada");
        line(s, "/recursos", "mundo para minar y talar (se reinicia cada semana)");
        line(s, "/tienda", "comprar y vender minerales · /tienda precios");
        line(s, "/diario", "recompensa diaria: cuantos más días seguidos, mejor");
        line(s, "/misiones", "3 misiones nuevas cada día que pagan dinero");
        line(s, "/top", "rankings: misiones, racha, minerales, monstruos");
        line(s, "/subasta", "comprar a otros jugadores · /subasta vender <precio> · /subasta mias");
        line(s, "/cajas", "abrir cajas con tus llaves");
        line(s, "/banco", "guardar dinero con interés · /banco depositar <n|todo> · /banco retirar <n|todo>");
        line(s, "/habilidades", "tus niveles · /profesion (vocaciones) · /talentos · /logros · /temporada");
        line(s, "/bestiario · /bitacora", "rangos por monstruo (+daño) y páginas de lore de los cofres");
        line(s, "/menu", "todo el Survival en un menú (Java y Bedrock)");
        line(s, "Aldeanos del pueblo", "tienda, herramientas, mejoras, accesorios, banco, subastas, cajas, diario y taberna: solo en el spawn");
        line(s, "/taberna", "bebidas con efectos por unos minutos (Tabernero)");
        line(s, "Fuente de los deseos", "tira un lingote de oro al agua de la fuente: premio al azar una vez al día");
        line(s, "/mazmorra", "mazmorras en grupo con oleadas y un jefe al final");
        line(s, "/herramientas", "martillo 3x2, pala excavadora, hacha de leñador, azada y varita de venta");
        line(s, "/mejorar", "sube de nivel la herramienta que tienes en la mano (esencias + dinero)");
        line(s, "/accesorios · /esencias", "tus 3 ranuras de amuletos; tus esencias");
        line(s, "/ciudad", "funda o únete a una ciudad · /nacion · /clan · /cc <mensaje>");
        line(s, "/evento", "evento activo o cuánto falta para el próximo");
        line(s, "/pase · /gaceta · /calendario", "pase de temporada, noticias de la semana y eventos de cada día");
        line(s, "/raid · /desafio · /koth", "raid de temporada (sábados), jefes de evento y zona KOTH");
        line(s, "/duelo <jugador> <apuesta>", "duelo con apuesta · /duelo clasificatorio <jugador> · /duelo ranking");
        line(s, "/reliquias", "runas que sueltan las mazmorras, los jefes y la raid (2 activas)");
        line(s, "/titulo", "el título que sale antes de tu nombre en el chat");
        line(s, "/anfitrion", "organiza un evento con premio (reputación 10+) o ve a uno abierto");
        line(s, "/gremio · /contrato · /proyectos", "gremios de oficio, encargos entre jugadores y obras de la Aldea");
        line(s, "/regreso", "si volviste tras 14 días: resumen y 3 misiones de regreso");
        line(s, "/vender todo", "vender todos tus minerales · /vender mano · /vender <mineral> [cantidad]");
        line(s, "/sethome, /home, /delhome", "guardar y volver a tus casas (/home cuesta dinero)");
        line(s, "/tpa <jugador>", "pedir ir con alguien (cuesta dinero) · /tpaccept · /tpdeny");
        line(s, "/bal, /pay, /baltop", "tu dinero, pagar a alguien y los más ricos");
        line(s, "/kit inicial", "kit de inicio (una vez al día)");
        s.sendMessage(MM.deserialize("<gray>Protege tu terreno con una <gold>pala de oro</gold>: clic derecho en dos esquinas."));
        if (s.hasPermission(ADMIN)) {
            s.sendMessage(MM.deserialize("<gray>Staff: <yellow>/ns ayuda</yellow> · <yellow>/staff</yellow> (modo staff)"));
        } else if (s.hasPermission(StaffMode.PERM)) {
            s.sendMessage(MM.deserialize("<gray>Staff: <yellow>/staff</yellow> (modo staff) · <yellow>/staff registro"));
        }
    }

    private void adminHelp(CommandSender s) {
        s.sendMessage(MM.deserialize("<color:#4A8B5C><bold>❀ NetworkSurvival</bold></color> <dark_gray>· <gray>administración"));
        line(s, "/buildaldea", "activar o quitar el modo construcción del pueblo (también para admins)");
        line(s, "/staff", "modo staff: invisible, inspeccionar, congelar, ir a jugadores · /staff registro [jugador]");
        line(s, "/ns info", "estado del pueblo, la mina, la tienda y la economía");
        line(s, "/ns reload [modulo|all]", "recargar config.yml y uno o todos los módulos (economia, eventos, pueblo...)");
        line(s, "/ns dinero <dar|quitar|poner> <jugador> <cantidad>", "cambiar el dinero de un jugador (queda en el ledger)");
        line(s, "/ns menu-test", "abrir el menú de prueba (cofre en Java, formulario en Bedrock)");
        line(s, "/ns pueblo confirmar", "reconstruir el pueblo (pisa lo que haya dentro)");
        line(s, "/ns pueblo vista <1-5>", "puntos fijos para capturas: isométrica, frente, lado, cenital, spawn");
        line(s, "/ns pueblo cancelar", "detener la construcción y dejar el terreno como estaba");
        line(s, "/ns pueblo restaurar confirmar", "quitar el pueblo y devolver el terreno original");
        line(s, "/ns mina reiniciar", "rellenar la mina ahora");
        line(s, "/ns evento <id>|parar", "empezar o parar un evento ahora");
        line(s, "/ns llave <jugador> <caja> [cantidad]", "dar llaves de cajas");
        line(s, "/ns tienda precio <item> <compra> <venta>", "cambiar o agregar un precio (0 = no)");
        line(s, "/ns tienda quitar <item>", "quitar un objeto de la tienda");
        line(s, "/ns economia <jugador>", "últimos 15 movimientos de dinero de un jugador");
        line(s, "/ns estado", "TPS, memoria, chunks, entidades y base de datos");
        line(s, "/ns recursos [reiniciar confirmar]", "estado del mundo de recursos o reiniciarlo ya");
        line(s, "/ns npc crear <id> <comando…>", "pone un NPC donde estás que abre ese comando (sin /)");
        line(s, "/ns npc quitar <id> · /ns npc lista", "quita o lista los NPC");
        line(s, "/ns jefe <id>", "hace aparecer un jefe delante de ti");
        line(s, "/ns jefe mundo", "hace aparecer el siguiente jefe del mundo (sin mínimo de jugadores)");
        line(s, "/ns cosmetico <jugador> <id>", "da un cosmético (premios de eventos, pruebas)");
        line(s, "/ns booster <jugador> <tipo> [min]", "pone en la cola un booster global a nombre de ese jugador");
        line(s, "/ns desafio wither|guardian", "empieza el Wither de Raíces (sin mínimo) o abre la Ciudad Antigua 60 min, para probar");
        line(s, "/ns raid", "abre la raid de temporada ya (sin esperar la semana ni el mínimo), para probar");
        line(s, "/ns reliquia <jugador> <runa>", "da una reliquia (raices, luciernaga, eco, savia, pluma, guia)");
        line(s, "/ns gaceta", "vuelve a armar y publicar la Gaceta de la semana pasada (chat y Discord)");
        line(s, "/ns koth [parar]", "empieza un KOTH en el mundo de recursos (sin mínimo de jugadores) o lo termina");
        line(s, "/setspawn", "fijar el spawn donde estás");
        line(s, "/spawn <jugador>", "mandar a alguien al spawn");
    }

    private void economy(CommandSender s, String name) {
        if (!plugin.db().available()) {
            s.sendMessage(MM.deserialize("<red>Sin MariaDB: el registro está en plugins/NetworkSurvival/registros/."));
            return;
        }
        plugin.ledger().recent(name, 15, list -> {
            if (list.isEmpty()) {
                s.sendMessage(MM.deserialize("<gray>No hay movimientos de <white>" + MM.escapeTags(name) + "</white>."));
                return;
            }
            s.sendMessage(MM.deserialize("<dark_green><bold>Economía de " + MM.escapeTags(name) + "</bold></dark_green> <gray>(más nuevos primero)"));
            for (Ledger.Entry e : list) {
                String color = e.amount() >= 0 ? "<green>+" : "<red>";
                s.sendMessage(MM.deserialize("<dark_gray>" + Ledger.time(e.at()) + " " + color + plugin.shop().money(e.amount())
                        + " <gray>" + e.type() + " <dark_gray>" + MM.escapeTags(e.detail())));
            }
        });
    }

    private void status(CommandSender s) {
        Monitor.Sample m = plugin.monitor().now();
        s.sendMessage(MM.deserialize("<dark_green><bold>Estado del Survival</bold></dark_green>"));
        s.sendMessage(MM.deserialize("<gray>TPS: <white>" + m.tps() + "</white> · ms por tick: <white>" + m.mspt()
                + "</white> · jugadores: <white>" + m.players()));
        s.sendMessage(MM.deserialize("<gray>Memoria: <white>" + m.memoryMb() + " MB</white> · chunks: <white>" + m.chunks()
                + "</white> · entidades: <white>" + m.entities()));
        s.sendMessage(MM.deserialize("<gray>MariaDB: " + (plugin.db().available() ? "<green>conectada" : "<red>no (solo YAML)")));
    }

    // ------------------------------------------------------------------ spawn

    private void spawn(CommandSender s, String[] args) {
        if (args.length >= 1) {
            if (!s.hasPermission(SPAWN_OTHERS)) {
                plugin.send(s, "no-permission");
                return;
            }
            Player t = Bukkit.getPlayerExact(args[0]);
            if (t == null) {
                plugin.send(s, "player-not-found", "player", args[0]);
                return;
            }
            plugin.teleport(t, plugin.spawn(), "spawn-done");
            plugin.send(s, "spawn-sent", "player", t.getName());
            return;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "usage", "usage", "/spawn <jugador>");
            return;
        }
        plugin.startSpawnTrip(p);
    }

    /** /ns pueblo vista <1-5>: lleva al admin a un punto fijo para hacer las capturas de revisión. */
    private void villageView(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        Village.Placed v = plugin.placedVillage();
        World w = v == null ? null : Bukkit.getWorld(v.world());
        if (w == null) {
            plugin.send(s, "village-not-built");
            return;
        }
        int n;
        try {
            n = Integer.parseInt(args.length >= 3 ? args[2] : "1");
        } catch (NumberFormatException e) {
            n = 0;
        }
        if (n < 1 || n > 5) {
            plugin.send(s, "usage", "usage", "/networksurvival pueblo vista <1-5>");
            return;
        }
        p.teleportAsync(Village.view(w, v, n, plugin.spawn()));
        plugin.send(s, "village-view", "view", String.valueOf(n));
    }

    // ------------------------------------------------------------------ diario, misiones, rankings

    private void auction(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        Auctions a = plugin.auctions();
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "" -> a.open(p, 0);
            case "vender", "sell" -> {
                if (args.length < 2) {
                    plugin.send(s, "usage", "usage", "/subasta vender <precio>");
                } else {
                    a.sell(p, args[1]);
                }
            }
            case "mias", "mis", "mine" -> a.openMine(p);
            case "recoger", "collect" -> a.collect(p);
            default -> plugin.send(s, "usage", "usage", "/subasta [vender <precio>|mias|recoger]");
        }
    }

    private void event(CommandSender s) {
        Events.Event e = plugin.events().current();
        if (e != null) {
            plugin.send(s, "event-now", "event", e.name(), "description", e.description());
        } else {
            plugin.send(s, "event-next", "minutes", String.valueOf(plugin.events().minutesToNext()));
        }
    }

    private void daily(CommandSender s) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        plugin.fun().claimDaily(p);
    }

    private void missions(CommandSender s) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        plugin.fun().open(p);
    }

    private void top(CommandSender s, String which) {
        Fun fun = plugin.fun();
        if (which.isEmpty() && s instanceof Player p && plugin.isBedrock(p)) {
            FunForms.tops(plugin, fun, p);
            return;
        }
        Fun.Top t = fun.top(which.isEmpty() ? "misiones" : which);
        if (t == null) {
            plugin.send(s, "usage", "usage", "/top [misiones|racha|minerales|monstruos]");
            return;
        }
        for (String line : fun.rankingLines(t, 10)) {
            s.sendMessage(MM.deserialize(line));
        }
        if (which.isEmpty()) {
            s.sendMessage(MM.deserialize("<gray>Otros: <yellow>/top racha</yellow>, <yellow>/top minerales</yellow>, "
                    + "<yellow>/top monstruos</yellow>, <yellow>/baltop</yellow> (dinero)"));
        }
    }

    private void setSpawn(CommandSender s) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        plugin.setSpawn(p.getLocation());
        plugin.send(p, "spawn-set");
    }

    // ------------------------------------------------------------------ mina

    private void mine(CommandSender s, String sub) {
        Village.Placed v = plugin.placedVillage();
        Mine.Box b = v == null ? null : v.mine();
        World w = v == null ? null : Bukkit.getWorld(v.world());
        if (b == null || w == null) {
            plugin.send(s, "mine-not-ready");
            return;
        }
        switch (sub) {
            case "", "info" -> mineInfo(s, b);
            case "ir", "tp" -> {
                if (s instanceof Player p) {
                    plugin.startTrip(p, Mine.entrance(w, b), "mine-arrived", "mina");
                } else {
                    plugin.send(s, "only-players");
                }
            }
            default -> plugin.send(s, "usage", "usage", "/mina [ir|info]");
        }
    }

    private void mineInfo(CommandSender s, Mine.Box b) {
        Mine m = plugin.mine();
        long left = m.secondsLeft();
        plugin.send(s, "mine-info", "time", left / 60 + " min " + left % 60 + " s",
                "mined", String.valueOf(m.percentMined(b)), "limit", String.valueOf(m.resetPercent()));
    }

    // ------------------------------------------------------------------ tienda

    private void shop(CommandSender s, String sub) {
        if (sub.equals("precios") || sub.equals("prices") || !(s instanceof Player)) {
            plugin.shop().prices(s);
            return;
        }
        plugin.shop().open((Player) s);
    }

    private void sell(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        if (args.length == 0) {
            plugin.send(p, "sell-usage");
            return;
        }
        Shop shop = plugin.shop();
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "todo", "all" -> shop.sellAll(p);
            case "mano", "hand" -> shop.sellHand(p);
            default -> {
                Shop.Entry e = shop.find(args[0]);
                if (e == null) {
                    plugin.send(p, "shop-unknown", "item", args[0]);
                    return;
                }
                int amount = Integer.MAX_VALUE;
                if (args.length >= 2 && !args[1].equalsIgnoreCase("todo")) {
                    Integer n = parseInt(args[1]);
                    if (n == null || n <= 0) {
                        plugin.send(p, "bad-number", "value", args[1]);
                        return;
                    }
                    amount = n;
                }
                shop.sell(p, e, amount, false);
            }
        }
    }

    // ------------------------------------------------------------------ administración

    /** /ns menu-test: menú de ejemplo de la capa de UI doble (T0.5). */
    private void menuTest(CommandSender s) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        MenuRouter.Kind kind = plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Menú de prueba";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Este menú se escribe una vez y se ve", "como cofre en Java y como formulario en Bedrock.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(
                        new Button("<green>Saludar", Material.SUNFLOWER, List.of("Te manda un saludo."),
                                pl -> plugin.send(pl, "menu-test-hello", "jugador", pl.getName())),
                        new Button("<gold>Mi dinero", Material.GOLD_INGOT, List.of("Muestra tu saldo."),
                                pl -> plugin.send(pl, "menu-test-money", "dinero",
                                        plugin.shop().money(plugin.shop().balance(pl)))),
                        new Button("<aqua>Sonido", Material.NOTE_BLOCK, List.of("Toca una nota."),
                                pl -> pl.playSound(pl.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.2f)));
            }
        });
        plugin.send(s, "menu-test-opened", "tipo", kind == MenuRouter.Kind.FORM ? "formulario (Bedrock)" : "cofre (Java)");
    }

    /** /ns reload <modulo|all> */
    private void reload(CommandSender s, String module) {
        if (module.equals("all") || module.equals("todo")) {
            List<String> failed = plugin.reloadAll();
            if (failed.isEmpty()) {
                plugin.send(s, "reloaded");
            } else {
                plugin.send(s, "reload-failed", "modulos", String.join(", ", failed));
            }
            return;
        }
        switch (plugin.reloadModule(module)) {
            case OK -> plugin.send(s, "reloaded-module", "modulo", module);
            case FAILED -> plugin.send(s, "reload-failed", "modulos", module);
            case UNKNOWN -> plugin.send(s, "reload-unknown", "modulo", module,
                    "lista", String.join(", ", plugin.modules().names()));
        }
    }

    private void admin(CommandSender s, String[] args) {
        if (!s.hasPermission(ADMIN)) {
            plugin.send(s, "no-permission");
            return;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "ayuda";
        switch (sub) {
            case "ayuda", "help" -> adminHelp(s);
            case "info" -> info(s);
            case "menu-test" -> menuTest(s);
            case "dinero" -> plugin.economy().admin(s, args);
            case "voto" -> plugin.votes().command(s, args);
            case "reload", "recargar" -> reload(s, args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "all");
            case "pueblo", "village" -> {
                String what = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
                boolean confirm = args.length >= 3 && args[2].equalsIgnoreCase("confirmar");
                switch (what) {
                    case "confirmar" -> plugin.rebuildVillage(s);
                    case "cancelar", "cancel" -> plugin.send(s, plugin.cancelVillage() ? "village-cancelling" : "village-not-building");
                    case "vista", "view" -> villageView(s, args);
                    case "restaurar", "restore" -> {
                        if (confirm) {
                            plugin.restoreVillage(s);
                        } else {
                            plugin.send(s, "village-restore-confirm");
                        }
                    }
                    default -> plugin.send(s, "village-confirm");
                }
            }
            case "mina", "mine" -> {
                Village.Placed v = plugin.placedVillage();
                Mine.Box b = v == null ? null : v.mine();
                World w = v == null ? null : Bukkit.getWorld(v.world());
                if (b == null || w == null) {
                    plugin.send(s, "mine-not-ready");
                } else if (args.length >= 2 && (args[1].equalsIgnoreCase("reiniciar") || args[1].equalsIgnoreCase("reset"))) {
                    plugin.send(s, plugin.mine().resetNow(w, b) ? "mine-resetting" : "mine-busy");
                } else {
                    mineInfo(s, b);
                }
            }
            case "tienda", "shop" -> adminShop(s, args);
            case "llave", "llaves", "key" -> {
                // /ns llave <jugador> <caja> [cantidad]
                if (args.length < 3) {
                    plugin.send(s, "usage", "usage", "/ns llave <jugador> <caja> [cantidad]");
                    break;
                }
                org.bukkit.OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[1]);
                int n = 1;
                if (args.length >= 4) {
                    try {
                        n = Integer.parseInt(args[3]);
                    } catch (NumberFormatException ex) {
                        n = 0;
                    }
                }
                if (target == null) {
                    plugin.send(s, "player-not-found", "player", args[1]);
                } else if (n == 0 || !plugin.crates().giveKeys(target.getUniqueId(), args[2].toLowerCase(Locale.ROOT), n)) {
                    plugin.send(s, "usage", "usage", "/ns llave <jugador> <" + String.join("|",
                            plugin.crates().all().stream().map(Crates.Crate::id).toList()) + "> [cantidad]");
                } else {
                    plugin.send(s, "crate-keys-given", "count", String.valueOf(n), "crate", args[2], "player", args[1]);
                }
            }
            case "evento", "event" -> {
                String what = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (what.equals("parar") || what.equals("stop")) {
                    plugin.events().end(true);
                    plugin.send(s, "event-stopped");
                } else if (!what.isEmpty() && plugin.events().begin(what)) {
                    plugin.send(s, "event-started", "event", what);
                } else {
                    plugin.send(s, "usage", "usage", "/ns evento <" + String.join("|", plugin.events().ids()) + "|parar>");
                }
            }
            case "setspawn" -> setSpawn(s);
            case "economia", "economía", "eco" -> {
                if (args.length < 2) {
                    plugin.send(s, "usage", "usage", "/ns economia <jugador>");
                    return;
                }
                economy(s, args[1]);
            }
            case "estado", "status" -> status(s);
            case "recursos", "resources" -> {
                String what = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "info";
                if (what.equals("reiniciar") && args.length >= 3 && args[2].equalsIgnoreCase("confirmar")) {
                    s.sendMessage(MM.deserialize(plugin.resources().reset(s) ? "<green>Mundo de recursos reiniciado." : "<red>No se reinició (mira la consola)."));
                } else if (what.equals("reiniciar")) {
                    s.sendMessage(MM.deserialize("<gold>Esto manda a todos los que estén en recursos al spawn y crea un mundo nuevo. Escribe <white>/ns recursos reiniciar confirmar</white>."));
                } else {
                    Resources r = plugin.resources();
                    long left = Math.max(0, r.nextReset() - System.currentTimeMillis());
                    s.sendMessage(MM.deserialize("<gray>Mundo de recursos: " + (r.world() == null ? "<red>no cargado" : "<white>" + r.world().getName()
                            + "</white> · próximo reinicio en <white>" + (left / 3_600_000L) + " h " + (left / 60_000L % 60) + " min")));
                }
            }
            case "npc", "npcs" -> npc(s, args);
            case "koth" -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("parar")) {
                    boolean was = plugin.koth().running();
                    plugin.koth().stop();
                    plugin.koth().start();
                    s.sendMessage(MM.deserialize(was ? "<green>KOTH terminado sin ganador." : "<gray>No había KOTH."));
                } else {
                    String why = plugin.koth().begin(true);
                    s.sendMessage(MM.deserialize(why == null ? "<green>KOTH en camino (mira el aviso en el chat)." : "<red>No se pudo: " + why + "."));
                }
            }
            case "cosmetico", "cosmético" -> {
                if (args.length < 3) {
                    s.sendMessage(MM.deserialize("<gray>Uso: /ns cosmetico <jugador> <id> · ids: " + String.join(", ", plugin.cosmetics().ids(null))));
                    break;
                }
                org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(args[1]);
                String id = args[2].toLowerCase(Locale.ROOT);
                if (op == null || plugin.cosmetics().cosmetic(id) == null) {
                    s.sendMessage(MM.deserialize("<red>Jugador desconocido o cosmético que no está en cosmeticos.lista."));
                    break;
                }
                plugin.cosmetics().grant(op.getUniqueId(), id, "EVENTO", isNew -> s.sendMessage(MM.deserialize(isNew == null
                        ? "<red>No se pudo (¿base de datos?)." : isNew ? "<green>Cosmético dado." : "<gray>Ya lo tenía.")));
            }
            case "booster" -> {
                if (args.length < 3) {
                    s.sendMessage(MM.deserialize("<gray>Uso: /ns booster <jugador> <XP_HABILIDADES|ESENCIA> [minutos]"));
                    break;
                }
                org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(args[1]);
                String type = args[2].toUpperCase(Locale.ROOT);
                if (op == null || !Boosters.TYPES.contains(type)) {
                    s.sendMessage(MM.deserialize("<red>Jugador desconocido o tipo no válido (XP_HABILIDADES, ESENCIA)."));
                    break;
                }
                int minutes;
                try {
                    minutes = args.length >= 4 ? Integer.parseInt(args[3]) : plugin.boosters().defaultMinutes(type);
                } catch (NumberFormatException e) {
                    minutes = plugin.boosters().defaultMinutes(type);
                }
                plugin.boosters().give(op.getUniqueId(), type, Math.max(1, Math.min(600, minutes)), id -> s.sendMessage(MM.deserialize(id == null
                        ? "<red>No se pudo encolar (¿base de datos?)." : "<green>Booster encolado (#" + id + ").")));
            }
            case "desafio", "desafío" -> {
                String what = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (!what.startsWith("w") && !what.startsWith("g")) {
                    s.sendMessage(MM.deserialize("<gray>Uso: /ns desafio wither|guardian"));
                    break;
                }
                String why = plugin.remix().force(what);
                s.sendMessage(MM.deserialize(why != null ? "<red>No se pudo: " + why + "."
                        : what.startsWith("g") ? "<green>Ciudad Antigua abierta 60 min (/mazmorra entrar ciudad-antigua)."
                        : "<green>Wither de Raíces: arena abierta, empieza en 1 min (/desafio unirse)."));
            }
            case "reliquia" -> {
                if (args.length < 3 || plugin.relics() == null) {
                    s.sendMessage(MM.deserialize("<gray>Uso: /ns reliquia <jugador> <runa> · runas: "
                            + (plugin.relics() == null ? "-" : String.join(", ", plugin.relics().ids()))));
                    break;
                }
                String why = plugin.relics().adminGive(args[1], args[2]);
                s.sendMessage(MM.deserialize(why == null ? "<green>Reliquia dada." : "<red>No se pudo: " + why + "."));
            }
            case "raid" -> {
                String why = plugin.raid() == null ? "la raid no está cargada" : plugin.raid().force();
                s.sendMessage(MM.deserialize(why != null ? "<red>No se pudo: " + why + "."
                        : "<green>Raid de temporada abierta (sin mínimo de jugadores): empieza en 1 min (/raid unirse)."));
            }
            case "gaceta" -> {
                plugin.gazette().publish(java.time.LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)), true);
                s.sendMessage(MM.deserialize("<green>Armando la Gaceta de la semana pasada (sale en el chat al terminar)."));
            }
            case "jefe", "boss" -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("mundo")) {
                    String id = plugin.bosses().worldBoss(true);
                    s.sendMessage(MM.deserialize(id == null ? "<red>No hay mundo de recursos o jefe-mundo.jefes está vacío."
                            : "<green>Jefe del mundo en camino: <white>" + id + "</white> (mira el aviso en el chat)."));
                } else if (args.length < 2 || !plugin.bosses().ids().contains(args[1].toLowerCase(Locale.ROOT))) {
                    s.sendMessage(MM.deserialize("<gray>Jefes: <white>" + String.join(", ", plugin.bosses().ids())
                            + "</white> · <white>/ns jefe <id></white> (en el juego)"));
                } else if (!(s instanceof Player p)) {
                    plugin.send(s, "only-players");
                } else {
                    Location at = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(5));
                    boolean ok = plugin.bosses().spawn(args[1].toLowerCase(Locale.ROOT), at, null) != null;
                    s.sendMessage(MM.deserialize(ok ? "<green>Jefe invocado." : "<red>No se pudo invocar (mira la consola)."));
                }
            }
            default -> {
                plugin.send(s, "unknown-subcommand", "sub", args[0]);
                adminHelp(s);
            }
        }
    }

    private void npc(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "lista";
        Npcs npcs = plugin.npcs();
        switch (sub) {
            case "crear" -> {
                if (!(s instanceof Player p)) {
                    plugin.send(s, "only-players");
                } else if (args.length < 4 || !args[2].matches("[a-z0-9_-]{1,32}")) {
                    plugin.send(s, "usage", "usage", "/ns npc crear <id> <comando…>");
                } else {
                    String command = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length));
                    if (command.startsWith("/")) {
                        command = command.substring(1);
                    }
                    String name = "<green>" + Character.toUpperCase(args[2].charAt(0)) + args[2].substring(1);
                    npcs.create(p, args[2], command, name);
                    s.sendMessage(MM.deserialize("<green>NPC <white>" + args[2] + "</white> creado: abre <white>/" + command
                            + "</white>. Cambia el nombre en config.yml (npcs." + args[2] + ".nombre) y usa /ns reload."));
                }
            }
            case "quitar", "borrar" -> {
                if (args.length < 3) {
                    plugin.send(s, "usage", "usage", "/ns npc quitar <id>");
                } else {
                    s.sendMessage(MM.deserialize(npcs.remove(args[2]) ? "<green>NPC quitado." : "<red>No existe ese NPC."));
                }
            }
            default -> s.sendMessage(MM.deserialize("<gray>NPC: <white>" + (npcs.ids().isEmpty() ? "ninguno" : String.join(", ", npcs.ids()))));
        }
    }

    private void adminShop(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        Shop shop = plugin.shop();
        if (sub.equals("precio") && args.length == 5) {
            Material m = Material.matchMaterial(args[2]);
            Double buy = parseDouble(args[3]);
            Double sell = parseDouble(args[4]);
            if (m == null || !m.isItem() || m.isAir()) {
                plugin.send(s, "shop-unknown", "item", args[2]);
            } else if (buy == null || sell == null || buy < 0 || sell < 0) {
                plugin.send(s, "bad-number", "value", buy == null || buy < 0 ? args[3] : args[4]);
            } else if (buy > 0 && sell > buy) {
                plugin.send(s, "shop-sell-above-buy");
            } else {
                shop.setPrice(m, buy, sell);
                plugin.send(s, "shop-price-set", "item", m.getKey().getKey(), "buy", shop.money(buy), "sell", shop.money(sell));
            }
        } else if (sub.equals("quitar") && args.length == 3) {
            Material m = Material.matchMaterial(args[2]);
            if (m != null && shop.remove(m)) {
                plugin.send(s, "shop-removed", "item", m.getKey().getKey());
            } else {
                plugin.send(s, "shop-unknown", "item", args[2]);
            }
        } else if (sub.equals("precios") || sub.isEmpty()) {
            shop.prices(s);
        } else {
            plugin.send(s, "usage", "usage", "/ns tienda precio <item> <compra> <venta> | quitar <item> | precios");
        }
    }

    private void info(CommandSender s) {
        Village.Placed v = plugin.placedVillage();
        s.sendMessage(MM.deserialize("<color:#4A8B5C><bold>❀ NetworkSurvival</bold></color> <gray>v"
                + plugin.getPluginMeta().getVersion()));
        if (v == null) {
            s.sendMessage(MM.deserialize(plugin.villageBuilding() ? "<gray>Pueblo: <yellow>construyéndose" : "<gray>Pueblo: <red>sin construir"));
        } else {
            s.sendMessage(MM.deserialize("<gray>Pueblo: <white>" + v.world() + " " + v.cx() + ", " + v.ground() + ", " + v.cz()
                    + " <dark_gray>· <gray>bioma <white>" + plugin.getConfig().getString("village.biome", "sin cambiar")
                    + " <dark_gray>· <gray>radio <white>" + v.radius()));
            Mine.Box b = v.mine();
            if (b != null) {
                Mine m = plugin.mine();
                long left = m.secondsLeft();
                s.sendMessage(MM.deserialize("<gray>Mina: <white>" + m.percentMined(b) + "% minado <dark_gray>· <gray>reinicio en <white>"
                        + left / 60 + " min " + left % 60 + " s"));
            }
        }
        Location sp = plugin.spawn();
        s.sendMessage(MM.deserialize("<gray>Spawn: <white>" + sp.getWorld().getName() + " " + sp.getBlockX() + ", "
                + sp.getBlockY() + ", " + sp.getBlockZ()));
        s.sendMessage(MM.deserialize("<gray>Economía: " + (plugin.shop().hasEconomy() ? "<green>" : "<red>")
                + plugin.shop().economyName() + " <dark_gray>· <gray>tienda <white>" + plugin.shop().entries().size() + " objetos"));
        s.sendMessage(MM.deserialize("<gray>Bedrock (formularios): " + (Bukkit.getPluginManager().isPluginEnabled("floodgate")
                ? "<green>sí" : "<red>no, falta Floodgate")));
        s.sendMessage(MM.deserialize("<gray>GriefPrevention: " + (Bukkit.getPluginManager().isPluginEnabled("GriefPrevention")
                ? "<green>sí (no se reclama terreno en el pueblo)" : "<red>no")));
    }

    // ------------------------------------------------------------------ autocompletado

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> options = new ArrayList<>();
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        switch (name) {
            case "subasta" -> {
                if (args.length == 1) {
                    options.addAll(Auctions.subcommands());
                } else if (args.length == 2 && args[0].equalsIgnoreCase("vender")) {
                    options.add("<precio>");
                }
            }
            case "banco" -> {
                if (args.length == 1) {
                    options.addAll(List.of("depositar", "retirar"));
                } else if (args.length == 2) {
                    options.addAll(List.of("100", "1000", "todo"));
                }
            }
            case "top" -> {
                if (args.length == 1) {
                    plugin.fun().tops().forEach(t -> options.add(t.id()));
                }
            }
            case "spawn" -> {
                if (args.length == 1 && s.hasPermission(SPAWN_OTHERS)) {
                    Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
                }
            }
            case "mina" -> {
                if (args.length == 1) {
                    options.addAll(List.of("ir", "info"));
                }
            }
            case "tienda" -> {
                if (args.length == 1) {
                    options.add("precios");
                }
            }
            case "vender" -> {
                if (args.length == 1) {
                    options.addAll(List.of("todo", "mano"));
                    options.addAll(plugin.shop().ids());
                } else if (args.length == 2 && plugin.shop().find(args[0]) != null) {
                    options.addAll(List.of("1", "16", "32", "64", "todo"));
                }
            }
            case "networksurvival" -> {
                if (!s.hasPermission(ADMIN)) {
                    break;
                }
                if (args.length == 1) {
                    options.addAll(List.of("ayuda", "info", "reload", "menu-test", "dinero", "voto", "pueblo", "mina", "tienda", "evento", "llave", "setspawn",
                            "economia", "estado", "recursos", "npc", "jefe", "koth", "gaceta", "desafio", "raid", "reliquia", "booster", "cosmetico"));
                } else if (args.length == 2) {
                    switch (args[0].toLowerCase(Locale.ROOT)) {
                        case "pueblo" -> options.addAll(List.of("confirmar", "cancelar", "restaurar", "vista"));
                        case "mina" -> options.addAll(List.of("reiniciar", "info"));
                        case "llave" -> Bukkit.getOnlinePlayers().forEach(pl -> options.add(pl.getName()));
                        case "evento" -> {
                            options.addAll(plugin.events().ids());
                            options.add("parar");
                        }
                        case "tienda" -> options.addAll(List.of("precio", "quitar", "precios"));
                        case "npc" -> options.addAll(List.of("crear", "quitar", "lista"));
                        case "jefe" -> {
                            options.addAll(plugin.bosses().ids());
                            options.add("mundo");
                        }
                        case "dinero" -> options.addAll(List.of("dar", "quitar", "poner"));
                        case "koth" -> options.addAll(List.of("iniciar", "parar"));
                        case "desafio" -> options.addAll(List.of("wither", "guardian"));
                        case "reload", "recargar" -> {
                            options.add("all");
                            options.addAll(plugin.modules().names());
                        }
                        default -> { }
                    }
                } else if (args.length == 3 && args[0].equalsIgnoreCase("npc") && args[1].equalsIgnoreCase("quitar")) {
                    options.addAll(plugin.npcs().ids());
                } else if (args.length == 3 && args[0].equalsIgnoreCase("llave")) {
                    plugin.crates().all().forEach(c -> options.add(c.id()));
                } else if (args.length == 3 && args[0].equalsIgnoreCase("pueblo") && args[1].equalsIgnoreCase("restaurar")) {
                    options.add("confirmar");
                } else if (args.length == 3 && args[0].equalsIgnoreCase("pueblo") && args[1].equalsIgnoreCase("vista")) {
                    options.addAll(List.of("1", "2", "3", "4", "5"));
                } else if (args.length == 3 && args[0].equalsIgnoreCase("tienda")) {
                    if (args[1].equalsIgnoreCase("quitar")) {
                        options.addAll(plugin.shop().ids());
                    } else if (args[1].equalsIgnoreCase("precio")) {
                        String start = args[2].toLowerCase(Locale.ROOT);
                        for (Material m : Material.values()) {
                            String id = m.getKey().getKey();
                            if (m.isItem() && !m.isAir() && !m.isLegacy() && id.startsWith(start) && options.size() < 60) {
                                options.add(id);
                            }
                        }
                    }
                } else if (args.length == 4 && args[0].equalsIgnoreCase("tienda") && args[1].equalsIgnoreCase("precio")) {
                    options.add("<compra>");
                } else if (args.length == 5 && args[0].equalsIgnoreCase("tienda") && args[1].equalsIgnoreCase("precio")) {
                    options.add("<venta>");
                }
            }
            default -> { }
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last) && !o.startsWith("<"));
        return options;
    }

    // ------------------------------------------------------------------ números

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDouble(String s) {
        try {
            double d = Double.parseDouble(s.replace(',', '.'));
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
