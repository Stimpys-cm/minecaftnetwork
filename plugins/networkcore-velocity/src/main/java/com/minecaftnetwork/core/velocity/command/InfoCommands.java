package com.minecaftnetwork.core.velocity.command;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.network.ServerStatus;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** /discord, /web, /tienda, /reglas, /ayuda (desde config.json), /online y /ping. */
public final class InfoCommands {

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final ServerStatus status;
    private final Set<String> registered = new HashSet<>();

    public InfoCommands(ProxyServer proxy, ConfigManager configs, ChatService chat, ServerStatus status) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.status = status;
    }

    public void register(CommandManager cm, Object plugin) {
        for (CoreConfig.InfoCommand info : configs.get().infoCommands) {
            if (info.name == null || info.name.isBlank() || registered.contains(info.name)) {
                continue;
            }
            String name = info.name.toLowerCase();
            registered.add(name);
            String[] aliases = info.aliases.stream().map(String::toLowerCase).toArray(String[]::new);
            cm.register(cm.metaBuilder(name).aliases(aliases).plugin(plugin).build(), new SimpleCommand() {
                @Override
                public void execute(Invocation inv) {
                    show(inv, name);
                }

                /** false = Velocity manda el comando al servidor del jugador (ver backendCommands). */
                @Override
                public boolean hasPermission(Invocation inv) {
                    return !passToBackend(inv);
                }
            });
        }
        proxy.getEventManager().register(plugin, this);
        cm.register(cm.metaBuilder("online").aliases("jugadores", "lista").plugin(plugin).build(), new Online());
        cm.register(cm.metaBuilder("ping").plugin(plugin).build(), new Ping());
    }

    private boolean passToBackend(SimpleCommand.Invocation inv) {
        return inv.source() instanceof Player p && passToBackend(p, inv.alias());
    }

    private boolean passToBackend(Player p, String alias) {
        if (configs.get().backendCommands == null) {
            return false;
        }
        String server = p.getCurrentServer().map(c -> c.getServerInfo().getName().toLowerCase()).orElse("");
        List<String> list = configs.get().backendCommands.get(server);
        return list != null && list.stream().anyMatch(c -> c.equalsIgnoreCase(alias));
    }

    /**
     * Con argumentos ("/tienda precios") negar el permiso no basta: Velocity no encuentra el nodo y responde
     * "Incorrect argument" sin mandarlo al servidor. Aquí se manda directo al servidor del jugador.
     */
    @Subscribe
    public void onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player p) || !event.getResult().isAllowed()) {
            return;
        }
        String cmd = event.getCommand().strip();
        int space = cmd.indexOf(' ');
        String alias = (space < 0 ? cmd : cmd.substring(0, space)).toLowerCase();
        if (passToBackend(p, alias)) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
        }
    }

    /** Lee las líneas en cada uso: /networkcore reload cambia el texto sin reiniciar. */
    private void show(SimpleCommand.Invocation inv, String name) {
        Optional<CoreConfig.InfoCommand> info = configs.get().infoCommands.stream()
                .filter(i -> name.equalsIgnoreCase(i.name)).findFirst();
        if (info.isEmpty()) {
            return;
        }
        for (String line : info.get().lines) {
            inv.source().sendMessage(Text.MM.deserialize(chat.fillNetwork(line)));
        }
    }

    private final class Online implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            chat.send(inv.source(), "online-header", "count", String.valueOf(proxy.getPlayerCount()));
            for (RegisteredServer server : proxy.getAllServers()) {
                String name = server.getServerInfo().getName();
                List<String> names = server.getPlayersConnected().stream()
                        .map(Player::getUsername)
                        .sorted(Comparator.comparing(String::toLowerCase))
                        .collect(Collectors.toList());
                if (!status.isOnline(name)) {
                    inv.source().sendMessage(Text.mm(chat.rawMessage("online-line-offline"),
                            "server", chat.prettyServer(name)));
                    continue;
                }
                inv.source().sendMessage(Text.mm(chat.rawMessage("online-line"),
                        "server", chat.prettyServer(name),
                        "count", String.valueOf(names.size()),
                        "players", names.isEmpty() ? "-" : String.join(", ", names)));
            }
        }
    }

    private final class Ping extends BaseCommand {
        Ping() {
            super(InfoCommands.this.proxy);
        }

        @Override
        public void execute(Invocation inv) {
            String[] a = inv.arguments();
            Player target;
            if (a.length > 0) {
                Optional<Player> found = proxy.getPlayer(a[0]);
                if (found.isEmpty()) {
                    chat.send(inv.source(), "player-not-found", "target", a[0]);
                    return;
                }
                target = found.get();
            } else if (inv.source() instanceof Player p) {
                target = p;
            } else {
                chat.send(inv.source(), "player-only");
                return;
            }
            long ping = target.getPing();
            String color = ping < 0 ? "<gray>" : ping <= 80 ? "<green>" : ping <= 150 ? "<yellow>" : "<red>";
            String key = target == inv.source() ? "ping-self" : "ping-other";
            inv.source().sendMessage(chat.msg(key, "target", target.getUsername()).append(
                    Text.MM.deserialize(color + (ping < 0 ? "?" : ping + "ms"))));
        }
    }
}
