package com.minecaftnetwork.core.velocity.util;

import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Convierte duraciones como 30m, 12h, 7d, 2w, 1mo, 1y a segundos. */
public final class Durations {

    private static final Pattern PART = Pattern.compile("(\\d+)(mo|s|m|h|d|w|y)");
    private static final Pattern FULL = Pattern.compile("^((\\d+)(mo|s|m|h|d|w|y))+$");

    public static OptionalLong parseSeconds(String input) {
        if (input == null) {
            return OptionalLong.empty();
        }
        String s = input.toLowerCase(Locale.ROOT);
        if (!FULL.matcher(s).matches()) {
            return OptionalLong.empty();
        }
        long total = 0;
        Matcher m = PART.matcher(s);
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            total += n * switch (m.group(2)) {
                case "s" -> 1L;
                case "m" -> 60L;
                case "h" -> 3600L;
                case "d" -> 86400L;
                case "w" -> 604800L;
                case "mo" -> 2592000L;
                case "y" -> 31536000L;
                default -> 0L;
            };
        }
        return OptionalLong.of(total);
    }

    public static boolean isPermanentKeyword(String input) {
        if (input == null) {
            return false;
        }
        String s = input.toLowerCase(Locale.ROOT);
        return s.equals("perm") || s.equals("permanent") || s.equals("permanente") || s.equals("forever");
    }

    /** 93784 → "1d 2h 3m". Negativo = "permanente". */
    public static String format(long seconds) {
        if (seconds < 0) {
            return "permanente";
        }
        if (seconds < 60) {
            return seconds + "s";
        }
        long d = seconds / 86400;
        long h = (seconds % 86400) / 3600;
        long m = (seconds % 3600) / 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append("d ");
        if (h > 0) sb.append(h).append("h ");
        if (m > 0 && d == 0) sb.append(m).append("m");
        return sb.toString().strip();
    }

    private Durations() {}
}
