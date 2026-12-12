package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AccountsTest {

    private final ConcurrentLinkedQueue<Accounts.Entry> ledger = new ConcurrentLinkedQueue<>();
    private final Accounts accounts = new Accounts(ledger::add);
    private final UUID ana = UUID.randomUUID();
    private final UUID beto = UUID.randomUUID();

    @Test
    void newAccountGetsStartingBalanceAsFaucet() {
        assertTrue(accounts.create(ana, 50_000));
        assertFalse(accounts.create(ana, 50_000));
        assertEquals(50_000, accounts.wallet(ana).getAsLong());
        Accounts.Entry e = ledger.poll();
        assertEquals(Accounts.Flow.GRIFO, e.flow());
        assertEquals("SALDO_INICIAL", e.reason());
        assertTrue(e.create());
    }

    @Test
    void insufficientBalanceChangesNothing() {
        accounts.load(ana, 1_000);
        accounts.load(beto, 0);
        assertEquals(Accounts.Result.INSUFFICIENT, accounts.transfer(ana, beto, 1_001, "PAY", null));
        assertEquals(Accounts.Result.INSUFFICIENT, accounts.withdraw(ana, 1_001, Accounts.Flow.SUMIDERO, "TEST", null));
        assertEquals(1_000, accounts.wallet(ana).getAsLong());
        assertEquals(0, accounts.wallet(beto).getAsLong());
        assertTrue(ledger.isEmpty());
    }

    @Test
    void transferMovesExactCentsWithTwoLegsInOneGroup() {
        accounts.load(ana, 1_050);
        accounts.load(beto, 0);
        assertEquals(Accounts.Result.OK, accounts.transfer(ana, beto, 1_050, "PAY", null));
        assertEquals(0, accounts.wallet(ana).getAsLong());
        assertEquals(1_050, accounts.wallet(beto).getAsLong());
        Accounts.Entry out = ledger.poll();
        Accounts.Entry in = ledger.poll();
        assertEquals(-1_050, out.amount());
        assertEquals(1_050, in.amount());
        assertEquals(out.txGroup(), in.txGroup());
        assertEquals(0, out.balanceAfter());
        assertEquals(1_050, in.balanceAfter());
    }

    @Test
    void invalidAndUnknownAccountsAreRejected() {
        accounts.load(ana, 100);
        assertEquals(Accounts.Result.INVALID, accounts.transfer(ana, ana, 10, "PAY", null));
        assertEquals(Accounts.Result.INVALID, accounts.transfer(ana, beto, 0, "PAY", null));
        assertEquals(Accounts.Result.INVALID, accounts.deposit(ana, -5, Accounts.Flow.GRIFO, "X", null));
        assertEquals(Accounts.Result.NO_ACCOUNT, accounts.transfer(ana, beto, 10, "PAY", null));
        assertEquals(Accounts.Result.NO_ACCOUNT, accounts.withdraw(beto, 10, Accounts.Flow.SUMIDERO, "X", null));
        assertTrue(ledger.isEmpty());
    }

    @Test
    void adminSetRecordsTheDifference() {
        accounts.load(ana, 500);
        accounts.set(ana, 200, "ADMIN");
        Accounts.Entry e = ledger.poll();
        assertEquals(-300, e.amount());
        assertEquals(Accounts.Flow.SUMIDERO, e.flow());
        assertEquals(200, accounts.wallet(ana).getAsLong());
    }

    /** 8 hilos pagándose al azar: nunca hay saldo negativo y el dinero total no cambia. */
    @Test
    void concurrentTransfersNeverCreateOrDestroyMoney() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            UUID id = UUID.randomUUID();
            accounts.load(id, 10_000);
            ids.add(id);
        }
        long before = accounts.total();
        AtomicInteger ok = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        for (int t = 0; t < 8; t++) {
            pool.submit(() -> {
                start.await();
                ThreadLocalRandom r = ThreadLocalRandom.current();
                for (int i = 0; i < 5_000; i++) {
                    UUID a = ids.get(r.nextInt(ids.size()));
                    UUID b = ids.get(r.nextInt(ids.size()));
                    if (accounts.transfer(a, b, r.nextLong(1, 3_000), "PAY", null) == Accounts.Result.OK) {
                        ok.incrementAndGet();
                    }
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(before, accounts.total());
        for (UUID id : ids) {
            assertTrue(accounts.wallet(id).getAsLong() >= 0);
        }
        assertEquals(ok.get() * 2, ledger.size());
        // cada grupo suma cero y el último balanceAfter de cada cuenta coincide con su saldo
        Map<UUID, Long> groups = new HashMap<>();
        Map<UUID, Long> last = new HashMap<>();
        for (Accounts.Entry e : ledger) {
            groups.merge(e.txGroup(), e.amount(), Long::sum);
            last.put(e.uuid(), e.balanceAfter());
            assertTrue(e.balanceAfter() >= 0);
        }
        groups.values().forEach(sum -> assertEquals(0L, sum));
        last.forEach((id, after) -> assertEquals(accounts.wallet(id).getAsLong(), after));
    }
}
