package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class WishTableTest {

    /** Las probabilidades de fuente.premios en el config.yml que va dentro del plugin suman 1. */
    @Test
    void fountainProbabilitiesInConfigSumToOne() throws Exception {
        String yml = Files.readString(Path.of("src/main/resources/config.yml"), StandardCharsets.UTF_8).replace("\r\n", "\n");   // en Windows git puede bajarlo con CRLF
        int start = yml.indexOf("\nfuente:");
        assertTrue(start >= 0, "falta la sección fuente");
        int end = yml.indexOf("\n\n", start + 1);
        String block = yml.substring(start, end < 0 ? yml.length() : end);
        List<Double> probs = new ArrayList<>();
        List<Double> money = new ArrayList<>();
        Matcher m = Pattern.compile("\\{[^}]*prob:\\s*([0-9.]+)[^}]*}").matcher(block);
        while (m.find()) {
            probs.add(Double.parseDouble(m.group(1)));
            Matcher d = Pattern.compile("dinero:\\s*([0-9.]+)").matcher(m.group());
            money.add(d.find() ? Double.parseDouble(d.group(1)) : 0);
        }
        assertEquals(6, probs.size());
        assertTrue(WishTable.sumsToOne(probs), "suma = " + probs.stream().mapToDouble(Double::doubleValue).sum());
        assertEquals(67.5, WishTable.expectedMoney(probs, money), 1e-9);   // EV de dinero del diseño (economía v40)
    }

    @Test
    void sumCheckRejectsBadTables() {
        assertFalse(WishTable.sumsToOne(List.of(0.5, 0.4)));
        assertFalse(WishTable.sumsToOne(List.of(1.2, -0.2)));
        assertTrue(WishTable.sumsToOne(List.of(0.45, 0.25, 0.20, 0.08, 0.015, 0.005)));
    }

    @Test
    void pickFollowsTheWeights() {
        List<Double> w = List.of(0.45, 0.25, 0.30);
        assertEquals(0, WishTable.pick(w, 0.0));
        assertEquals(0, WishTable.pick(w, 0.4499));
        assertEquals(1, WishTable.pick(w, 0.45));
        assertEquals(2, WishTable.pick(w, 0.9999));
        assertEquals(-1, WishTable.pick(List.of(), 0.5));
    }
}
