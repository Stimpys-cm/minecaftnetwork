package com.minecaftnetwork.lobby;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** /lobby, /build y /spawn. */
public final class LobbyCommand implements CommandExecutor, TabCompleter {

    private final NetworkLobby plugin;

    public LobbyCommand(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase()) {
            case "spawn" -> {
                if (sender instanceof Player p) {
                    plugin.parkour().leave(p, false);
                    plugin.toSpawn(p);
                    Msg.send(p, "spawn");
                }
                return true;
            }
            case "build" -> {
                if (sender instanceof Player p) {
                    Msg.send(p, plugin.toggleBuild(p) ? "build-on" : "build-off");
                }
                return true;
            }
            case "fly" -> {
                if (sender instanceof Player p) {
                    Msg.send(p, plugin.toggleFly(p) ? "fly-on" : "fly-off");
                }
                return true;
            }
            case "recompensa" -> {
                if (sender instanceof Player p) {
                    plugin.rewards().claim(p);
                }
                return true;
            }
            case "cajas" -> {
                if (sender instanceof Player p) {
                    plugin.boxes().openMenu(p);
                }
                return true;
            }
            case "misiones" -> {
                if (sender instanceof Player p) {
                    if (label.equalsIgnoreCase("logros")
                            || (args.length > 0 && (args[0].equalsIgnoreCase("logros") || args[0].equalsIgnoreCase("achievements")))) {
                        plugin.achievements().open(p);
                    } else {
                        plugin.missions().open(p);
                    }
                }
                return true;
            }
            case "guia" -> {
                if (sender instanceof Player p) {
                    if (args.length > 0 && (args[0].equalsIgnoreCase("saltar") || args[0].equalsIgnoreCase("skip"))) {
                        if (plugin.tutorial().isRunning(p) || !plugin.prefs().get(p.getUniqueId()).tutorialDone) {
                            plugin.tutorial().finish(p, true);
                        }
                    } else if (!plugin.tutorial().enabled()) {
                        Msg.send(p, "tutorial-disabled");
                    } else {
                        plugin.tutorial().start(p);
                    }
                }
                return true;
            }
            default -> {
                return lobby(sender, args);
            }
        }
    }

    private boolean lobby(CommandSender s, String[] a) {
        // Jugadores sin permiso de administración: /lobby (o /hub desde el proxy) los lleva al spawn.
        if (!s.hasPermission("networklobby.admin")) {
            if (s instanceof Player p) {
                plugin.parkour().leave(p, false);
                plugin.toSpawn(p);
                Msg.send(p, "spawn");
            }
            return true;
        }
        if (a.length == 0) {
            help(s);
            return true;
        }
        Player p = s instanceof Player pl ? pl : null;
        switch (a[0].toLowerCase()) {
            case "reload" -> {
                plugin.loadSettings();
                plugin.data().load(plugin.world());
                plugin.npcs().spawnAll();
                plugin.infoHolograms().spawnAll();
                plugin.rewards().spawnNpc();
                plugin.boxes().spawnNpc();
                plugin.leaderboards().spawnAll();
                plugin.parkour().refreshBoard();
                plugin.christmas().apply();
                s.sendMessage(Msg.MM.deserialize("<green>NetworkLobby recargado."));
            }
            case "build", "buildmap" -> {
                // protege lo construido a mano: pide confirmación
                if (a.length < 2 || !a[1].equalsIgnoreCase("confirm")) {
                    boolean custom = new File(plugin.getDataFolder(), "lobby.mcnmap").exists();
                    Msg.send(s, "build-confirm", "source", custom ? "tu versión guardada (lobby save)" : "el mapa de fábrica");
                    return true;
                }
                buildMap(s);
            }
            case "save" -> LobbySaver.save(plugin, s);
            case "setspawn" -> {
                if (p == null) {
                    return true;
                }
                plugin.data().spawn = p.getLocation();
                plugin.data().save();
                Msg.send(p, "spawn-set");
            }
            case "npc" -> npc(s, p, a);
            case "top" -> top(s, p, a);
            case "petalos", "pétalos" -> petals(s, a);
            case "recompensa" -> rewardNpc(s, p, a);
            case "cajas" -> boxes(s, p, a);
            case "navidad", "christmas" -> plugin.christmas().command(s, p, a);
            case "parkour" -> parkour(s, p, a);
            case "tp" -> {
                if (p != null) {
                    plugin.toSpawn(p);
                }
            }
            default -> help(s);
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage(Msg.MM.deserialize("""
                <gold><bold>NetworkLobby</bold></gold>
                <yellow>/lobby save</yellow> <gray>guarda el lobby como está ahora (lo construido a mano)
                <yellow>/lobby build confirm</yellow> <gray>reconstruye el lobby desde la última versión guardada
                <yellow>/lobby setspawn</yellow> <gray>guarda el spawn donde estás
                <yellow>/lobby npc add <modo> [skin]</yellow> <gray>/ <yellow>npc remove</yellow> <gray>/ <yellow>npc list</yellow>
                <yellow>/lobby parkour regenerate</yellow> <gray>cambia la pista ya
                <yellow>/lobby parkour start|checkpoint|end|leaderboard|clear</yellow>
                <yellow>/lobby top <racha|pvp|petalos> [quitar]</yellow> <gray>holograma del top donde estás
                <yellow>/lobby recompensa npc [quitar]</yellow> <gray>pone el NPC de la recompensa diaria donde estás
                <yellow>/lobby petalos <jugador> <cantidad></yellow> <gray>da (o quita con -) pétalos
                <yellow>/lobby cajas <jugador> <cantidad></yellow> <gray>da (o quita con -) cajas misteriosas
                <yellow>/lobby cajas npc [quitar]</yellow> <gray>pone el NPC de las cajas donde estás
                <yellow>/lobby navidad [on|off|auto]</yellow> <gray>estado del evento o encenderlo/apagarlo
                <yellow>/lobby navidad regalos</yellow> <gray>lista de regalos escondidos (clic para ir)
                <yellow>/lobby navidad regalo agregar|quitar</yellow> <gray>pone o quita un regalo donde estás
                <yellow>/lobby navidad recolocar</yellow> <gray>vuelve a poner la decoración (tras cambiar el mapa)
                <yellow>/lobby reload</yellow> <gray>recarga config.yml y data.yml
                <yellow>/build</yellow> <gray>activa/desactiva romper y construir (modo creativo)
                <yellow>/fly</yellow> <gray>activa/desactiva el vuelo"""));
    }

    private void buildMap(CommandSender s) {
        if (plugin.isPasting()) {
            return;
        }
        File custom = new File(plugin.getDataFolder(), "lobby.mcnmap");
        try (InputStream in = custom.exists() ? new FileInputStream(custom) : plugin.getResource("map/lobby.mcnmap")) {
            if (in == null) {
                Msg.send(s, "no-map");
                return;
            }
            MapPaster.MapFile map = MapPaster.read(in, plugin.getLogger());
            plugin.npcs().despawnAll();
            plugin.christmas().suspend();
            MapPaster.paste(plugin, plugin.world(), map, s, () -> {
                MapPaster.applyMarkers(plugin, plugin.world(), map.markers());
                plugin.npcs().spawnAll();
                plugin.christmas().resume();
                if (plugin.course().enabled()) {
                    plugin.course().regenerate(false);
                }
                plugin.parkour().refreshBoard();
                for (Player online : plugin.world().getPlayers()) {
                    plugin.toSpawn(online);
                }
                Msg.send(s, "map-done");
            });
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("No se pudo leer el mapa: " + e);
            s.sendMessage(Msg.MM.deserialize("<red>No se pudo leer el mapa: " + e.getMessage()));
        }
    }

    private void npc(CommandSender s, Player p, String[] a) {
        if (a.length < 2) {
            help(s);
            return;
        }
        switch (a[1].toLowerCase()) {
            case "add" -> {
                if (p == null || a.length < 3) {
                    help(s);
                    return;
                }
                Mode m = plugin.mode(a[2]);
                if (m == null) {
                    Msg.send(p, "unknown-mode", "mode", a[2]);
                    return;
                }
                Location l = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
                l.setYaw(p.getLocation().getYaw());
                plugin.data().npcs.add(new LobbyData.Npc(m.id(), l, a.length > 3 ? a[3] : null));
                plugin.data().save();
                plugin.npcs().spawnAll();
                Msg.send(p, "npc-added", "mode", m.id());
            }
            case "remove" -> {
                if (p == null) {
                    return;
                }
                LobbyData.Npc n = plugin.npcs().nearest(p.getLocation(), 3);
                if (n == null) {
                    Msg.send(p, "npc-none");
                    return;
                }
                plugin.data().npcs.remove(n);
                plugin.data().save();
                plugin.npcs().spawnAll();
                Msg.send(p, "npc-removed");
            }
            case "list" -> {
                for (LobbyData.Npc n : plugin.data().npcs) {
                    s.sendMessage(Msg.MM.deserialize("<yellow>" + n.mode() + " <gray>" + LobbyData.write(n.location())));
                }
            }
            default -> help(s);
        }
    }

    private void top(CommandSender s, Player p, String[] a) {
        Leaderboards.Type t = a.length > 1 ? Leaderboards.type(a[1]) : null;
        if (p == null || t == null) {
            s.sendMessage(Msg.MM.deserialize("<gray>Uso: <yellow>/lobby top <racha|pvp|petalos> [quitar]"));
            return;
        }
        boolean remove = a.length > 2 && (a[2].equalsIgnoreCase("quitar") || a[2].equalsIgnoreCase("remove"));
        plugin.leaderboards().place(t, remove ? null : p.getLocation().add(0, 2.4, 0));
        Msg.send(p, remove ? "top-removed" : "top-placed", "type", t.id());
    }

    private void rewardNpc(CommandSender s, Player p, String[] a) {
        if (p == null || a.length < 2 || !a[1].equalsIgnoreCase("npc")) {
            s.sendMessage(Msg.MM.deserialize("<gray>Uso: <yellow>/lobby recompensa npc [quitar]"));
            return;
        }
        boolean remove = a.length > 2 && (a[2].equalsIgnoreCase("quitar") || a[2].equalsIgnoreCase("remove"));
        Location l = p.getLocation();
        plugin.getConfig().set("rewards.npc.location", remove ? "" : String.format(java.util.Locale.ROOT,
                "%.1f,%.1f,%.1f,%.0f", l.getBlockX() + 0.5, (double) l.getBlockY(), l.getBlockZ() + 0.5, l.getYaw()));
        plugin.saveConfig();
        plugin.rewards().spawnNpc();
        Msg.send(p, remove ? "reward-npc-removed" : "reward-npc-placed");
    }

    /** /lobby cajas <jugador> <n> o /lobby cajas npc [quitar]. */
    private void boxes(CommandSender s, Player p, String[] a) {
        if (a.length >= 2 && a[1].equalsIgnoreCase("npc")) {
            if (p == null) {
                return;
            }
            boolean remove = a.length > 2 && (a[2].equalsIgnoreCase("quitar") || a[2].equalsIgnoreCase("remove"));
            Location l = p.getLocation();
            plugin.getConfig().set("boxes.npc.location", remove ? "" : String.format(java.util.Locale.ROOT,
                    "%.1f,%.1f,%.1f,%.0f", l.getBlockX() + 0.5, (double) l.getBlockY(), l.getBlockZ() + 0.5, l.getYaw()));
            plugin.saveConfig();
            plugin.boxes().spawnNpc();
            Msg.send(p, remove ? "box-npc-removed" : "box-npc-placed");
            return;
        }
        if (a.length < 3) {
            s.sendMessage(Msg.MM.deserialize("<gray>Uso: <yellow>/lobby cajas <jugador> <cantidad></yellow> <gray>o <yellow>/lobby cajas npc [quitar]"));
            return;
        }
        Player target = org.bukkit.Bukkit.getPlayerExact(a[1]);
        org.bukkit.OfflinePlayer off = target != null ? target : org.bukkit.Bukkit.getOfflinePlayerIfCached(a[1]);
        if (off == null) {
            s.sendMessage(Msg.MM.deserialize("<red>No conozco a " + a[1] + "."));
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(a[2]);
        } catch (NumberFormatException e) {
            s.sendMessage(Msg.MM.deserialize("<red>Cantidad no válida."));
            return;
        }
        if (target != null) {
            plugin.boxes().give(target, amount, true);
        } else {
            PlayerPrefs.Prefs pr = plugin.prefs().get(off.getUniqueId());
            pr.boxes = Math.max(0, pr.boxes + amount);
            plugin.prefs().changed();
        }
        s.sendMessage(Msg.MM.deserialize("<green>" + off.getName() + " tiene ahora "
                + plugin.prefs().get(off.getUniqueId()).boxes + " cajas misteriosas."));
    }

    private void petals(CommandSender s, String[] a) {
        if (a.length < 3) {
            s.sendMessage(Msg.MM.deserialize("<gray>Uso: <yellow>/lobby petalos <jugador> <cantidad>"));
            return;
        }
        org.bukkit.OfflinePlayer target = org.bukkit.Bukkit.getOfflinePlayerIfCached(a[1]);
        if (target == null) {
            Player online = org.bukkit.Bukkit.getPlayerExact(a[1]);
            target = online;
        }
        if (target == null) {
            s.sendMessage(Msg.MM.deserialize("<red>No conozco a " + a[1] + "."));
            return;
        }
        long amount;
        try {
            amount = Long.parseLong(a[2]);
        } catch (NumberFormatException e) {
            s.sendMessage(Msg.MM.deserialize("<red>Cantidad no válida."));
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(target.getUniqueId());
        pr.petals = Math.max(0, pr.petals + amount);
        if (amount > 0) {
            pr.petalsEarned += amount;
        }
        if (target.getName() != null) {
            pr.name = target.getName();
        }
        plugin.prefs().changed();
        s.sendMessage(Msg.MM.deserialize("<green>" + target.getName() + " tiene ahora " + pr.petals + " pétalos."));
    }

    private void parkour(CommandSender s, Player p, String[] a) {
        if (p == null || a.length < 2) {
            help(s);
            return;
        }
        Location here = p.getLocation().getBlock().getLocation();
        here.setYaw(p.getLocation().getYaw());
        LobbyData d = plugin.data();
        if (a[1].equalsIgnoreCase("regenerate") || a[1].equalsIgnoreCase("nueva")) {
            Msg.send(p, plugin.course().regenerate(true) ? "parkour-regenerated" : "parkour-not-set");
            return;
        }
        switch (a[1].toLowerCase()) {
            case "start" -> d.parkourStart = here;
            case "checkpoint" -> d.checkpoints.add(here);
            case "end" -> d.parkourEnd = here;
            case "leaderboard" -> d.leaderboard = p.getLocation().add(0, 2.5, 0);
            case "clear" -> d.checkpoints.clear();
            default -> {
                help(s);
                return;
            }
        }
        d.save();
        plugin.parkour().refreshBoard();
        Msg.send(p, "parkour-set", "what", a[1]);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        if (c.getName().equalsIgnoreCase("guia")) {
            return a.length == 1 ? List.of("saltar") : List.of();
        }
        if (c.getName().equalsIgnoreCase("misiones")) {
            return a.length == 1 ? List.of("logros") : List.of();
        }
        if (!c.getName().equalsIgnoreCase("lobby") || !s.hasPermission("networklobby.admin")) {
            return List.of();
        }
        if (a.length == 1) {
            return List.of("save", "build", "setspawn", "npc", "parkour", "top", "recompensa", "petalos", "cajas", "navidad", "reload", "tp");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("cajas")) {
            List<String> out = new java.util.ArrayList<>(List.of("npc"));
            plugin.getServer().getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
            return out;
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("cajas") && a[1].equalsIgnoreCase("npc")) {
            return List.of("quitar");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("navidad")) {
            return List.of("on", "off", "auto", "regalos", "regalo", "recolocar");
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("navidad") && a[1].equalsIgnoreCase("regalo")) {
            return List.of("agregar", "quitar");
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("navidad") && a[1].equalsIgnoreCase("ir")) {
            return plugin.christmas().spotsForTab();
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("build")) {
            return List.of("confirm");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("npc")) {
            return List.of("add", "remove", "list");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("top")) {
            return Leaderboards.TYPES.stream().map(Leaderboards.Type::id).toList();
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("top")) {
            return List.of("quitar");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("recompensa")) {
            return List.of("npc");
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("recompensa")) {
            return List.of("quitar");
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("petalos")) {
            return null;
        }
        if (a.length == 2 && a[0].equalsIgnoreCase("parkour")) {
            return List.of("regenerate", "start", "checkpoint", "end", "leaderboard", "clear");
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("npc") && a[1].equalsIgnoreCase("add")) {
            return plugin.modes().stream().map(Mode::id).toList();
        }
        return List.of();
    }
}
