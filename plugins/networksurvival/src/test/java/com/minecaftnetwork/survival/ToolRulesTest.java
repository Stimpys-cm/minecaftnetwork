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
}
