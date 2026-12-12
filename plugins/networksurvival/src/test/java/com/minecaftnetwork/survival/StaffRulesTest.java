package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class StaffRulesTest {

    @Test
    void inventarioIdaYVuelta() {
        List<byte[]> slots = Arrays.asList(new byte[] {1, 2, 3}, null, new byte[0], new byte[] {9});
        byte[] packed = StaffRules.pack(slots);
        List<byte[]> back = StaffRules.unpack(packed);
        assertEquals(4, back.size());
        assertArrayEquals(new byte[] {1, 2, 3}, back.get(0));
        assertNull(back.get(1));
        assertNull(back.get(2), "una ranura vacía vuelve como null");
        assertArrayEquals(new byte[] {9}, back.get(3));
    }

    @Test
    void datosDanadosNoSeAceptan() {
        byte[] packed = StaffRules.pack(List.of(new byte[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> StaffRules.unpack(Arrays.copyOf(packed, packed.length - 1)));
        byte[] extra = Arrays.copyOf(packed, packed.length + 1);
        assertThrows(IllegalArgumentException.class, () -> StaffRules.unpack(extra));
        byte[] wrong = packed.clone();
        wrong[3] = 7;
        assertThrows(IllegalArgumentException.class, () -> StaffRules.unpack(wrong));
        assertThrows(IllegalArgumentException.class, () -> StaffRules.unpack(null));
    }

    @Test
    void congeladoYObjetivos() {
        assertTrue(StaffRules.frozenMoveAllowed(10, 64, 10, 10, 64, 10));
        assertTrue(StaffRules.frozenMoveAllowed(10, 64, 10, 10, 63, 10), "puede caer");
        assertFalse(StaffRules.frozenMoveAllowed(10, 64, 10, 10, 65, 10));
        assertFalse(StaffRules.frozenMoveAllowed(10, 64, 10, 11, 64, 10));
        assertTrue(StaffRules.canTarget(false, false, false));
        assertFalse(StaffRules.canTarget(true, false, false));
        assertTrue(StaffRules.canTarget(true, true, false));
        assertFalse(StaffRules.canTarget(false, true, true));
    }
}
