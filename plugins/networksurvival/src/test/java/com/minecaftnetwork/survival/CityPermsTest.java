package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.minecaftnetwork.survival.CityPerms.Perm;
import com.minecaftnetwork.survival.CityPerms.Role;
import com.minecaftnetwork.survival.CityPerms.Trust;
import com.minecaftnetwork.survival.CityPerms.Zone;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CityPermsTest {

    private static final UUID SOMEONE = UUID.randomUUID();

    @Test
    void elAlcaldeNoPuedeEditarUnaParcelaVendida() {
        assertFalse(CityPerms.canEdit(Role.ALCALDE, 0, Zone.PLOT, false, false, SOMEONE, Trust.NINGUNA, false));
        assertFalse(CityPerms.canEdit(Role.ALCALDE, ~0, Zone.PLOT, true, false, SOMEONE, Trust.NINGUNA, false));
        assertTrue(CityPerms.canEdit(Role.CIUDADANO, 0, Zone.PLOT, false, true, SOMEONE, Trust.NINGUNA, false), "el dueño sí");
        assertTrue(CityPerms.canEdit(Role.VISITANTE, 0, Zone.PLOT, false, false, SOMEONE, Trust.CONSTRUIR, false), "con su permiso sí");
        assertTrue(CityPerms.canEdit(Role.ALCALDE, 0, Zone.PLOT, false, false, null, Trust.NINGUNA, false), "parcela libre: el gobierno");
        assertFalse(CityPerms.canEdit(Role.CONSTRUCTOR, 0, Zone.PLOT, false, false, null, Trust.NINGUNA, false));
    }

    @Test
    void congeladaSoloSacarCosas() {
        assertFalse(CityPerms.canEdit(Role.CIUDADANO, 0, Zone.PLOT, false, true, SOMEONE, Trust.NINGUNA, true));
        assertTrue(CityPerms.canEdit(Role.CIUDADANO, 0, Zone.PLOT, true, true, SOMEONE, Trust.NINGUNA, true));
    }

    @Test
    void rolesHeredanYPermisosExtra() {
        assertTrue(CityPerms.has(Role.ASISTENTE, 0, Perm.CONSTRUIR_PUBLICO));
        assertTrue(CityPerms.has(Role.CONSTRUCTOR, 0, Perm.COMPRAR_PARCELA));
        assertFalse(CityPerms.has(Role.CONSTRUCTOR, 0, Perm.CONSTRUIR_ZONA_CENTRAL));
        assertTrue(CityPerms.has(Role.CONSTRUCTOR, Perm.CONSTRUIR_ZONA_CENTRAL.bit(), Perm.CONSTRUIR_ZONA_CENTRAL));
        assertFalse(CityPerms.has(Role.VISITANTE, 0, Perm.MESAS_PUBLICAS));
        assertTrue(CityPerms.canEdit(Role.CONSTRUCTOR, 0, Zone.PUBLIC, false, false, null, Trust.NINGUNA, false));
        assertFalse(CityPerms.canEdit(Role.CONSTRUCTOR, 0, Zone.CENTRAL, false, false, null, Trust.NINGUNA, false));
        assertTrue(CityPerms.canEdit(Role.ASISTENTE, 0, Zone.CENTRAL, false, false, null, Trust.NINGUNA, false));
        assertFalse(CityPerms.canEdit(Role.VISITANTE, 0, Zone.PUBLIC, true, false, null, Trust.NINGUNA, false));
        assertTrue(CityPerms.canEdit(Role.CIUDADANO, 0, Zone.PUBLIC, true, false, null, Trust.NINGUNA, false));
    }

    @Test
    void expulsarRolesYAlcaldeInactivo() {
        assertTrue(CityPerms.canKick(Role.ASISTENTE, 0, Role.CIUDADANO));
        assertFalse(CityPerms.canKick(Role.ASISTENTE, 0, Role.ASISTENTE));
        assertFalse(CityPerms.canKick(Role.ALCALDE, 0, Role.ALCALDE));
        assertFalse(CityPerms.canKick(Role.CIUDADANO, 0, Role.VISITANTE));
        assertTrue(CityPerms.canSetRole(Role.ALCALDE, false));
        assertFalse(CityPerms.canSetRole(Role.ASISTENTE, false));
        long day = 86_400_000L;
        assertTrue(CityPerms.mayorInactive(1, 22 * day + 1, 21));
        assertFalse(CityPerms.mayorInactive(1, 20 * day, 21));
        assertFalse(CityPerms.mayorInactive(0, 100 * day, 21), "sin dato no se quita");
        assertTrue(Perm.parse("construir-publico") == Perm.CONSTRUIR_PUBLICO);
    }
}
