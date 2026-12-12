package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ModuleRegistryTest {

    /** Módulo falso que cuenta lo que se le pide. */
    static final class FakeModule implements Module {
        final String name;
        final List<String> calls;
        int reloads;
        boolean failOnReload;

        FakeModule(String name, List<String> calls) {
            this.name = name;
            this.calls = calls;
        }

        @Override public String name() { return name; }
        @Override public void enable() { calls.add("enable " + name); }
        @Override public void disable() { calls.add("disable " + name); }
        @Override public void reload() {
            reloads++;
            calls.add("reload " + name);
            if (failOnReload) throw new IllegalStateException("falla a propósito");
        }
    }

    private final List<String> calls = new ArrayList<>();
    private ModuleRegistry registry;
    private FakeModule economia;
    private FakeModule eventos;
    private FakeModule cajas;

    @BeforeEach
    void setUp() {
        Logger log = Logger.getLogger("test");
        log.setUseParentHandlers(false);
        registry = new ModuleRegistry(log);
        economia = new FakeModule("economia", calls);
        eventos = new FakeModule("eventos", calls);
        cajas = new FakeModule("cajas", calls);
        registry.register(economia);
        registry.register(eventos);
        registry.register(cajas);
    }

    @Test
    void reloadOneModuleLeavesTheOthersAlone() {
        assertEquals(ModuleRegistry.Result.OK, registry.reload("eventos"));
        assertEquals(1, eventos.reloads);
        assertEquals(0, economia.reloads);
        assertEquals(0, cajas.reloads);
        assertEquals(List.of("reload eventos"), calls);
    }

    @Test
    void reloadIgnoresCaseAndSpaces() {
        assertEquals(ModuleRegistry.Result.OK, registry.reload(" Economia "));
        assertEquals(1, economia.reloads);
    }

    @Test
    void unknownModuleIsReported() {
        assertEquals(ModuleRegistry.Result.UNKNOWN, registry.reload("nada"));
        assertEquals(List.of(), calls);
    }

    @Test
    void failingModuleDoesNotStopTheRest() {
        eventos.failOnReload = true;
        assertEquals(ModuleRegistry.Result.FAILED, registry.reload("eventos"));
        assertEquals(List.of("eventos"), registry.reloadAll());
        assertEquals(1, economia.reloads);
        assertEquals(1, cajas.reloads);
    }

    @Test
    void enableInOrderDisableInReverse() {
        registry.enableAll();
        registry.disableAll();
        assertEquals(List.of("enable economia", "enable eventos", "enable cajas",
                "disable cajas", "disable eventos", "disable economia"), calls);
    }

    @Test
    void namesKeepRegistrationOrder() {
        assertEquals(List.of("economia", "eventos", "cajas"), registry.names());
    }

    @Test
    void duplicateOrBadNamesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> registry.register(new FakeModule("Eventos", calls)));
        assertThrows(IllegalArgumentException.class, () -> registry.register(new FakeModule("dos palabras", calls)));
        assertThrows(IllegalArgumentException.class, () -> registry.register(new FakeModule(" ", calls)));
    }
}
