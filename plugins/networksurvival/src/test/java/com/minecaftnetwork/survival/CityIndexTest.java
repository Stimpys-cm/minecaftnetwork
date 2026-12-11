package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CityIndexTest {

    private static CityIndex index() {
        CityIndex i = new CityIndex(150);
        i.putCity(new CityIndex.Area(1, "world", 1000, 1000, 50));
        return i;
    }

    @Test
    void puntoACiudad() {
        CityIndex i = index();
        assertEquals(1, i.cityAt("world", 1000, 1000));
        assertEquals(1, i.cityAt("world", 1050, 950));     // borde exacto
        assertNull(i.cityAt("world", 1051, 1000));          // un bloque fuera
        assertNull(i.cityAt("world_nether", 1000, 1000));   // otro mundo
        assertEquals(1, i.reservedAt("world", 1051, 1000)); // zona reservada
        assertEquals(1, i.reservedAt("world", 1200, 1200));
        assertNull(i.reservedAt("world", 1201, 1000));
        // coordenadas negativas
        i.putCity(new CityIndex.Area(2, "world", -500, -500, 50));
        assertEquals(2, i.cityAt("world", -549, -451));
        assertNull(i.cityAt("world", -551, -500));
    }

    @Test
    void puntoAParcela() {
        CityIndex i = index();
        assertTrue(i.putPlot(new CityIndex.Box(10, 1, "world", 990, 60, 990, 1005, 120, 1005)));
        assertEquals(10, i.plotAt("world", 990, 60, 990).plotId());
        assertEquals(10, i.plotAt("world", 1005, 120, 1005).plotId());
        assertNull(i.plotAt("world", 1006, 70, 1000));
        assertNull(i.plotAt("world", 1000, 121, 1000));
        assertNull(i.plotAt("world", 1000, 59, 1000));
        i.removePlot(10);
        assertNull(i.plotAt("world", 1000, 70, 1000));
    }

    @Test
    void parcelasNoSePisan() {
        CityIndex i = index();
        assertTrue(i.putPlot(new CityIndex.Box(10, 1, "world", 990, 60, 990, 1005, 120, 1005)));
        // comparte una esquina → se pisa
        assertFalse(i.putPlot(new CityIndex.Box(11, 1, "world", 1005, 60, 1005, 1010, 120, 1010)));
        // pegada pero sin compartir bloques → vale
        assertTrue(i.putPlot(new CityIndex.Box(12, 1, "world", 1006, 60, 990, 1015, 120, 1005)));
        // otra altura (encima) → vale
        assertTrue(i.putPlot(new CityIndex.Box(13, 1, "world", 990, 121, 990, 1005, 140, 1005)));
        // fuera del territorio de la ciudad → no
        assertFalse(i.putPlot(new CityIndex.Box(14, 1, "world", 1040, 60, 1040, 1060, 80, 1060)));
        // ciudad que no existe → no
        assertFalse(i.putPlot(new CityIndex.Box(15, 9, "world", 0, 0, 0, 1, 1, 1)));
        assertEquals(3, i.plotsOf(1).size());
        assertThrows(IllegalArgumentException.class, () -> new CityIndex.Box(16, 1, "world", 5, 0, 0, 1, 1, 1));
    }

    @Test
    void terrenosEnZonaReservadaYDistancias() {
        CityIndex i = index();
        assertEquals(Set.of(1), i.reservedTouching("world", 1190, 1190, 1300, 1300));
        assertTrue(i.reservedTouching("world", 1201, 0, 1300, 100).isEmpty());
        assertTrue(i.tooClose(new CityIndex.Area(3, "world", 1400, 1000, 50), 350));
        assertFalse(i.tooClose(new CityIndex.Area(3, "world", 1500, 1000, 50), 350));
        assertFalse(i.tooClose(new CityIndex.Area(3, "world_nether", 1000, 1000, 50), 350));
    }

    @Test
    void quitarCiudadQuitaSusParcelas() {
        CityIndex i = index();
        i.putPlot(new CityIndex.Box(10, 1, "world", 990, 60, 990, 1005, 120, 1005));
        i.removeCity(1);
        assertNull(i.cityAt("world", 1000, 1000));
        assertNull(i.reservedAt("world", 1100, 1000));
        assertNull(i.plotAt("world", 1000, 70, 1000));
        // volver a poner la ciudad con otro radio actualiza el índice
        i.putCity(new CityIndex.Area(1, "world", 1000, 1000, 80));
        assertEquals(1, i.cityAt("world", 1080, 1000));
    }
}
