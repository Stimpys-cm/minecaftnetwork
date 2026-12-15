package com.minecaftnetwork.core.velocity.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/** Utilidades de texto: MiniMessage para los formatos y legacy (&) para prefijos de LuckPerms. */
public final class Text {

    public static final MiniMessage MM = MiniMessage.builder().preProcessor(Palette::apply).build();
    public static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();

    /** Prefijos de LuckPerms en formato &c o &#ff0000. También acepta MiniMessage si contiene '<'. */
    public static Component legacyOrMini(String value) {
        if (value == null || value.isEmpty()) {
            return Component.empty();
        }
        if (value.indexOf('<') >= 0 && value.indexOf('>') > value.indexOf('<')) {
            return MM.deserialize(value);
        }
        return LEGACY.deserialize(value);
    }

    /** Texto libre: los placeholders <clave> se reemplazan por texto sin formato. */
    public static Component mm(String template, String... pairs) {
        return MM.deserialize(template, unparsed(pairs));
    }

    public static TagResolver unparsed(String... pairs) {
        List<TagResolver> list = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            list.add(Placeholder.unparsed(pairs[i], pairs[i + 1] == null ? "" : pairs[i + 1]));
        }
        return TagResolver.resolver(list);
    }

    private Text() {}
}
