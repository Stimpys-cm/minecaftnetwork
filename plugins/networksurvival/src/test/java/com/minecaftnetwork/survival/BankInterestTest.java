package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BankInterestTest {

    @Test
    void interestNeedsAMissionAndActiveTime() {
        assertFalse(BankInterest.eligible(false, 3600, 1800));   // sin misión
        assertFalse(BankInterest.eligible(true, 1799, 1800));    // poco tiempo activo
        assertTrue(BankInterest.eligible(true, 1800, 1800));
    }
}
