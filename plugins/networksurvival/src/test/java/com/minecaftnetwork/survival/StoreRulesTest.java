package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class StoreRulesTest {

    @Test
    void avisoDeGastoMensual() {
        long limit = StoreRules.cents(1800);   // ≈ 100 USD
        assertFalse(StoreRules.warn(StoreRules.cents(1000), StoreRules.cents(79), limit));
        assertTrue(StoreRules.warn(StoreRules.cents(1750), StoreRules.cents(79), limit), "esta compra pasa el límite");
        assertTrue(StoreRules.warn(StoreRules.cents(1800), StoreRules.cents(49), limit), "ya lo había pasado");
        assertFalse(StoreRules.warn(StoreRules.cents(5000), StoreRules.cents(49), 0), "0 = sin aviso");
        ZoneId mx = ZoneId.of("America/Mexico_City");
        assertEquals(ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, mx).toInstant().toEpochMilli(),
                StoreRules.monthStart(LocalDate.of(2026, 12, 12), mx));
    }

    @Test
    void estadosDePago() {
        assertEquals(4990, StoreRules.cents(49.90));
        assertEquals(StoreRules.Outcome.PAID, StoreRules.stripe("complete", "paid", 4900, 4900));
        assertEquals(StoreRules.Outcome.PENDING, StoreRules.stripe("complete", "paid", 100, 4900), "monto distinto: no se entrega");
        assertEquals(StoreRules.Outcome.PENDING, StoreRules.stripe("complete", "unpaid", 4900, 4900), "OXXO sin pagar aún");
        assertEquals(StoreRules.Outcome.PENDING, StoreRules.stripe("open", "unpaid", 4900, 4900));
        assertEquals(StoreRules.Outcome.EXPIRED, StoreRules.stripe("expired", "unpaid", 4900, 4900));
        assertEquals(StoreRules.Outcome.PAID, StoreRules.clip("CHECKOUT_COMPLETED"));
        assertEquals(StoreRules.Outcome.PENDING, StoreRules.clip("CHECKOUT_PENDING"));
        assertEquals(StoreRules.Outcome.EXPIRED, StoreRules.clip("CHECKOUT_EXPIRED"));
        assertEquals("stripe", StoreRules.provider(StoreRules.transactionId("stripe", "cs_1:x")));
        assertEquals("cs_1:x", StoreRules.providerId("stripe:cs_1:x"));
    }
}
