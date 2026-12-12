package com.minecaftnetwork.survival;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.TreeMap;

/**
 * Bloques puestos por jugadores dentro de un chunk (T2.1), sin Bukkit. Un bit por bloque, guardado solo para las
 * secciones de 16×16×16 que tienen alguna marca (512 bytes cada una). Formato en el PDC del chunk:
 * {@code [versión=1] ([secciónY: byte] [64 longs])*}.
 */
final class PlacedBits {

    private static final byte VERSION = 1;
    private final Map<Integer, long[]> sections = new TreeMap<>();

    private static int index(int x, int y, int z) {
        return ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
    }

    /** x y z del mundo (solo cuentan los 4 bits bajos de x y z; y completo). */
    void set(int x, int y, int z) {
        int i = index(x, y, z);
        sections.computeIfAbsent(y >> 4, k -> new long[64])[i >>> 6] |= 1L << (i & 63);
    }

    void clear(int x, int y, int z) {
        long[] s = sections.get(y >> 4);
        if (s == null) {
            return;
        }
        int i = index(x, y, z);
        s[i >>> 6] &= ~(1L << (i & 63));
        for (long w : s) {
            if (w != 0) {
                return;
            }
        }
        sections.remove(y >> 4);
    }

    boolean get(int x, int y, int z) {
        long[] s = sections.get(y >> 4);
        if (s == null) {
            return false;
        }
        int i = index(x, y, z);
        return (s[i >>> 6] & (1L << (i & 63))) != 0;
    }

    boolean isEmpty() {
        return sections.isEmpty();
    }

    int count() {
        int n = 0;
        for (long[] s : sections.values()) {
            for (long w : s) {
                n += Long.bitCount(w);
            }
        }
        return n;
    }

    byte[] toBytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 + sections.size() * 513);
        out.write(VERSION);
        ByteBuffer buf = ByteBuffer.allocate(512);
        for (Map.Entry<Integer, long[]> e : sections.entrySet()) {
            out.write(e.getKey().byteValue());
            buf.clear();
            for (long w : e.getValue()) {
                buf.putLong(w);
            }
            out.write(buf.array(), 0, 512);
        }
        return out.toByteArray();
    }

    /** Lee lo guardado; datos dañados o de otra versión = chunk sin marcas (nunca lanza). */
    static PlacedBits fromBytes(byte[] data) {
        PlacedBits bits = new PlacedBits();
        if (data == null || data.length < 1 || data[0] != VERSION || (data.length - 1) % 513 != 0) {
            return bits;
        }
        ByteBuffer buf = ByteBuffer.wrap(data, 1, data.length - 1);
        while (buf.remaining() >= 513) {
            int sy = buf.get();
            long[] s = new long[64];
            boolean any = false;
            for (int i = 0; i < 64; i++) {
                s[i] = buf.getLong();
                any |= s[i] != 0;
            }
            if (any) {
                bits.sections.put(sy, s);
            }
        }
        return bits;
    }
}
