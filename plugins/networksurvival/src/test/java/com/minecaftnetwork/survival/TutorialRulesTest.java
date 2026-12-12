package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TutorialRulesTest {

    private static final List<String> STEPS = List.of("npc:guia", "npc:recompensas", "accion:habilidad", "accion:vender",
            "npc:herrero", "npc:maestro", "npc:joyero", "npc:banquero", "npc:capitan", "npc:subastador");

    @Test
    void cadenaCompletaEnOrden() {
        int p = 0;
        for (String e : STEPS) {
            assertFalse(TutorialRules.done(p, STEPS.size()));
            p = TutorialRules.advance(p, e, STEPS);
        }
        assertEquals(10, p);
        assertTrue(TutorialRules.done(p, STEPS.size()));
        assertEquals(-1, TutorialRules.advance(p, "npc:guia", STEPS));   // terminada: no avanza más
    }

    @Test
    void fueraDeOrdenNoAvanza() {
        assertEquals(-1, TutorialRules.advance(0, "npc:herrero", STEPS));
        assertEquals(-1, TutorialRules.advance(2, "npc:guia", STEPS));
        assertEquals(3, TutorialRules.advance(2, "ACCION:HABILIDAD", STEPS));
        assertEquals(-1, TutorialRules.advance(-1, "npc:guia", STEPS));
        assertEquals(-1, TutorialRules.advance(0, null, STEPS));
    }

    @Test
    void soloEmpiezaSoloConJugadoresNuevos() {
        assertTrue(TutorialRules.autoStart(false, false, true));
        assertFalse(TutorialRules.autoStart(false, true, true));
        assertFalse(TutorialRules.autoStart(true, false, true));
        assertFalse(TutorialRules.autoStart(false, false, false));
    }
}
