package com.minecaftnetwork.survival;

import java.util.List;

/**
 * Cuánto paga el Comerciante (T1.2), sin Bukkit para poder probarlo.
 * <ul>
 *   <li>Tramos por dinero ganado HOY vendiendo: p. ej. hasta $4,000 al 100 %, hasta $8,000 al 50 %, hasta $12,000 al 20 %.</li>
 *   <li>Tope duro diario: después el Comerciante no compra más.</li>
 *   <li>Precio dinámico por ítem: {@code max(min, 1 - pendiente * volumen / cuota)}, con el volumen vendido por todos
 *       que decae a la mitad cada {@code vidaMedia} horas.</li>
 * </ul>
 * Dinero en centavos; se calcula unidad por unidad para que nadie cruce un tramo o el tope con una venta grande.
 */
final class MarketPricing {

    record Tier(long upToCents, double mult) {}

    /** units = cuántas se pueden vender (puede ser menos de las pedidas por el tope). */
    record Quote(int units, long netCents, double rollingAfter) {}

    private final List<Tier> tiers;
    private final long hardCapCents;
    private final boolean dynamic;
    private final double minMult;
    private final double slope;
    private final double halfLifeMillis;

    MarketPricing(List<Tier> tiers, long hardCapCents, boolean dynamic, double minMult, double slope, double halfLifeHours) {
        this.tiers = List.copyOf(tiers);
        this.hardCapCents = hardCapCents;
        this.dynamic = dynamic;
        this.minMult = minMult;
        this.slope = slope;
        this.halfLifeMillis = Math.max(1, halfLifeHours * 3_600_000d);
    }

    long hardCap() {
        return hardCapCents;
    }

    /** Volumen después de {@code elapsedMillis} sin ventas (decaimiento exponencial). */
    double decay(double rolling, long elapsedMillis) {
        if (elapsedMillis <= 0) {
            return rolling;
        }
        return rolling * Math.pow(0.5, elapsedMillis / halfLifeMillis);
    }

    /** Multiplicador del precio de un ítem según lo vendido por todos. */
    double dynamicMult(double rolling, int quota) {
        if (!dynamic || quota <= 0) {
            return 1;
        }
        return Math.max(minMult, 1 - slope * rolling / quota);
    }

    /** Multiplicador del tramo para alguien que ya ganó {@code earnedCents} hoy; 0 = ya no se le compra. */
    double tierMult(long earnedCents) {
        if (earnedCents >= hardCapCents) {
            return 0;
        }
        for (Tier t : tiers) {
            if (earnedCents < t.upToCents()) {
                return t.mult();
            }
        }
        return 0;
    }

    /**
     * @param earnedToday lo que ya ganó hoy vendiendo (centavos)
     * @param rolling     volumen vendido del ítem (ya con decaimiento)
     * @param unitCents   precio base de una unidad con bonos (evento, profesión), en centavos
     * @param max         unidades que quiere vender
     */
    Quote quote(long earnedToday, double rolling, int quota, double unitCents, int max) {
        double earned = earnedToday;
        double net = 0;
        double r = rolling;
        int units = 0;
        while (units < max && unitCents > 0) {
            double tier = tierMult((long) earned);
            if (tier <= 0) {
                break;
            }
            double pay = Math.min(unitCents * dynamicMult(r, quota) * tier, hardCapCents - earned);
            net += pay;
            earned += pay;
            r += 1;
            units++;
        }
        return new Quote(units, Math.round(net), r);
    }
}
