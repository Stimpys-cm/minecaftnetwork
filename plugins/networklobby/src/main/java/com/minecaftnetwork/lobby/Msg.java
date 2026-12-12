package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/** Mensajes con MiniMessage tomados de la sección messages del config.yml. */
public final class Msg {

    public static final MiniMessage MM = MiniMessage.builder().preProcessor(Palette::apply).build();
    private static ConfigurationSection messages;

    private Msg() {}

    static void load(ConfigurationSection section) {
        messages = section;
    }

    public static TagResolver tags(String... pairs) {
        TagResolver.Builder b = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.resolver(Placeholder.unparsed(pairs[i], pairs[i + 1] == null ? "" : pairs[i + 1]));
        }
        return b.build();
    }

    /**
     * Valores con MiniMessage propio (nombres de cosméticos, rarezas). Solo para textos del plugin,
     * nunca para lo que escribe un jugador. "player" y "name" se insertan siempre como texto.
     */
    public static TagResolver richTags(String... pairs) {
        TagResolver.Builder b = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String v = pairs[i + 1] == null ? "" : pairs[i + 1];
            b.resolver("player".equals(pairs[i]) || "name".equals(pairs[i])
                    ? Placeholder.unparsed(pairs[i], v) : Placeholder.parsed(pairs[i], v));
        }
        return b.build();
    }

    /** Mensaje con prefijo y valores con formato (ver richTags). */
    public static Component rich(String key, String... pairs) {
        return MM.deserialize(raw("prefix") + raw(key), richTags(pairs));
    }

    public static void sendRich(CommandSender to, String key, String... pairs) {
        if (!raw(key).isEmpty()) {
            to.sendMessage(rich(key, pairs));
        }
    }

    /** "1 caja misteriosa" / "3 cajas misteriosas". */
    public static String count(long n, String singular, String plural) {
        return n + " " + (n == 1 ? singular : plural);
    }

    public static String boxes(long n) {
        return count(n, "caja misteriosa", "cajas misteriosas");
    }

    public static String raw(String key) {
        String v = messages == null ? null : messages.getString(key);
        return v == null ? "<red>" + key : v;
    }

    public static Component get(String key, String... pairs) {
        return MM.deserialize(raw(key), tags(pairs));
    }

    public static void send(CommandSender to, String key, String... pairs) {
        String v = raw(key);
        if (!v.isEmpty()) {
            to.sendMessage(MM.deserialize(raw("prefix") + v, tags(pairs)));
        }
    }

    /** Texto para nombres y lore de ítems: sin la cursiva que Minecraft pone por defecto. */
    public static Component item(String mini, String... pairs) {
        return MM.deserialize(mini, tags(pairs)).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static List<Component> lore(List<String> lines, String... pairs) {
        List<Component> out = new ArrayList<>();
        for (String l : lines) {
            out.add(item(l, pairs));
        }
        return out;
    }

    /** Quita etiquetas MiniMessage (para los formularios de Bedrock, que usan § ). */
    public static String legacy(String mini, String... pairs) {
        return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection()
                .serialize(MM.deserialize(mini, tags(pairs)));
    }
}
