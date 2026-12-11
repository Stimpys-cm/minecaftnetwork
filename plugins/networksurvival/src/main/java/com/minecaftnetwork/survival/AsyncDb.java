package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * Consultas en un executor propio (nunca en el main thread) con conexiones del pool.
 * El resultado se puede devolver al main thread con {@link #onMain}. No depende de Bukkit: el
 * "main thread" llega como un {@link Executor} (en el plugin, el scheduler de Paper).
 */
final class AsyncDb {

    @FunctionalInterface
    interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private final DataSource source;
    private final ExecutorService executor;
    private final Executor mainThread;
    private final Logger log;

    AsyncDb(DataSource source, int threads, Executor mainThread, Logger log) {
        this.source = source;
        this.mainThread = mainThread;
        this.log = log;
        AtomicInteger n = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(Math.max(1, threads), r -> {
            Thread t = new Thread(r, "Botanic-AsyncDb-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** Una consulta con autocommit. */
    <T> CompletableFuture<T> query(SqlWork<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = source.getConnection()) {
                return work.run(c);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    /** Todo en una transacción: COMMIT si termina bien, ROLLBACK si lanza cualquier error. */
    <T> CompletableFuture<T> transaction(SqlWork<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = source.getConnection()) {
                boolean auto = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    T result = work.run(c);
                    c.commit();
                    return result;
                } catch (SQLException | RuntimeException e) {
                    rollbackQuietly(c);
                    throw e;
                } finally {
                    c.setAutoCommit(auto);
                }
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    /** Ejecuta {@code then} en el main thread con el resultado; los errores van a la consola. */
    <T> void onMain(CompletableFuture<T> future, Consumer<T> then, String what) {
        future.whenComplete((value, error) -> {
            if (error != null) {
                log.log(Level.WARNING, "Error de base de datos en " + what, unwrap(error));
            } else {
                mainThread.execute(() -> then.accept(value));
            }
        });
    }

    /** Espera a que terminen las consultas en curso (al apagar). */
    void shutdown(int seconds) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(seconds, TimeUnit.SECONDS)) {
                log.warning("AsyncDb: quedaron consultas sin terminar al apagar.");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    static Throwable unwrap(Throwable e) {
        return e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
    }

    private void rollbackQuietly(Connection c) {
        try {
            c.rollback();
        } catch (SQLException e) {
            log.log(Level.WARNING, "No se pudo hacer ROLLBACK", e);
        }
    }
}
