package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ToolRulesTest {

    private final Map<Integer, Double> base = Map.of(1, 200.0, 2, 500.0, 3, 1000.0);

    @Test
    void repairCostByTierAndWear() {
        assertEquals(0, ToolRules.repairCost(3, 0, base, 400, 3000), 1e-9, "sin desgaste no se cobra");
        assertEquals(1400, ToolRules.repairCost(3, 1000, base, 400, 3000), 1e-9);
        assertEquals(1812.4, ToolRules.repairCost(3, 2031, base, 400, 3000), 1e-9, "netherita rota del todo");
        assertEquals(300, ToolRules.repairCost(1, 250, base, 400, 3000), 1e-9, "hierro: 200 + 100");
        assertEquals(500.4, ToolRules.repairCost(2, 1, base, 400, 3000), 1e-9);
    }

    @Test
    void repairCostIsCapped() {
        assertEquals(3000, ToolRules.repairCost(3, 10_000, base, 400, 3000), 1e-9);
    }

    @Test
    void blacklistBlocksDangerousBlocks() {
        Set<String> bl = ToolRules.blacklist(List.of("BEDROCK", "spawner", " chest ", "SHULKER_BOX", ""));
        assertFalse(ToolRules.areaMayBreak("BEDROCK", bl));
        assertFalse(ToolRules.areaMayBreak("SPAWNER", bl));
        assertFalse(ToolRules.areaMayBreak("chest", bl));
        assertTrue(ToolRules.areaMayBreak("STONE", bl));
        assertTrue(ToolRules.areaMayBreak("DEEPSLATE", bl));
        assertFalse(ToolRules.areaMayBreak(null, bl));
    }

    @org.junit.jupiter.api.Test
    void areaDelMartillo() {
        java.util.List<int[]> hammer = ToolRules.areaOffsets(3, 2);
        org.junit.jupiter.api.Assertions.assertEquals(5, hammer.size(), "2x3 = 6 bloques con el central");
        for (int[] o : hammer) {
            org.junit.jupiter.api.Assertions.assertTrue(o[0] >= -1 && o[0] <= 1 && o[1] >= 0 && o[1] <= 1, "de lado a lado y hacia arriba");
        }
        java.util.List<int[]> shovel = ToolRules.areaOffsets(3, 3);
        org.junit.jupiter.api.Assertions.assertEquals(8, shovel.size());
        org.junit.jupiter.api.Assertions.assertTrue(shovel.stream().anyMatch(o -> o[1] == -1), "3x3 sigue centrado");
        org.junit.jupiter.api.Assertions.assertEquals(24, ToolRules.areaOffsets(9, 9).size(), "tope 5x5");
    }
}
