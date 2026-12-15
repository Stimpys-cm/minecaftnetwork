package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class BoosterRulesTest {

    private static final long M = 60_000L;

    @Test
    void colaSinApilar() {
        long now = 1_000 * M;
        BoosterRules.Row xp1 = new BoosterRules.Row(1, "XP_HABILIDADES", 60, now - 10 * M, now - 5 * M, now + 55 * M);
        BoosterRules.Row xp2 = new BoosterRules.Row(2, "XP_HABILIDADES", 60, now - 9 * M, 0, 0);
        BoosterRules.Row xp3 = new BoosterRules.Row(3, "XP_HABILIDADES", 60, now - 8 * M, 0, 0);
        BoosterRules.Row es1 = new BoosterRules.Row(4, "ESENCIA", 60, now - 7 * M, 0, 0);
        BoosterRules.Row es2 = new BoosterRules.Row(5, "ESENCIA", 60, now - 6 * M, 0, 0);
        List<BoosterRules.Row> rows = List.of(xp1, xp2, xp3, es1, es2);
        // XP ya tiene uno corriendo: espera. Esencia: empieza el más antiguo, uno solo.
        assertEquals(List.of(es1), BoosterRules.toStart(rows, now, 1, 360, 0));
        // al terminar el de XP, empieza el siguiente de la cola (no los dos)
        assertEquals(List.of(xp2, es1), BoosterRules.toStart(rows, now + 56 * M, 1, 360, 0));
        // posiciones en la cola
        assertEquals(1, BoosterRules.position(rows, 2));
        assertEquals(2, BoosterRules.position(rows, 3));
        assertEquals(0, BoosterRules.position(rows, 1), "el activo no está en cola");
        // multiplicador: solo mientras está activo, y nunca menos de 1
        assertEquals(1.5, BoosterRules.multiplier(rows, "XP_HABILIDADES", now, 1.5), 1e-9);
        assertEquals(1.0, BoosterRules.multiplier(rows, "ESENCIA", now, 1.5), 1e-9);
        assertEquals(1.0, BoosterRules.multiplier(rows, "XP_HABILIDADES", now + 60 * M, 1.5), 1e-9);
    }

    @Test
    void topeDiarioDeEsencia() {
        long now = 2_000 * M;
        BoosterRules.Row es = new BoosterRules.Row(9, "ESENCIA", 60, now - M, 0, 0);
        // ya corrieron 6 h de esencia hoy: no empieza
        assertEquals(List.of(), BoosterRules.toStart(List.of(es), now, 1, 360, 360));
        // con 5 h usadas sí cabe la sexta
        assertEquals(List.of(es), BoosterRules.toStart(List.of(es), now, 1, 360, 300));
        // minutos que empezaron hoy
        BoosterRules.Row a = new BoosterRules.Row(1, "ESENCIA", 60, 0, now - 120 * M, now - 60 * M);
        BoosterRules.Row b = new BoosterRules.Row(2, "ESENCIA", 90, 0, now - 2_000 * M, now - 1_910 * M);
        assertEquals(60, BoosterRules.startedMinutes(List.of(a, b), "ESENCIA", now - 600 * M, now + M));
    }
}
