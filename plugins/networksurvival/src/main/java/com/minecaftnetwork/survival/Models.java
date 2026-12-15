package com.minecaftnetwork.survival;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.plugin.Plugin;

/**
 * Modelos 3D sobre mobs vanilla (T4.1). Siempre hay un mob vanilla de base: si no hay plugin de modelos (o falla), se
 * ve el mob normal y todo sigue funcionando. {@code modelos.proveedor}: bettermodel (por defecto), modelengine (aún
 * sin implementar: cae a vanilla) o vanilla. Se elige con {@link ModelSelect} al encender y con {@code ns reload modelos}.
 * BetterModel se usa por reflexión (sin dependencia al compilar), igual que GriefPrevention.
 */
final class Models implements Listener {

    /** Un proveedor de modelos. attach devuelve false si no pudo (el mob queda vanilla). */
    interface Provider {
        String id();

        boolean available();

        boolean attach(Entity base, String model);

        void detach(Entity base);
    }

    /** Sin modelos: el mob vanilla tal cual. */
    static class Vanilla implements Provider {
        @Override
        public String id() {
            return ModelSelect.VANILLA;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public boolean attach(Entity base, String model) {
            return false;
        }

        @Override
        public void detach(Entity base) { }
    }

    /** ModelEngine: pendiente (stub). Nunca está disponible, así que se usa vanilla. */
    static final class ModelEngineStub extends Vanilla {
        @Override
        public String id() {
            return ModelSelect.MODELENGINE;
        }

        @Override
        public boolean available() {
            return false;
        }
    }

    /**
     * BetterModel 2.x y 3.x: {@code BetterModel.model(nombre)} → Optional de renderer; {@code renderer.getOrCreate(BaseEntity.of(e))}
     * → tracker; {@code tracker.close()} lo quita. Si cualquiera de esos métodos falta, no está disponible.
     */
    static final class BetterModelProvider implements Provider {
        private final NetworkSurvival plugin;
        private Method model;
        private Method modelKeys;   // BetterModel.modelKeys(): nombres registrados (para avisar y buscar parecidos)
        private Method baseOf;
        private Method adapt;   // 3.x: BukkitAdapter.adapt(Entity) → PlatformEntity; null en 2.x
        private final Map<UUID, Object> trackers = new ConcurrentHashMap<>();
        private final Set<String> warned = ConcurrentHashMap.newKeySet();   // avisos de fallo, una vez por motivo

        BetterModelProvider(NetworkSurvival plugin) {
            this.plugin = plugin;
            Plugin bm = Bukkit.getPluginManager().getPlugin("BetterModel");
            if (bm == null || !bm.isEnabled()) {
                return;
            }
            try {
                ClassLoader cl = bm.getClass().getClassLoader();
                Class<?> api = Class.forName("kr.toxicity.model.api.BetterModel", true, cl);
                Class<?> base = Class.forName("kr.toxicity.model.api.entity.BaseEntity", true, cl);
                model = api.getMethod("model", String.class);
                try {
                    modelKeys = api.getMethod("modelKeys");
                } catch (NoSuchMethodException ignored) {
                    modelKeys = null;
                }
                // BetterModel 3.x: renderer.getOrCreate(BukkitAdapter.adapt(entity)). 2.x: renderer.getOrCreate(BaseEntity.of(entity)).
                try {
                    Class<?> adapter = Class.forName("kr.toxicity.model.api.bukkit.platform.BukkitAdapter", true, cl);
                    adapt = adapter.getMethod("adapt", Entity.class);
                } catch (ClassNotFoundException | NoSuchMethodException ignored) {
                    adapt = null;
                }
                for (Method m : base.getMethods()) {
                    if (m.getName().equals("of") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isAssignableFrom(Entity.class)
                            && java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                        baseOf = m;
                    }
                }
                if (baseOf == null && adapt == null) {
                    model = null;
                    plugin.getLogger().warning("BetterModel: no se encontró BukkitAdapter.adapt(Entity) ni BaseEntity.of(Entity); los mobs se verán vanilla.");
                }
            } catch (ReflectiveOperationException | LinkageError e) {
                model = null;
                plugin.getLogger().warning("BetterModel instalado pero su API no es la esperada (" + e + "); los mobs se verán vanilla.");
            }
        }

        @Override
        public String id() {
            return ModelSelect.BETTERMODEL;
        }

        @Override
        public boolean available() {
            return model != null && (adapt != null || baseOf != null);
        }

