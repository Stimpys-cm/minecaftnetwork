package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FaucetPolicyTest {

    private final FaucetPolicy policy = new FaucetPolicy(2, 30 * 60, 24 * 3600);
    private final UUID main = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID alt = UUID.randomUUID();

    @Test
    void onlyTheTwoOldestAccountsPerConnectionGetFaucets() {
        List<FaucetPolicy.Account> ip = List.of(
                new FaucetPolicy.Account(main, main, 1_000),
                new FaucetPolicy.Account(second, second, 2_000),
                new FaucetPolicy.Account(alt, alt, 3_000));
        assertTrue(policy.ipAllows(main, ip));
        assertTrue(policy.ipAllows(second, ip));
        assertFalse(policy.ipAllows(alt, ip));
    }

    @Test
    void linkedJavaAndBedrockCountAsOnePerson() {
        UUID bedrock = UUID.randomUUID();
        List<FaucetPolicy.Account> ip = List.of(
                new FaucetPolicy.Account(main, main, 1_000),
                new FaucetPolicy.Account(bedrock, main, 1_500),   // vinculada a main
                new FaucetPolicy.Account(second, second, 2_000));
        assertTrue(policy.ipAllows(main, ip));
        assertTrue(policy.ipAllows(second, ip));   // sigue entrando: Java + Bedrock son una persona
    }

    @Test
    void unknownConnectionDoesNotPunish() {
        assertTrue(policy.ipAllows(alt, List.of()));
    }

    @Test
    void faucetsNeedActiveTimeInTheLast24Hours() {
        List<FaucetPolicy.Account> ip = List.of(new FaucetPolicy.Account(main, main, 1_000));
        assertFalse(policy.faucet(main, ip, 29 * 60));
        assertTrue(policy.faucet(main, ip, 30 * 60));
    }

    @Test
    void altWithEnoughTimeStillBlocked() {
        List<FaucetPolicy.Account> ip = List.of(
                new FaucetPolicy.Account(main, main, 1_000),
                new FaucetPolicy.Account(second, second, 2_000),
                new FaucetPolicy.Account(alt, alt, 3_000));
        assertFalse(policy.faucet(alt, ip, 10 * 3600));
    }

    @Test
    void newAccountsCannotPayUntil24ActiveHours() {
        assertFalse(policy.canPay(23 * 3600));
        assertTrue(policy.canPay(24 * 3600));
    }

    @Test
    void last24hTakesTheRemainingPartOfYesterday() {
        assertEquals(600 + 1800, FaucetPolicy.last24h(600, 3600, 0.5));
        assertEquals(600, FaucetPolicy.last24h(600, 3600, 1.0));
        assertEquals(600 + 3600, FaucetPolicy.last24h(600, 3600, 0.0));
    }

    @Test
    void zeroLimitMeansNoIpLimit() {
        FaucetPolicy open = new FaucetPolicy(0, 0, 0);
        assertTrue(open.ipAllows(alt, List.of(new FaucetPolicy.Account(main, main, 1), new FaucetPolicy.Account(alt, alt, 2))));
    }
}
