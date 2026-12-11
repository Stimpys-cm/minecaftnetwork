package com.minecaftnetwork.survival;

import java.util.Collection;
import java.util.UUID;

/**
 * Reglas puras de la Piedra de Fundación (T3.2). La piedra se reconoce solo por el token del PDC (un UUID emitido en
 * {@code foundation_tokens}), nunca por el nombre ni por el material: una lodestone renombrada en el yunque no vale.
 */
final class FoundationRules {

    enum Problem { OK, NOT_A_STONE, WRONG_MATERIAL, TOKEN_USED, FEW_MEMBERS, FEW_HOURS, SAME_PEOPLE, FEW_ONLINE,
        NEAR_SPAWN, NEAR_CITY, WRONG_WORLD }

    private FoundationRules() {}

    /** Token del PDC → UUID, o null si no es un token válido (falta, vacío o mal formado). */
    static UUID token(String pdcValue) {
        if (pdcValue == null || pdcValue.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(pdcValue);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * ¿Es una Piedra de Fundación de verdad? materialName: material del ítem; expected: el del config;
     * tokenStatus: estado en foundation_tokens ("ISSUED" para poder colocarla; null si el token no existe).
     */
    static Problem stone(String pdcValue, String materialName, String expected, String tokenStatus) {
        if (token(pdcValue) == null) {
            return Problem.NOT_A_STONE;
        }
        if (!materialName.equalsIgnoreCase(expected)) {
            return Problem.WRONG_MATERIAL;
        }
        if (tokenStatus == null) {
            return Problem.NOT_A_STONE;
        }
        return "ISSUED".equals(tokenStatus) ? Problem.OK : Problem.TOKEN_USED;
    }

    /**
     * Requisitos del clan: miembros mínimos, horas activas de cada uno, personas distintas (hash de IP distinto) y
     * cuántos conectados al colocar.
     */
    static Problem clan(int members, int minMembers, Collection<Long> activeMs, long minActiveMs, int distinctIps,
                        int online, int minOnline) {
        if (members < minMembers) {
            return Problem.FEW_MEMBERS;
        }
        long enough = activeMs.stream().filter(ms -> ms >= minActiveMs).count();
        if (enough < minMembers) {
            return Problem.FEW_HOURS;
        }
        if (distinctIps < minMembers) {
            return Problem.SAME_PEOPLE;
        }
        if (online < minOnline) {
            return Problem.FEW_ONLINE;
        }
        return Problem.OK;
    }

    /** Lugar: mundo principal, lejos del spawn (distancia en planta) y sin pisar otra ciudad con su separación. */
    static Problem place(String world, String mainWorld, int x, int z, int spawnX, int spawnZ, int minFromSpawn,
                         boolean tooCloseToCity) {
        if (!world.equals(mainWorld)) {
            return Problem.WRONG_WORLD;
        }
        long dx = x - spawnX;
        long dz = z - spawnZ;
        if (dx * dx + dz * dz < (long) minFromSpawn * minFromSpawn) {
            return Problem.NEAR_SPAWN;
        }
        return tooCloseToCity ? Problem.NEAR_CITY : Problem.OK;
    }

    /** ¿Lo aportado al contrato cubre el costo? (centavos, estrellas, esencias de piedra y bosque) */
    static boolean covered(long money, long cost, int stars, int needStars, int piedra, int needPiedra, int bosque, int needBosque) {
        return money >= cost && stars >= needStars && piedra >= needPiedra && bosque >= needBosque;
    }
}
