package com.minecaftnetwork.survival;

import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Botanic Core: identidad visual compartida por todos los módulos del Survival.
 *
 * <p>Paleta de Botanic Network. Todos los textos pasan por {@link #MM}, que cambia los colores básicos de MiniMessage
 * por los de la paleta antes de leer el texto. Así también los mensajes de un config.yml antiguo salen con la paleta,
 * sin tener que reescribirlo. Además existen las etiquetas propias {@code <bosque>}, {@code <esmeralda>},
 * {@code <salvia>}, {@code <crema>}, {@code <cielo>}, {@code <dorado>}, {@code <madera>} y {@code <madera-clara>}. Los mismos colores usan el lobby y el proxy.
 *
 * <p>Bedrock no muestra todos los colores hex: Geyser elige el color básico más cercano (verde, gris, blanco, dorado).
 */
final class Botanic {

    static final String BOSQUE = "#2E5E3A";
    /** Verde de la marca: el mismo del prefijo, el lobby y el proxy. */
    static final String ESMERALDA = "#4A8B5C";
    static final String SALVIA = "#9CB89A";
    static final String CREMA = "#F5F0E6";
    static final String MADERA = "#8A5A3B";
    /** Madera más clara para resaltar precios y premios: el marrón oscuro casi no se lee sobre el chat. */
    static final String MADERA_CLARA = "#C8935A";
    /** Azul cielo de la marca (nombre "Botanic" en el prefijo) y amarillo de los avisos y premios. */
    static final String CIELO = "#7EB8D4";
    static final String DORADO = "#F4C430";

    /** Etiqueta → color. Los colores de Minecraft que no están aquí (rojo, amarillo, aqua…) se quedan igual. */
    private static final Map<String, String> TAGS = new LinkedHashMap<>();

    static {
        TAGS.put("bosque", BOSQUE);
        TAGS.put("esmeralda", ESMERALDA);
        TAGS.put("salvia", SALVIA);
        TAGS.put("crema", CREMA);
        TAGS.put("madera-clara", MADERA_CLARA);
        TAGS.put("cielo", CIELO);
        TAGS.put("dorado", DORADO);
        TAGS.put("madera", MADERA);
        TAGS.put("dark_green", BOSQUE);
        TAGS.put("green", ESMERALDA);
        TAGS.put("gray", SALVIA);
        TAGS.put("grey", SALVIA);
        TAGS.put("white", CREMA);
        TAGS.put("gold", DORADO);
    }

    private static final Pattern TAG = Pattern.compile("<(/?)(" + String.join("|", TAGS.keySet()) + ")>");

    /** Cambia {@code <green>} por {@code <color:#3FA36B>} y {@code </green>} por {@code </color>}. */
    static String palette(String text) {
        if (text == null || text.indexOf('<') < 0) {
            return text;
        }
        Matcher m = TAG.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 32);
        while (m.find()) {
            // una etiqueta escapada (\<green>) se deja tal cual
            if (m.start() > 0 && text.charAt(m.start() - 1) == '\\') {
                m.appendReplacement(out, Matcher.quoteReplacement(m.group()));
                continue;
            }
            String repl = m.group(1).isEmpty() ? "<color:" + TAGS.get(m.group(2)) + ">" : "</color>";
            m.appendReplacement(out, Matcher.quoteReplacement(repl));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** MiniMessage con la paleta de Botanic. Úsalo en vez de {@code MiniMessage.miniMessage()}. */
    static final MiniMessage MM = MiniMessage.builder().preProcessor(Botanic::palette).build();

    private Botanic() {
    }
}