        @Override
        public boolean attach(Entity base, String name) {
            if (!available() || base == null || name == null || name.isEmpty()) {
                warnOnce("guarda", "BetterModel: no se intentó poner el modelo '" + name + "' (disponible=" + available() + ").");
                return false;
            }
            try {
                Object opt = model.invoke(null, name);
                if (!(opt instanceof Optional<?> o0) || o0.isEmpty()) {
                    String alt = similarKey(name);   // p. ej. otra forma de escribir el nombre (mayúsculas, _ en vez de -)
                    if (alt != null) {
                        opt = model.invoke(null, alt);
                    }
                }
                if (!(opt instanceof Optional<?> o) || o.isEmpty()) {
                    warnOnce("falta:" + name, "BetterModel no tiene el modelo '" + name + "' (¿está el .bbmodel en plugins/BetterModel/models y se recargó?); se queda vanilla.");
                    warnOnce("claves", "BetterModel: modelos registrados = " + keys());
                    return false;   // ese modelo no está en BetterModel
                }
                Object renderer = o.get();
                Object wrapped = adapt != null ? adapt.invoke(null, base) : baseOf.invoke(null, base);
                Method create = find(renderer.getClass(), "getOrCreate", wrapped.getClass());
                if (create == null) {
                    create = find(renderer.getClass(), "create", wrapped.getClass());
                }
                if (create == null) {
                    warnOnce("metodo", "BetterModel: el renderer " + renderer.getClass().getName() + " no tiene getOrCreate/create para "
                            + wrapped.getClass().getName() + "; los mobs se verán vanilla.");
                    return false;
                }
                Object tracker = create.invoke(renderer, wrapped);
                if (tracker != null) {
                    trackers.put(base.getUniqueId(), tracker);
                }
                if (tracker != null && warned.add("ok:" + name)) {
                    plugin.getLogger().info("BetterModel: modelo '" + name + "' puesto (" + base.getType() + ").");
                }
                return tracker != null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().warning("BetterModel: no se pudo poner el modelo " + name + ": " + e);
                return false;
            }
        }

        @Override
        public void detach(Entity base) {
            Object tracker = trackers.remove(base.getUniqueId());
            if (tracker == null) {
                return;
            }
            try {
                Method close = tracker.getClass().getMethod("close");
                close.invoke(tracker);
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().fine("BetterModel: no se pudo cerrar un modelo: " + e);
            }
        }

        void cleanup() {
            for (UUID id : java.util.List.copyOf(trackers.keySet())) {
                Entity e = Bukkit.getEntity(id);
                if (e == null || !e.isValid()) {
                    Object t = trackers.remove(id);
                    try {
                        t.getClass().getMethod("close").invoke(t);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // ya cerrado
                    }
                }
            }
        }

        private java.util.Collection<?> keys() {
            if (modelKeys == null) {
                return java.util.List.of();
            }
            try {
                return modelKeys.invoke(null) instanceof java.util.Collection<?> c ? c : java.util.List.of();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return java.util.List.of();
            }
        }

        /** Clave registrada que es igual a name sin contar mayúsculas ni separadores (-, _, espacio), o null. */
        private String similarKey(String name) {
            // BetterModel 3.x guarda los nombres con cada carácter que no es [a-z0-9] en hexadecimal: "-" → "2d"
            StringBuilder hex = new StringBuilder();
            for (char ch : name.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
                hex.append((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') ? String.valueOf(ch) : Integer.toHexString(ch));
            }
            java.util.Collection<?> all = keys();
            if (all.stream().anyMatch(k -> String.valueOf(k).equals(hex.toString()))) {
                return hex.toString();
            }
            String want = norm(name);
            for (Object k : all) {
                String key = String.valueOf(k);
                if (norm(key).equals(want) || norm(key).endsWith(want)) {
                    return key;
                }
            }
            return null;
        }

        private static String norm(String s) {
            return s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        }

        private void warnOnce(String key, String msg) {
            if (warned.add(key)) {
                plugin.getLogger().warning(msg);
            }
        }

        private static Method find(Class<?> c, String name, Class<?> arg) {
            for (Method m : c.getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 1 && m.getParameterTypes()[0].isAssignableFrom(arg)) {
                    return m;
                }
            }
            return null;
        }
    }

    private final NetworkSurvival plugin;
    private Provider provider = new Vanilla();

    Models(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** Elige el proveedor (al encender y en ns reload modelos). */
    void load() {
        Provider old = provider;
        Provider bm = new BetterModelProvider(plugin);
        Provider me = new ModelEngineStub();
        Set<String> available = new HashSet<>();
        if (bm.available()) {
            available.add(bm.id());
        }
        if (me.available()) {
            available.add(me.id());
        }
        String chosen = ModelSelect.choose(plugin.getConfig().getString("modelos.proveedor", ModelSelect.BETTERMODEL), available);
        provider = switch (chosen) {
            case ModelSelect.BETTERMODEL -> bm;
            case ModelSelect.MODELENGINE -> me;
            default -> new Vanilla();
        };
        if (provider instanceof BetterModelProvider && plugin.npcs() != null) {
            // BetterModel carga sus modelos en segundo plano: volver a poner los de los vendedores cuando ya estén
            for (long t : new long[] {200L, 1200L}) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.npcs().ensureAll(), t);
            }
        }
        if (old != null && old != provider) {
            plugin.getLogger().info("Modelos: proveedor " + provider.id() + (provider instanceof Vanilla ? " (mobs vanilla, sin modelos)" : "") + ".");
        }
    }

    String providerId() {
        return provider.id();
    }

    /** Pone un modelo sobre un mob vanilla. false = se queda vanilla (siempre visible igual). */
    boolean attach(Entity base, String model) {
        return provider.attach(base, model);
    }

    void detach(Entity base) {
        provider.detach(base);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        provider.detach(e.getEntity());   // los trackers no se quitan solos al morir
    }

    /** Cada minuto: cierra modelos de mobs que ya no existen (descargados o quitados sin morir). */
    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (provider instanceof BetterModelProvider bm) {
                bm.cleanup();
            }
        }, 1200L, 1200L);
    }
}
