package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * T6.2: reglas puras de los boosters globales. Se encolan (no se apilan): de cada tipo corre a la vez solo
 * {@code concurrent}; el siguiente empieza cuando termina el anterior. La esencia tiene un tope de minutos por día.
 */
final class BoosterRules {

    private BoosterRules() {}

    static final String ESSENCE = "ESENCIA";

    /** Una fila de boosters_queue. started/ends = 0 si todavía no empieza (milisegundos). */
    record Row(long id, String type, int minutes, long queued, long started, long ends) {

        boolean pending() {
            return started == 0;
        }

        boolean activeAt(long now) {
            return started > 0 && started <= now && now < ends;
        }
    }

    /**
     * Boosters que empiezan ahora. Por tipo, mientras haya hueco, el más antiguo de la cola. La esencia no empieza si
     * con sus minutos el día pasaría de {@code maxEssenceMinutes} (espera al día siguiente).
     *
     * @param essenceUsedToday minutos de esencia que ya empezaron hoy
     */
    static List<Row> toStart(List<Row> rows, long now, int concurrent, int maxEssenceMinutes, int essenceUsedToday) {
        List<Row> out = new ArrayList<>();
        List<Row> pending = new ArrayList<>(rows.stream().filter(Row::pending).toList());
        pending.sort(Comparator.comparingLong(Row::queued).thenComparingLong(Row::id));
        int essence = essenceUsedToday;
        for (Row r : pending) {
            long running = rows.stream().filter(x -> x.type().equals(r.type()) && x.activeAt(now)).count()
                    + out.stream().filter(x -> x.type().equals(r.type())).count();
            if (running >= Math.max(1, concurrent)) {
                continue;
            }
            if (r.type().equals(ESSENCE)) {
                if (maxEssenceMinutes > 0 && essence + r.minutes() > maxEssenceMinutes) {
                    continue;
                }
                essence += r.minutes();
            }
            out.add(r);
        }
        return out;
    }

    /** Minutos de los boosters de ese tipo que empezaron entre {@code from} (incluido) y {@code to} (excluido). */
    static int startedMinutes(List<Row> rows, String type, long from, long to) {
        int n = 0;
        for (Row r : rows) {
            if (r.type().equals(type) && r.started() >= from && r.started() < to) {
                n += r.minutes();
            }
        }
        return n;
    }

    /** Multiplicador del tipo ahora: el del config si hay uno activo, si no 1. */
    static double multiplier(List<Row> rows, String type, long now, double configured) {
        for (Row r : rows) {
            if (r.type().equals(type) && r.activeAt(now)) {
                return Math.max(1, configured);
            }
        }
        return 1;
    }

    /** Lugar en la cola (1 = el siguiente) de un booster pendiente de ese tipo, o 0. */
    static int position(List<Row> rows, long id) {
        Row me = rows.stream().filter(r -> r.id() == id).findFirst().orElse(null);
        if (me == null || !me.pending()) {
            return 0;
        }
        return (int) rows.stream().filter(r -> r.pending() && r.type().equals(me.type())
                && (r.queued() < me.queued() || (r.queued() == me.queued() && r.id() <= me.id()))).count();
    }
}
