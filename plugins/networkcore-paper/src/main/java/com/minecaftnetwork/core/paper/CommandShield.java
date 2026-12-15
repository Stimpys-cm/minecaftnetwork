package com.minecaftnetwork.core.paper;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;

/**
 * Los jugadores no ven ni pueden usar los comandos que enseñan mucha información del servidor (/?, /help, /plugins,
 * /version y los de espacio de nombres como /minecraft:help): ni al escribirlos ni en la lista de sugerencias.
 * El staff (permiso networksurvival.staff, networkcore.commandshield.bypass u OP) los conserva.
 */
final class CommandShield implements Listener {

    static final String DEFAULT_MESSAGE = "<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Botanic</color>]</dark_gray> "
            + "<color:#9CB89A>Ese comando no está disponible.</color>";
    static final String BYPASS = "networkcore.commandshield.bypass";

    private final NetworkCorePaper plugin;

    CommandShield(NetworkCorePaper plugin) {
        this.plugin = plugin;
    }

    private CommandShieldRules rules() {
        var list = plugin.getConfig().getStringList("command-shield.hidden");
        return new CommandShieldRules(list.isEmpty() ? CommandShieldRules.DEFAULT_HIDDEN : list);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("command-shield.enabled", true);
    }

    private static boolean bypass(Player p) {
        return p.isOp() || p.hasPermission(BYPASS) || p.hasPermission("networksurvival.staff");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!enabled() || bypass(event.getPlayer())) {
            return;
        }
        String name = CommandShieldRules.commandName(event.getMessage());
        if (rules().isHidden(name)) {
            event.setCancelled(true);
            String msg = plugin.getConfig().getString("command-shield.message", DEFAULT_MESSAGE);
            if (!msg.isBlank()) {
                event.getPlayer().sendMessage(MiniMessage.miniMessage().deserialize(msg));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSend(PlayerCommandSendEvent event) {
        if (!enabled() || bypass(event.getPlayer())) {
            return;
        }
        CommandShieldRules r = rules();
        event.getCommands().removeIf(r::isHidden);
    }
}
