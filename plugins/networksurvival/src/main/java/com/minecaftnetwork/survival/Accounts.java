package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Saldos de la cartera (wallet) en centavos, en memoria. Es la verdad mientras el servidor corre: cada cambio
 * se valida aquí (nunca baja de 0) y deja un {@link Entry} para el ledger, que {@link EconomyStore} escribe en
 * MariaDB en lote con {@code UPDATE ... WHERE wallet >= ?}. Seguro para varios hilos (Vault puede llamar desde
 * cualquiera). Sin Bukkit para poder probarlo.
 */
final class Accounts {

    enum Flow { GRIFO, SUMIDERO, TRANSFER }

    enum Result { OK, NO_ACCOUNT, INSUFFICIENT, INVALID }

    /**
     * Un movimiento: amount con signo; balanceAfter es el saldo después del cambio.
     * create=true la primera vez que aparece la cuenta (la base de datos debe crear la fila).
     */
    record Entry(UUID uuid, long amount, long balanceAfter, Flow flow, String reason, String ref, UUID txGroup,
                 long timeMillis, boolean create) {}

    private final Map<UUID, Long> wallets = new HashMap<>();
    private final Consumer<Entry> sink;

    Accounts(Consumer<Entry> sink) {
        this.sink = sink;
    }

    /** Carga un saldo que ya existe en la base de datos (no genera movimiento). */
    synchronized void load(UUID id, long wallet) {
        wallets.put(id, wallet);
    }

    synchronized boolean has(UUID id) {
        return wallets.containsKey(id);
    }

    synchronized int size() {
        return wallets.size();
    }

    synchronized OptionalLong wallet(UUID id) {
        Long w = wallets.get(id);
        return w == null ? OptionalLong.empty() : OptionalLong.of(w);
    }

    /** Cuenta nueva con el saldo inicial (un GRIFO "SALDO_INICIAL"). @return false si ya existía */
    synchronized boolean create(UUID id, long start) {
        if (wallets.containsKey(id)) {
            return false;
        }
        wallets.put(id, Math.max(0, start));
        sink.accept(new Entry(id, Math.max(0, start), Math.max(0, start), Flow.GRIFO, "SALDO_INICIAL", null, null,
                System.currentTimeMillis(), true));
        return true;
    }

    synchronized Result deposit(UUID id, long cents, Flow flow, String reason, String ref) {
        if (cents <= 0) {
            return Result.INVALID;
        }
        Long w = wallets.get(id);
        if (w == null) {
            return Result.NO_ACCOUNT;
        }
        long after = Math.addExact(w, cents);
        wallets.put(id, after);
        sink.accept(new Entry(id, cents, after, flow, reason, ref, null, System.currentTimeMillis(), false));
        return Result.OK;
    }

    synchronized Result withdraw(UUID id, long cents, Flow flow, String reason, String ref) {
        if (cents <= 0) {
            return Result.INVALID;
        }
        Long w = wallets.get(id);
        if (w == null) {
            return Result.NO_ACCOUNT;
        }
        if (w < cents) {
            return Result.INSUFFICIENT;
        }
        wallets.put(id, w - cents);
        sink.accept(new Entry(id, -cents, w - cents, flow, reason, ref, null, System.currentTimeMillis(), false));
        return Result.OK;
    }

    /** Pone el saldo exacto (admin). El movimiento es la diferencia. */
    synchronized Result set(UUID id, long cents, String reason) {
        if (cents < 0) {
            return Result.INVALID;
        }
        Long w = wallets.get(id);
        if (w == null) {
            return Result.NO_ACCOUNT;
        }
        long diff = cents - w;
        if (diff == 0) {
            return Result.OK;
        }
        wallets.put(id, cents);
        sink.accept(new Entry(id, diff, cents, diff > 0 ? Flow.GRIFO : Flow.SUMIDERO, reason, null, null,
                System.currentTimeMillis(), false));
        return Result.OK;
    }

    /** Pasa dinero de una cuenta a otra: las dos patas o ninguna, con el mismo txGroup. */
    synchronized Result transfer(UUID from, UUID to, long cents, String reason, String ref) {
        if (cents <= 0 || from.equals(to)) {
            return Result.INVALID;
        }
        Long a = wallets.get(from);
        Long b = wallets.get(to);
        if (a == null || b == null) {
            return Result.NO_ACCOUNT;
        }
        if (a < cents) {
            return Result.INSUFFICIENT;
        }
        long now = System.currentTimeMillis();
        UUID group = UUID.randomUUID();
        wallets.put(from, a - cents);
        wallets.put(to, Math.addExact(b, cents));
        sink.accept(new Entry(from, -cents, a - cents, Flow.TRANSFER, reason, ref, group, now, false));
        sink.accept(new Entry(to, cents, b + cents, Flow.TRANSFER, reason, ref, group, now, false));
        return Result.OK;
    }

    /** Las cuentas con más dinero en cartera. */
    synchronized List<Map.Entry<UUID, Long>> top(int n) {
        List<Map.Entry<UUID, Long>> all = new ArrayList<>(wallets.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue())).toList());
        all.sort(Map.Entry.<UUID, Long>comparingByValue(Comparator.reverseOrder()));
        return all.subList(0, Math.min(n, all.size()));
    }

    synchronized long total() {
        long sum = 0;
        for (long w : wallets.values()) {
            sum += w;
        }
        return sum;
    }
}
