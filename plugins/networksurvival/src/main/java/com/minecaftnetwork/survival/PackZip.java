package com.minecaftnetwork.survival;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * T4.7: arma el Pack Marchitez juntando varias carpetas (la propia y la que genera el plugin de modelos). Sin Bukkit:
 * se prueba solo.
 *
 * <ul>
 *   <li>Si dos carpetas traen el mismo archivo, gana la que va después en la lista.</li>
 *   <li>El zip sale igual byte a byte con el mismo contenido (orden fijo y fecha fija), así el SHA-1 solo cambia si
 *       cambia algo de verdad.</li>
 *   <li>El nombre lleva la versión: {@code <prefijo>-<10 primeras letras del SHA-1>.zip}. Nunca se reemplaza un pack
 *       con el mismo nombre por otro distinto, y los viejos no se borran.</li>
 *   <li>Pide pack.mcmeta en la raíz y no pasa del tamaño máximo (6 MB por defecto).</li>
 * </ul>
 */
final class PackZip {

    /** Fecha fija de cada entrada (1 ene 2020) para que el zip no cambie si el contenido no cambia. */
    private static final long FIXED_TIME = 1_577_836_800_000L;

    record Result(String fileName, String sha1, long bytes, int files, boolean reused) {}

    private PackZip() {}

    /** Junta las carpetas (las que no existen se saltan) y escribe el zip en outDir. Lanza IOException con el motivo. */
    static Result build(List<Path> sources, Path outDir, String prefix, long maxBytes) throws IOException {
        Map<String, Path> files = new TreeMap<>();
        for (Path src : sources) {
            if (src == null || !Files.isDirectory(src)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(src)) {
                for (Path f : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                    String rel = src.relativize(f).toString().replace('\\', '/');
                    if (hidden(rel)) {
                        continue;
                    }
                    files.put(rel, f);
                }
            }
        }
        if (!files.containsKey("pack.mcmeta")) {
            throw new IOException("falta pack.mcmeta en la raíz de alguna carpeta del pack");
        }
        byte[] zip = zip(files);
        if (zip.length > maxBytes) {
            throw new IOException("el pack pesa " + kb(zip.length) + " KB y el máximo es " + kb(maxBytes) + " KB");
        }
        String sha1 = sha1Hex(zip);
        String name = fileName(prefix, sha1);
        Files.createDirectories(outDir);
        Path target = outDir.resolve(name);
        if (Files.exists(target)) {
            if (!sha1Hex(Files.readAllBytes(target)).equals(sha1)) {
                throw new IOException(name + " ya existe con otro contenido; no se reemplaza");
            }
            return new Result(name, sha1, zip.length, files.size(), true);
        }
        Path tmp = outDir.resolve(name + ".tmp");
        Files.write(tmp, zip);
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        return new Result(name, sha1, zip.length, files.size(), false);
    }

    private static boolean hidden(String rel) {
        for (String part : rel.split("/")) {
            if (part.startsWith(".") || part.equalsIgnoreCase("Thumbs.db") || part.equalsIgnoreCase("desktop.ini")) {
                return true;
            }
        }
        return false;
    }

    private static byte[] zip(Map<String, Path> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.setLevel(9);
            for (Map.Entry<String, Path> e : files.entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(FIXED_TIME);
                z.putNextEntry(entry);
                z.write(Files.readAllBytes(e.getValue()));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static String fileName(String prefix, String sha1) {
        return prefix + "-" + sha1.substring(0, 10) + ".zip";
    }

    /** Enlace del pack: base + nombre (con una sola barra entre medias). */
    static String url(String base, String fileName) {
        String b = base == null ? "" : base.trim();
        if (b.isEmpty()) {
            return "";
        }
        return (b.endsWith("/") ? b : b + "/") + fileName;
    }

    static String sha1Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long kb(long bytes) {
        return (bytes + 1023) / 1024;
    }
}
