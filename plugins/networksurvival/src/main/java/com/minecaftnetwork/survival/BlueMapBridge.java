package com.minecaftnetwork.survival;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.7: marcadores de ciudades nuevas y Grietas activas en BlueMap, solo si el plugin BlueMap está instalado. Sin
 * dependencia nueva: usa su API por reflexión (BlueMapAPI.onEnable, getWorld, getMaps, getMarkerSets,
 * MarkerSet.builder, POIMarker.builder con Vector3d), como la documenta su wiki. Si algo no cuadra, avisa una vez y se
 * apaga sin afectar al resto.
 */
final class BlueMapBridge {

    private static final String CITIES = "botanic-ciudades";
    private static final String RIFTS = "botanic-grietas";

    private final NetworkSurvival plugin;
    private volatile Object api;
    private boolean broken;
    private BukkitTask task;

    BlueMapBridge(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void start() {
        stop();
        if (!plugin.getConfig().getBoolean("gaceta.bluemap", true)) {
            return;
        }
        Plugin bm = Bukkit.getPluginManager().getPlugin("BlueMap");
        if (bm == null) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("de.bluecolored.bluemap.api.BlueMapAPI", true, bm.getClass().getClassLoader());
            Consumer<Object> onEnable = a -> api = a;
            apiClass.getMethod("onEnable", Consumer.class).invoke(null, onEnable);
            Consumer<Object> onDisable = a -> api = null;
            apiClass.getMethod("onDisable", Consumer.class).invoke(null, onDisable);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("BlueMap: no se pudo enganchar su API (" + e + "); sin marcadores.");
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 20L * 60, 20L * 300);
        plugin.getLogger().info("BlueMap: marcadores de ciudades y Grietas activados.");
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void update() {
        Object a = api;
        if (a == null || broken) {
            return;
        }
        try {
            ClassLoader cl = a.getClass().getClassLoader();
            Class<?> markerSet = Class.forName("de.bluecolored.bluemap.api.markers.MarkerSet", true, cl);
            Class<?> poi = Class.forName("de.bluecolored.bluemap.api.markers.POIMarker", true, cl);
            Class<?> vec = Class.forName("com.flowpowered.math.vector.Vector3d", true, cl);
            for (World w : Bukkit.getWorlds()) {
                Optional<?> bw = (Optional<?>) a.getClass().getMethod("getWorld", Object.class).invoke(a, w);
                if (bw.isEmpty()) {
                    continue;
                }
                Object cities = newSet(markerSet, "Ciudades");
                Map<String, Object> cm = markers(cities);
                if (plugin.cityLands() != null) {
                    for (CityLands.CityInfo c : plugin.cityLands().all()) {
                        if (!c.dissolved() && w.getName().equals(c.world())) {
                            cm.put("ciudad-" + c.id(), poi(poi, vec, c.name() + " (nivel " + c.level() + ")", c.coreX(), c.coreY(), c.coreZ()));
                        }
                    }
                }
                Object rifts = newSet(markerSet, "Grietas de la Marchitez");
                Map<String, Object> rm = markers(rifts);
                if (plugin.rifts() != null) {
                    int i = 0;
                    for (Location l : plugin.rifts().activeCenters()) {
                        if (l.getWorld() == w) {
                            rm.put("grieta-" + i++, poi(poi, vec, "Grieta de la Marchitez", l.getX(), l.getY(), l.getZ()));
                        }
                    }
                }
                Collection<?> maps = (Collection<?>) bw.get().getClass().getMethod("getMaps").invoke(bw.get());
                for (Object map : maps) {
                    @SuppressWarnings("unchecked") Map<String, Object> sets = (Map<String, Object>) map.getClass().getMethod("getMarkerSets").invoke(map);
                    sets.put(CITIES, cities);
                    sets.put(RIFTS, rifts);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            plugin.getLogger().warning("BlueMap: su API no es la esperada (" + e + "); se apagan los marcadores.");
        }
    }

    private static Object newSet(Class<?> markerSet, String label) throws ReflectiveOperationException {
        Object b = markerSet.getMethod("builder").invoke(null);
        b = b.getClass().getMethod("label", String.class).invoke(b, label);
        return b.getClass().getMethod("build").invoke(b);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> markers(Object set) throws ReflectiveOperationException {
        return (Map<String, Object>) set.getClass().getMethod("getMarkers").invoke(set);
    }

    private static Object poi(Class<?> poi, Class<?> vec, String label, double x, double y, double z) throws ReflectiveOperationException {
        Object b = poi.getMethod("builder").invoke(null);
        b = find(b.getClass(), "label", String.class).invoke(b, label);
        Object v = vec.getConstructor(double.class, double.class, double.class).newInstance(x, y, z);
        b = find(b.getClass(), "position", vec).invoke(b, v);
        return b.getClass().getMethod("build").invoke(b);
    }

    /** Busca el método público (también en las superclases del builder). */
    private static Method find(Class<?> c, String name, Class<?> param) throws NoSuchMethodException {
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1 && m.getParameterTypes()[0].isAssignableFrom(param)) {
                return m;
            }
        }
        throw new NoSuchMethodException(c.getName() + "." + name + "(" + param.getSimpleName() + ")");
    }
}
