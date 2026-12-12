package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Raid de temporada "Corazón de la Marchitez": reglas puras (semana de la temporada, desbloqueo, cupo, premio). */
final class RaidRules {

    private RaidRules() {}

    /** Semana de la temporada (1 = los primeros 7 días). 0 si todavía no empieza. */
    static int seasonWeek(LocalDate start, LocalDate today) {
        if (start == null || today.isBefore(start)) {
            return 0;
        }
        return (int) (ChronoUnit.DAYS.between(start, today) / 7) + 1;
    }

    /** Primer día en que se puede jugar: el inicio de la semana {@code unlockWeek}. */
    static LocalDate unlockDate(LocalDate start, int unlockWeek) {
        return start.plusWeeks(Math.max(0, unlockWeek - 1));
    }

    /** ¿Ya se desbloqueó y la temporada no terminó? (end null = sin fin) */
    static boolean unlocked(LocalDate start, LocalDate end, LocalDate today, int unlockWeek) {
        return start != null && seasonWeek(start, today) >= Math.max(1, unlockWeek) && (end == null || today.isBefore(end));
    }

    /** Próximo inicio de la raid desde now, contando el desbloqueo y el fin de la temporada. null = ya no habrá. */
    static LocalDateTime next(LocalDateTime now, SiegeRules.Window w, LocalDate start, LocalDate end, int unlockWeek) {
        if (start == null || w == null) {
            return null;
        }
        LocalDateTime from = unlockDate(start, unlockWeek).atStartOfDay();
        LocalDateTime n = RemixRules.next(now.isAfter(from) ? now : from.minusMinutes(1), w, 0);
        return n == null || (end != null && !n.toLocalDate().isBefore(end)) ? null : n;
    }

    /** ¿Cabe uno más? */
    static boolean room(int inside, int max) {
        return max <= 0 || inside < max;
    }

    /** Parte de la bolsa en centavos según el daño; 0 si no llegó al mínimo. */
    static long payout(long poolCents, double share, double minShare) {
        if (share < minShare || share <= 0) {
            return 0;
        }
        return Math.round(poolCents * Math.min(1, share));
    }
}
