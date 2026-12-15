package com.minecaftnetwork.survival;

import java.util.Locale;
import java.util.Set;

/** Reglas puras de las vocaciones (T2.6): espera para cambiar, de qué vocación es cada venta y el descuento del artesano. */
final class VocationRules {

    static final long DAY_MS = 86_400_000L;

    private VocationRules() {}

    /** Milisegundos que faltan para poder cambiar. 0 = puede cambiar ya (o nunca eligió). */
    static long msLeft(long changedAt, long now, int days, boolean hasCurrent) {
        if (!hasCurrent || days <= 0) {
            return 0;
        }
        return Math.max(0, changedAt + days * DAY_MS - now);
    }

    /** Días que se muestran al jugador (redondeo hacia arriba: 1 h que falta = 1 día). */
    static int daysShown(long msLeft) {
        return msLeft <= 0 ? 0 : (int) ((msLeft + DAY_MS - 1) / DAY_MS);
    }

    private static final Set<String> CROPS = Set.of("WHEAT", "CARROT", "POTATO", "BAKED_POTATO", "BEETROOT", "MELON_SLICE",
            "MELON", "PUMPKIN", "SUGAR_CANE", "CACTUS", "COCOA_BEANS", "NETHER_WART", "SWEET_BERRIES", "GLOW_BERRIES",
            "BAMBOO", "HAY_BLOCK", "WHEAT_SEEDS", "BEETROOT_SEEDS", "PUMPKIN_SEEDS", "MELON_SEEDS", "APPLE", "EGG", "HONEYCOMB");
    private static final Set<String> FISH = Set.of("COD", "SALMON", "TROPICAL_FISH", "PUFFERFISH", "COOKED_COD", "COOKED_SALMON",
            "INK_SAC", "GLOW_INK_SAC", "NAUTILUS_SHELL", "PRISMARINE_SHARD", "PRISMARINE_CRYSTALS", "KELP", "DRIED_KELP");
    private static final Set<String> MINED = Set.of("COAL", "CHARCOAL", "DIAMOND", "EMERALD", "LAPIS_LAZULI", "REDSTONE",
            "QUARTZ", "AMETHYST_SHARD", "NETHERITE_SCRAP", "NETHERITE_INGOT", "OBSIDIAN", "COBBLESTONE", "STONE", "DEEPSLATE",
            "COBBLED_DEEPSLATE", "FLINT", "GLOWSTONE_DUST");

    /** Vocación que gana el bonus al vender este material, o "" si no es de ninguna. */
    static String sellVocation(String material) {
        String m = material.toUpperCase(Locale.ROOT);
        if (MINED.contains(m) || m.endsWith("_ORE") || m.startsWith("RAW_") || m.endsWith("_INGOT") || m.endsWith("_NUGGET")
                || (m.endsWith("_BLOCK") && (m.startsWith("RAW_") || m.startsWith("COAL") || m.startsWith("IRON") || m.startsWith("GOLD")
                    || m.startsWith("COPPER") || m.startsWith("DIAMOND") || m.startsWith("EMERALD") || m.startsWith("LAPIS")
                    || m.startsWith("REDSTONE") || m.startsWith("QUARTZ")))) {
            return "minero";
        }
        if (m.endsWith("_LOG") || m.endsWith("_WOOD") || m.endsWith("_STEM") || m.endsWith("_HYPHAE") || m.endsWith("_PLANKS")
                || m.endsWith("_SAPLING") || m.equals("STICK") || m.equals("MANGROVE_ROOTS") || m.equals("MANGROVE_PROPAGULE")) {
            return "lenador";
        }
        if (CROPS.contains(m)) {
            return "granjero";
        }
        if (FISH.contains(m)) {
            return "pescador";
        }
        return "";
    }

    /** Precio con el descuento del artesano (en centavos, redondeado hacia arriba). */
    static long artisanPrice(long cents, int discountPct) {
        int pct = Math.max(0, Math.min(90, discountPct));
        return cents - (cents * pct) / 100;
    }

    /** Misión de vocación del día: siempre la misma para ese jugador ese día. -1 si no hay. */
    static int dailyPick(long playerBits, long day, int size) {
        if (size <= 0) {
            return -1;
        }
        long h = playerBits ^ (day * 0x9E3779B97F4A7C15L);
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return (int) Math.floorMod(h, (long) size);
    }

    /** Estado guardado "día|misión|progreso|hecha"; null si no es de hoy o de otra misión. */
    static int[] state(String saved, long day, String missionId) {
        if (saved == null) {
            return null;
        }
        String[] p = saved.split("\\|");
        if (p.length != 4 || !p[0].equals(String.valueOf(day)) || !p[1].equals(missionId)) {
            return null;
        }
        try {
            return new int[] {Math.max(0, Integer.parseInt(p[2])), "1".equals(p[3]) ? 1 : 0};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String state(long day, String missionId, int progress, boolean done) {
        return day + "|" + missionId + "|" + progress + "|" + (done ? 1 : 0);
    }
}
