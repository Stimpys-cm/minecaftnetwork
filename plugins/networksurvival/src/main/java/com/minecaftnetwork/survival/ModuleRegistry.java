package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lista ordenada de módulos. Un módulo que falla se registra en el log y no detiene a los demás.
 * No depende de Bukkit para poder probarse sin servidor.
 */
final class ModuleRegistry {

    enum Result { OK, UNKNOWN, FAILED }

    private final Map<String, Module> modules = new LinkedHashMap<>();
    private final Logger log;

    ModuleRegistry(Logger log) {
        this.log = log;
    }

    void register(Module module) {
        String key = key(module.name());
        if (key.isEmpty() || key.contains(" ")) {
            throw new IllegalArgumentException("Nombre de módulo inválido: '" + module.name() + "'");
        }
        if (modules.putIfAbsent(key, module) != null) {
            throw new IllegalArgumentException("Módulo repetido: " + key);
        }
    }

    /** Nombres en el orden en que se registraron (para el autocompletado). */
    List<String> names() {
        return List.copyOf(modules.keySet());
    }

    boolean has(String name) {
        return modules.containsKey(key(name));
    }

    /** @return los nombres de los módulos que fallaron */
    List<String> enableAll() {
        List<String> failed = new ArrayList<>();
        for (Module m : modules.values()) {
            if (!run(m, "activar", m::enable)) failed.add(m.name());
        }
        return failed;
    }

    /** Desactiva en orden inverso al de registro. @return los que fallaron */
    List<String> disableAll() {
        List<Module> reversed = new ArrayList<>(modules.values());
        Collections.reverse(reversed);
        List<String> failed = new ArrayList<>();
        for (Module m : reversed) {
            if (!run(m, "desactivar", m::disable)) failed.add(m.name());
        }
        return failed;
    }

    /** Recarga solo ese módulo; los demás no se tocan. */
    Result reload(String name) {
        Module m = modules.get(key(name));
        if (m == null) return Result.UNKNOWN;
        return run(m, "recargar", m::reload) ? Result.OK : Result.FAILED;
    }

    /** @return los nombres de los módulos que fallaron */
    List<String> reloadAll() {
        List<String> failed = new ArrayList<>();
        for (Module m : modules.values()) {
            if (!run(m, "recargar", m::reload)) failed.add(m.name());
        }
        return failed;
    }

    private boolean run(Module m, String action, Runnable task) {
        try {
            task.run();
            return true;
        } catch (RuntimeException | LinkageError e) {
            log.log(Level.SEVERE, "No se pudo " + action + " el módulo " + m.name(), e);
            return false;
        }
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }
}
