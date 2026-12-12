package com.minecaftnetwork.survival;

/**
 * T3.4: reglas puras de las parcelas: cuánto se destruye en cada venta o alquiler y en qué estado queda una parcela con
 * deudas. Dinero en centavos.
 *
 * <p>Morosidad: desde que vence el alquiler o empieza a deber impuestos corre la gracia ({@code gracia} días, la parcela
 * queda MOROSA); después se CONGELA (el dueño no construye pero puede sacar sus cosas) y, pasados {@code desalojo}
 * días más, se DESALOJA (vuelve a estar libre y lo que haya en sus cofres va al buzón del dueño).
 */
final class PlotRules {

    enum State { OCUPADA, MOROSA, CONGELADA, DESALOJO }

    record Split(long toSeller, long burned) {}

    private PlotRules() {}

    /** Reparto de un pago: rate (0.10 = 10 %) se destruye, el resto va al vendedor o a la tesorería. */
    static Split split(long price, double rate) {
        long p = Math.max(0, price);
        long burned = Math.round(p * Math.max(0, Math.min(1, rate)));
        return new Split(p - burned, burned);
    }

    /**
     * Estado de una parcela con dueño. overdueSince: desde cuándo debe (alquiler vencido o primer impuesto sin pagar),
     * 0 si no debe nada.
     */
    static State state(long overdueSince, long now, int graceDays, int evictDays) {
        if (overdueSince <= 0 || now < overdueSince) {
            return State.OCUPADA;
        }
        long grace = graceDays * 86_400_000L;
        long evict = evictDays * 86_400_000L;
        long late = now - overdueSince;
        if (late < grace) {
            return State.MOROSA;
        }
        return late < grace + evict ? State.CONGELADA : State.DESALOJO;
    }

    /** Desde cuándo debe: el más antiguo entre el alquiler vencido (rentPaidUntil, 0 si no es alquiler) y la deuda de impuestos. */
    static long overdueSince(long rentPaidUntil, long now, long taxDebt, long taxDebtSince) {
        long a = rentPaidUntil > 0 && rentPaidUntil <= now ? rentPaidUntil : 0;
        long b = taxDebt > 0 && taxDebtSince > 0 ? taxDebtSince : 0;
        if (a == 0) {
            return b;
        }
        return b == 0 ? a : Math.min(a, b);
    }

    /** Nuevo vencimiento al pagar una semana de alquiler: se suma a lo que quede (o desde ahora si ya venció). */
    static long renew(long rentPaidUntil, long now) {
        return Math.max(rentPaidUntil, now) + 7L * 86_400_000L;
    }

    /** Impuesto diario de una parcela según su tipo (multiplicador de cuota). */
    static long dailyTax(long cityTax, double multiplier) {
        return Math.round(Math.max(0, cityTax) * Math.max(0, multiplier));
    }
}
