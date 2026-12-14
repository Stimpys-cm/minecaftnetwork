package com.minecaftnetwork.survival;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Botanic Protection: cuenta, por jugador, las vetas de menas valiosas y la piedra que rompe en una ventana de tiempo.
 * Quien usa xray va directo a las menas: muchas vetas con muy poca piedra rota entre ellas.
 * Lógica pura (sin Bukkit) para poder probarla.
 */
final class XrayRules {

    /** Umbrales; vienen de anti-xray.alertas en config.yml. */
    record Limits(long windowMs, int minVeins, int stonePerVein) {
    }

    /** Resultado de la última evaluación. */
    record Verdict(boolean suspicious, int veins, int stone) {
    }

    private record Ore(long at, String type, int x, int y, int z) {
    }

    private final Deque<Long> stone = new ArrayDeque<>();
    private final Deque<Ore> veins = new ArrayDeque<>();   // una entrada por veta (la primera mena)
    private Ore last;   // última mena rota, para juntar las de la misma veta

    void stone(long now) {
        stone.addLast(now);
    }

    /**
     * Una mena valiosa rota. Si está a 3 bloques o menos de la anterior del mismo tipo, es la misma veta.
     * @return true si empieza una veta nueva
     */
    boolean ore(String type, int x, int y, int z, long now) {
        Ore o = new Ore(now, type, x, y, z);
        boolean sameVein = last != null && last.type.equals(type)
                && Math.abs(last.x - x) <= 3 && Math.abs(last.y - y) <= 3 && Math.abs(last.z - z) <= 3;
        last = o;
        if (!sameVein) {
            veins.addLast(o);
        }
        return !sameVein;
    }

    Verdict check(long now, Limits l) {
        long from = now - l.windowMs();
        while (!stone.isEmpty() && stone.peekFirst() < from) {
            stone.pollFirst();
        }
        while (!veins.isEmpty() && veins.peekFirst().at < from) {
            veins.pollFirst();
        }
        int v = veins.size();
        int s = stone.size();
        boolean sus = v >= l.minVeins() && s < (long) v * l.stonePerVein();
        return new Verdict(sus, v, s);
    }

    boolean idle(long now, long windowMs) {
        return (stone.isEmpty() || stone.peekLast() < now - windowMs) && (veins.isEmpty() || veins.peekLast().at < now - windowMs);
    }
}
