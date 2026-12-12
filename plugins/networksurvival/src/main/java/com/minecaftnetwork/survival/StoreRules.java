package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.ZoneId;

/** T6.1/T6.3: reglas puras de la tienda propia (Stripe y Clip). Sin Bukkit. */
final class StoreRules {

    private StoreRules() {}

    enum Outcome { PAID, PENDING, EXPIRED }

    /** Pesos del config a centavos (redondeo normal). */
    static long cents(double pesos) {
        return Math.round(pesos * 100);
    }

    /** "stripe:cs_..." o "clip:abc": el id de transacción único (store_purchases.transaction_id). */
    static String transactionId(String provider, String id) {
        return provider + ":" + id;
    }

    static String provider(String transactionId) {
        int i = transactionId.indexOf(':');
        return i < 0 ? "" : transactionId.substring(0, i);
    }

    static String providerId(String transactionId) {
        return transactionId.substring(transactionId.indexOf(':') + 1);
    }

    /**
     * Stripe Checkout Session: pagado con status "complete" y payment_status "paid" (y el monto que se pidió). Con OXXO
     * la sesión queda "complete" y "unpaid" hasta que se paga en la tienda: sigue pendiente.
     */
    static Outcome stripe(String status, String paymentStatus, long amountTotal, long expectedCents) {
        if ("complete".equals(status) && "paid".equals(paymentStatus)) {
            return amountTotal == expectedCents ? Outcome.PAID : Outcome.PENDING;
        }
        return "expired".equals(status) ? Outcome.EXPIRED : Outcome.PENDING;
    }

    /** Clip (Checkout redireccionado): solo CHECKOUT_COMPLETED es pagado; cancelado o vencido ya no se cobra. */
    static Outcome clip(String status) {
        if ("CHECKOUT_COMPLETED".equals(status)) {
            return Outcome.PAID;
        }
        return "CHECKOUT_CANCELLED".equals(status) || "CHECKOUT_EXPIRED".equals(status) ? Outcome.EXPIRED : Outcome.PENDING;
    }

    /**
     * Aviso de gasto responsable: true si con esta compra el mes llega o pasa el límite (0 = sin aviso). Solo avisa:
     * no bloquea la compra.
     */
    static boolean warn(long spentThisMonthCents, long priceCents, long limitCents) {
        return limitCents > 0 && spentThisMonthCents + priceCents >= limitCents;
    }

    /** Inicio del mes (milisegundos) en esa zona. */
    static long monthStart(LocalDate today, ZoneId zone) {
        return today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli();
    }
}
