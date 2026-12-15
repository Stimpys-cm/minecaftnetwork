package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectRulesTest {

    @Test
    void fases() {
        Map<String, Long> need = Map.of("item:OAK_LOG", 1000L, "dinero", 100_000L);
        assertEquals(0, ProjectRules.phase(ProjectRules.progress(need, Map.of()), 3));
        assertEquals(0.5, ProjectRules.progress(need, Map.of("item:OAK_LOG", 1000L)), 1e-9, "cada requisito pesa igual");
        assertEquals(0.5, ProjectRules.progress(need, Map.of("item:OAK_LOG", 5000L)), 1e-9, "lo de más no cuenta");
        assertEquals(1, ProjectRules.phase(0.5, 3));
        assertEquals(2, ProjectRules.phase(2.0 / 3, 3), "justo en el borde abre la fase");
        assertEquals(3, ProjectRules.phase(1.0, 3));
        assertEquals(3, ProjectRules.phase(ProjectRules.progress(need, Map.of("item:OAK_LOG", 1000L, "dinero", 100_000L)), 3));
        assertEquals(40, ProjectRules.accept(1000, 960, 64), "solo lo que falta");
        assertEquals(0, ProjectRules.accept(1000, 1000, 64));
    }

    @Test
    void topDonantes() {
        assertEquals(5_000, ProjectRules.points(1000, 1000, 2), "un requisito entero de dos = medio proyecto");
        assertEquals(320, ProjectRules.points(64, 1000, 2));
        Map<UUID, Long> pts = new LinkedHashMap<>();
        for (int i = 1; i <= 12; i++) {
            pts.put(new UUID(0, i), (long) (i % 5) * 100);
        }
        List<UUID> top = ProjectRules.top(pts, 10);
        assertEquals(10, top.size());
        assertEquals(new UUID(0, 4), top.get(0), "más puntos primero; empate: el primero que llegó");
        assertEquals(new UUID(0, 9), top.get(1));
    }
}
