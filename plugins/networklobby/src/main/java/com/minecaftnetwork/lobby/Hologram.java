package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * Texto flotante hecho con armor stands invisibles: se ve igual en Java y en Bedrock
 * (los text displays todavía no se ven bien en Bedrock a través de Geyser).
 */
public final class Hologram {

    private static final double SPACING = 0.27;

    private final NamespacedKey tag;
    private final Location top;
    private final List<ArmorStand> lines = new ArrayList<>();

    public Hologram(NamespacedKey tag, Location top) {
        this.tag = tag;
        this.top = top.clone();
    }

    public void set(List<Component> text) {
        while (lines.size() > text.size()) {
            lines.remove(lines.size() - 1).remove();
        }
        for (int i = 0; i < text.size(); i++) {
            if (i >= lines.size()) {
                lines.add(spawn(top.clone().subtract(0, SPACING * i, 0)));
            }
            ArmorStand stand = lines.get(i);
            if (!stand.isValid()) {
                stand = spawn(top.clone().subtract(0, SPACING * i, 0));
                lines.set(i, stand);
            }
            Component line = text.get(i);
            // Una línea vacía deja el hueco pero no muestra el recuadro del nombre.
            boolean blank = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(line).isBlank();
            if (stand.isCustomNameVisible() == blank) {
                stand.setCustomNameVisible(!blank);
            }
            if (!line.equals(stand.customName())) {
                stand.customName(line);
            }
        }
    }

    private ArmorStand spawn(Location at) {
        return at.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setMarker(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setSmall(true);
            s.setInvulnerable(true);
            s.setPersistent(false);
            s.setCustomNameVisible(true);
            s.customName(Component.empty());
            s.getPersistentDataContainer().set(tag, PersistentDataType.STRING, "hologram");
        });
    }

    public void remove() {
        lines.forEach(ArmorStand::remove);
        lines.clear();
    }
}
