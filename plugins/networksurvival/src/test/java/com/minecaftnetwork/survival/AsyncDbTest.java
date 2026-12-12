package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AsyncDbTest {

    /** Conexión falsa que anota commit, rollback y close. */
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> dbThread = new AtomicReference<>();
    private final Executor main = Executors.newSingleThreadExecutor(r -> new Thread(r, "fake-main"));
    private final AsyncDb db = new AsyncDb(fakeSource(), 2, main, quietLogger());

    @AfterEach
    void tearDown() {
        db.shutdown(2);
    }

    @Test
    void transactionCommitsAndClosesTheConnection() throws Exception {
        assertEquals(42, db.transaction(c -> 42).get(2, TimeUnit.SECONDS));
        assertEquals(List.of("autocommit false", "commit", "autocommit true", "close"), calls);
    }

    @Test
    void transactionRollsBackOnError() {
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> db.transaction(c -> { throw new SQLException("saldo insuficiente"); }).get(2, TimeUnit.SECONDS));
        assertInstanceOf(SQLException.class, AsyncDb.unwrap(e.getCause()));
        assertEquals(List.of("autocommit false", "rollback", "autocommit true", "close"), calls);
    }

    @Test
    void queriesRunOffTheMainThreadAndResultsComeBackOnIt() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> callbackThread = new AtomicReference<>();
        db.onMain(db.query(c -> {
            dbThread.set(Thread.currentThread().getName());
            return "ok";
        }), value -> {
            callbackThread.set(Thread.currentThread().getName());
            done.countDown();
        }, "prueba");
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertTrue(dbThread.get().startsWith("Botanic-AsyncDb-"));
        assertEquals("fake-main", callbackThread.get());
        assertNotEquals(Thread.currentThread().getName(), dbThread.get());
        assertEquals(List.of("close"), calls);
    }

    private DataSource fakeSource() {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getConnection" -> fakeConnection();
                    case "getLogWriter" -> new PrintWriter(System.out);
                    default -> null;
                });
    }

    private Connection fakeConnection() {
        boolean[] auto = {true};
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAutoCommit" -> auto[0];
                    case "setAutoCommit" -> {
                        auto[0] = (Boolean) args[0];
                        calls.add("autocommit " + auto[0]);
                        yield null;
                    }
                    case "commit", "rollback", "close" -> {
                        calls.add(method.getName());
                        yield null;
                    }
                    default -> null;
                });
    }

    private static Logger quietLogger() {
        Logger log = Logger.getLogger("asyncdb-test");
        log.setUseParentHandlers(false);
        return log;
    }
}
