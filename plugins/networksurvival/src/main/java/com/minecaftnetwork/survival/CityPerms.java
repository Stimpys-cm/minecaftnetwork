package com.minecaftnetwork.survival;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * T3.3: permisos de ciudad por rol (bitmask) y quién puede construir dónde. Sin Bukkit: se prueba solo.
 *
 * <p>Roles (de menos a más): VISITANTE (no es miembro), CIUDADANO, CONSTRUCTOR, ASISTENTE, ALCALDE. Cada uno hereda lo
 * del anterior; el Alcalde tiene todo. El Alcalde puede dar permisos extra a alguien ({@code city_members.perms}).
 *
 * <p>Las parcelas son de su dueño: una parcela vendida (con dueño) solo la editan el dueño y quien él autorice. Ni el
 * Alcalde puede tocarla. Una parcela libre la preparan quienes tienen CREAR_PARCELA.
 */
final class CityPerms {

    enum Perm {
        TRANSITAR, USAR_QUICKSHOP, CIUDAD_IR, MESAS_PUBLICAS, COMPRAR_PARCELA, DONAR, CONSTRUIR_PUBLICO,
        CONSTRUIR_ZONA_CENTRAL, CREAR_PARCELA, INVITAR, VER_TESORERIA, INICIAR_EVENTO, EXPULSAR, GESTIONAR;

        int bit() {
            return 1 << ordinal();
        }

        static Perm parse(String s) {
            try {
                return valueOf(s.toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    enum Role {
        VISITANTE, CIUDADANO, CONSTRUCTOR, ASISTENTE, ALCALDE;

        static Role parse(String s) {
            if (s == null) {
                return VISITANTE;
            }
            try {
                return valueOf(s.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return VISITANTE;
            }
        }
    }

    /** Dónde está el bloque: fuera de parcelas en la zona central (alrededor de la piedra), en lo público o en una parcela. */
    enum Zone { CENTRAL, PUBLIC, PLOT }

    /** Nivel de confianza de una parcela (plot_trust). */
    enum Trust { NINGUNA, ACCESO, CONTENEDORES, CONSTRUIR }

    private CityPerms() {}

    static Set<Perm> of(Role r) {
        EnumSet<Perm> s = EnumSet.noneOf(Perm.class);
        switch (r) {
            case ALCALDE:
                return EnumSet.allOf(Perm.class);
            case ASISTENTE:
                s.addAll(EnumSet.of(Perm.CONSTRUIR_ZONA_CENTRAL, Perm.CREAR_PARCELA, Perm.INVITAR, Perm.VER_TESORERIA,
                        Perm.INICIAR_EVENTO, Perm.EXPULSAR));
                // hereda
            case CONSTRUCTOR:
                s.add(Perm.CONSTRUIR_PUBLICO);
                // hereda
            case CIUDADANO:
                s.addAll(EnumSet.of(Perm.CIUDAD_IR, Perm.MESAS_PUBLICAS, Perm.COMPRAR_PARCELA, Perm.DONAR));
                // hereda
            case VISITANTE:
            default:
                s.addAll(EnumSet.of(Perm.TRANSITAR, Perm.USAR_QUICKSHOP));
        }
        return s;
    }

    static int mask(Role r) {
        int m = 0;
        for (Perm p : of(r)) {
            m |= p.bit();
        }
        return m;
    }

    static boolean has(Role r, int extra, Perm p) {
        return ((mask(r) | extra) & p.bit()) != 0;
    }

    /**
     * ¿Puede construir (o usar cofres, si containers) en ese bloque? plotOwner: dueño de la parcela (null = libre);
     * frozen: la parcela está congelada por morosidad (el dueño solo puede sacar sus cosas).
     */
    static boolean canEdit(Role r, int extra, Zone zone, boolean containers, boolean isOwner, java.util.UUID plotOwner,
                           Trust trust, boolean frozen) {
        if (zone == Zone.PLOT) {
            if (plotOwner == null) {
                return has(r, extra, Perm.CREAR_PARCELA);
            }
            if (isOwner) {
                return !frozen || containers;
            }
            return trust == Trust.CONSTRUIR || (containers && trust == Trust.CONTENEDORES);
        }
        if (containers) {
            return has(r, extra, Perm.MESAS_PUBLICAS);
        }
        return has(r, extra, zone == Zone.CENTRAL ? Perm.CONSTRUIR_ZONA_CENTRAL : Perm.CONSTRUIR_PUBLICO);
    }

    /** ¿Puede actor cambiar el rol de alguien de rol target? Solo el Alcalde, y nunca a sí mismo por esta vía. */
    static boolean canSetRole(Role actor, boolean self) {
        return actor == Role.ALCALDE && !self;
    }

    /** ¿Puede actor expulsar a alguien de rol target? Hace falta EXPULSAR y estar por encima. Al Alcalde no se le expulsa. */
    static boolean canKick(Role actor, int extra, Role target) {
        return target != Role.ALCALDE && has(actor, extra, Perm.EXPULSAR) && actor.ordinal() > target.ordinal();
    }

    /** Días sin entrar tras los que el Alcalde se considera inactivo. */
    static boolean mayorInactive(long lastSeenMs, long nowMs, int days) {
        return lastSeenMs > 0 && nowMs - lastSeenMs > days * 86_400_000L;
    }
}
