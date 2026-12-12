package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class PlacedBitsTest {

    @Test
    void setGetClearAcrossSectionsIncludingNegativeY() {
        PlacedBits b = new PlacedBits();
        b.set(3, -64, 15);
        b.set(-1, 319, 0);     // x negativo: cuenta solo la posición dentro del chunk (15)
        b.set(15, 64, 7);
        assertTrue(b.get(3, -64, 15));
        assertTrue(b.get(15, 319, 0));
        assertTrue(b.get(31, 64, 23), "mismas coordenadas dentro del chunk");
        assertFalse(b.get(3, -63, 15));
        assertEquals(3, b.count());
        b.clear(3, -64, 15);
        assertFalse(b.get(3, -64, 15));
        assertEquals(2, b.count());
    }

    @Test
    void roundTripKeepsEveryBit() {
        PlacedBits b = new PlacedBits();
        Random r = new Random(42);
        for (int i = 0; i < 5000; i++) {
            b.set(r.nextInt(16), r.nextInt(384) - 64, r.nextInt(16));
        }
        byte[] data = b.toBytes();
        PlacedBits c = PlacedBits.fromBytes(data);
        assertEquals(b.count(), c.count());
        assertArrayEquals(data, c.toBytes());
        for (int y = -64; y < 320; y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    assertEquals(b.get(x, y, z), c.get(x, y, z));
                }
            }
        }
    }

    @Test
    void emptySectionsAreDroppedAndSizeIsSmall() {
        PlacedBits b = new PlacedBits();
        b.set(1, 70, 1);
        assertEquals(1 + 513, b.toBytes().length);
        b.clear(1, 70, 1);
        assertTrue(b.isEmpty());
        assertEquals(1, b.toBytes().length);
    }

    @Test
    void garbageReadsAsEmpty() {
        assertTrue(PlacedBits.fromBytes(null).isEmpty());
        assertTrue(PlacedBits.fromBytes(new byte[] {9, 1, 2}).isEmpty());
        assertTrue(PlacedBits.fromBytes(new byte[] {1, 0, 0}).isEmpty());
    }
}
