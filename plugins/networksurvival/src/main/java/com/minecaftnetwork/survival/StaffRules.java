package com.minecaftnetwork.survival;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/** Modo staff, sin Bukkit: guardar el inventario como bytes, qué movimiento se permite congelado y a quién se congela. */
final class StaffRules {

    /** Cambia si cambia el formato del inventario guardado. */
    static final int FORMAT = 1;
    private static final int MAX_SLOTS = 64;
    private static final int MAX_ITEM_BYTES = 1 << 20;

    private StaffRules() {}

    /**
     * Junta las ranuras del inventario (cada una ya en bytes; null o vacío = ranura vacía) en un solo arreglo:
     * formato, número de ranuras y, por ranura, su largo y sus bytes.
     */
    static byte[] pack(List<byte[]> slots) {
        if (slots.size() > MAX_SLOTS) {
            throw new IllegalArgumentException("demasiadas ranuras: " + slots.size());
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT);
            out.writeInt(slots.size());
            for (byte[] slot : slots) {
                int len = slot == null ? 0 : slot.length;
                out.writeInt(len);
                if (len > 0) {
                    out.write(slot);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Lo contrario de pack: una lista con null en las ranuras vacías. Lanza IllegalArgumentException si está dañado. */
    static List<byte[]> unpack(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException("sin datos");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int format = in.readInt();
            if (format != FORMAT) {
                throw new IllegalArgumentException("formato desconocido: " + format);
            }
            int n = in.readInt();
            if (n < 0 || n > MAX_SLOTS) {
                throw new IllegalArgumentException("ranuras fuera de rango: " + n);
            }
            List<byte[]> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int len = in.readInt();
                if (len < 0 || len > MAX_ITEM_BYTES) {
                    throw new IllegalArgumentException("ranura " + i + " con largo " + len);
                }
                byte[] slot = len == 0 ? null : in.readNBytes(len);
                if (slot != null && slot.length != len) {
                    throw new IllegalArgumentException("ranura " + i + " cortada");
                }
                out.add(slot);
            }
            if (in.available() > 0) {
                throw new IllegalArgumentException("bytes de más al final");
            }
            return out;
        } catch (IOException e) {
            throw new IllegalArgumentException("datos cortados", e);
        }
    }

    /** Congelado: puede girar la cabeza y caer, pero no cambiar de bloque en horizontal ni subir. */
    static boolean frozenMoveAllowed(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        return fromX == toX && fromZ == toZ && toY <= fromY;
    }

    /** Un miembro del staff solo congela o inspecciona a otro del staff si es administrador. */
    static boolean canTarget(boolean targetIsStaff, boolean actorIsAdmin, boolean self) {
        return !self && (!targetIsStaff || actorIsAdmin);
    }
}
