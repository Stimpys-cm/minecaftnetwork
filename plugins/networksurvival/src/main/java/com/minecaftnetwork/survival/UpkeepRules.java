package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;

/**
 * T3.5: mantenimiento semanal de las ciudades y mejoras de nivel. Dinero en centavos. Sin Bukkit: se prueba solo.
 *
 * <p>Cada semana se cobra de la tesorería: lo del nivel + por parcela ocupada + por ciudadano. Si no alcanza, sube un
 * escalón de impago: 1 DEUDA (sin /ciudad ir ni mejoras), 2 SUSPENDIDA (sin beneficios de nivel), 3 EMBARGADA (lo
 * público pierde la protección; las parcelas pagadas siguen protegidas), 4 DISUELTA. Pagar a tiempo lo deja en ACTIVA.
 */
final class UpkeepRules {

    enum State { ACTIVA, DEUDA, SUSPENDIDA, EMBARGADA, DISUELTA }

    record Step(int debtWeeks, State state, boolean paid) {}

    private UpkeepRules() {}

    static long charge(long levelUpkeep, int occupiedPlots, long perPlot, int citizens, long perCitizen) {
        return Math.max(0, levelUpkeep) + Math.max(0, occupiedPlots) * Math.max(0, perPlot) + Math.max(0, citizens) * Math.max(0, perCitizen);
    }

    /** Resultado de la semana: con tesorería suficiente se paga y queda ACTIVA; si no, un escalón más (tope 4). */
    static Step week(long treasury, long charge, int debtWeeks) {
        if (treasury >= charge) {
            return new Step(0, State.ACTIVA, true);
        }
        int d = Math.min(4, Math.max(0, debtWeeks) + 1);
        return new Step(d, stateFor(d), false);
    }

    static State stateFor(int debtWeeks) {
        return switch (Math.max(0, Math.min(4, debtWeeks))) {
            case 0 -> State.ACTIVA;
            case 1 -> State.DEUDA;
            case 2 -> State.SUSPENDIDA;
            case 3 -> State.EMBARGADA;
            default -> State.DISUELTA;
        };
    }

    /** ¿Tiene sus beneficios de nivel? (no con 2 semanas de impago o más) */
    static boolean perksOn(State s) {
        return s == State.ACTIVA || s == State.DEUDA;
    }

    /** ¿Puede usar /ciudad ir y mejorar? Solo al día. */
    static boolean good(State s) {
        return s == State.ACTIVA;
    }

    enum Upgrade { OK, MAX_LEVEL, NOT_ACTIVE, MONEY, STARS, CITIZENS }

    static Upgrade upgrade(int level, int maxLevel, State state, long treasury, long cost, int stars, int needStars, int citizens, int minCitizens) {
        if (level >= maxLevel) {
            return Upgrade.MAX_LEVEL;
        }
        if (!good(state)) {
            return Upgrade.NOT_ACTIVE;
        }
        if (citizens < minCitizens) {
            return Upgrade.CITIZENS;
        }
        if (treasury < cost) {
            return Upgrade.MONEY;
        }
        return stars < needStars ? Upgrade.STARS : Upgrade.OK;
    }

    /**
     * Periodo del cobro semanal: el día (epochDay) del último cobro (día y hora de la semana) que ya pasó. Cambia una vez
     * por semana, justo a esa hora.
     */
    static long period(LocalDateTime now, DayOfWeek day, LocalTime at) {
        LocalDate d = now.toLocalDate().with(TemporalAdjusters.previousOrSame(day));
        if (d.equals(now.toLocalDate()) && now.toLocalTime().isBefore(at)) {
            d = d.minusWeeks(1);
        }
        return d.toEpochDay();
    }
}
