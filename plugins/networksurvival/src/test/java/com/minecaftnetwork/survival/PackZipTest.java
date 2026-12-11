package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackZipTest {

    @TempDir
    Path tmp;

    private Path write(Path base, String rel, String text) throws IOException {
        Path f = base.resolve(rel);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
        return f;
    }

    @Test
    void mismoContenidoMismoHashYNombreConVersion() throws IOException {
        Path a = tmp.resolve("a");
        write(a, "pack.mcmeta", "{\"pack\":{}}");
        write(a, "assets/mcn/textures/x.png", "png");
        Path out = tmp.resolve("out");
        PackZip.Result r1 = PackZip.build(List.of(a), out, "marchitez", 6L << 20);
        PackZip.Result r2 = PackZip.build(List.of(a), out, "marchitez", 6L << 20);
        assertEquals(r1.sha1(), r2.sha1());
        assertTrue(r2.reused());
        assertEquals("marchitez-" + r1.sha1().substring(0, 10) + ".zip", r1.fileName());
        assertEquals(r1.sha1(), PackZip.sha1Hex(Files.readAllBytes(out.resolve(r1.fileName()))));

        write(a, "assets/mcn/textures/x.png", "png2");
        PackZip.Result r3 = PackZip.build(List.of(a), out, "marchitez", 6L << 20);
        assertNotEquals(r1.sha1(), r3.sha1());
        assertTrue(Files.exists(out.resolve(r1.fileName())), "el pack viejo no se borra");
        assertTrue(Files.exists(out.resolve(r3.fileName())));
    }

    @Test
    void laUltimaCarpetaGanaYSeSaltanOcultos() throws IOException {
        Path a = tmp.resolve("a");
        Path b = tmp.resolve("b");
        write(a, "pack.mcmeta", "A");
        write(a, "assets/x.json", "de A");
        write(b, "assets/x.json", "de B");
        write(b, ".git/config", "no");
        write(b, "assets/Thumbs.db", "no");
        PackZip.Result r = PackZip.build(List.of(a, b, tmp.resolve("no-existe")), tmp.resolve("out"), "m", 6L << 20);
        assertEquals(2, r.files());
        try (ZipFile z = new ZipFile(tmp.resolve("out").resolve(r.fileName()).toFile())) {
            assertEquals("de B", new String(z.getInputStream(z.getEntry("assets/x.json")).readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(z.getEntry(".git/config") == null);
        }
    }

    @Test
    void rechazaSinMcmetaODemasiadoGrande() throws IOException {
        Path a = tmp.resolve("a");
        write(a, "assets/x.json", "x");
        IOException e = assertThrows(IOException.class, () -> PackZip.build(List.of(a), tmp.resolve("out"), "m", 6L << 20));
        assertTrue(e.getMessage().contains("pack.mcmeta"));
        write(a, "pack.mcmeta", "x");
        byte[] big = new byte[300_000];
        new java.util.Random(1).nextBytes(big);   // no se comprime
        Files.write(a.resolve("assets/big.bin"), big);
        e = assertThrows(IOException.class, () -> PackZip.build(List.of(a), tmp.resolve("out"), "m", 100_000));
        assertTrue(e.getMessage().contains("máximo"));
        assertFalse(Files.exists(tmp.resolve("out")) && Files.list(tmp.resolve("out")).findAny().isPresent());
    }

    @Test
    void enlace() {
        assertEquals("https://cdn.x/p/m-1.zip", PackZip.url("https://cdn.x/p", "m-1.zip"));
        assertEquals("https://cdn.x/p/m-1.zip", PackZip.url("https://cdn.x/p/ ", "m-1.zip"));
        assertEquals("", PackZip.url("  ", "m-1.zip"));
    }
}
