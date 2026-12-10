package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Botanic Protection: puente con GriefPrevention por reflexión (el plugin compila y arranca aunque GriefPrevention no
 * esté). Las ciudades no tienen protección propia: usan los terrenos de GriefPrevention y dan permiso de construir a
 * sus ciudadanos. Así no hay dos sistemas decidiendo quién puede construir.
 */
final class GpBridge {

    private final NetworkSurvival plugin;
    private Object dataStore;
    private Method getClaimAt;
    private Method getClaimById;
    private Method saveClaim;
    private Method setPermission;
    private Method dropPermission;
    private Object buildPermission;
    private boolean ready;

    GpBridge(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** Se llama en el primer tick (GriefPrevention puede cargar después que nosotros). */
    void hook() {
        Plugin gp = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (gp == null || !gp.isEnabled()) {
            plugin.getLogger().warning("Sin GriefPrevention: las ciudades no pueden anexar terrenos.");
            return;
        }
        try {
            ClassLoader cl = gp.getClass().getClassLoader();
            Field ds = gp.getClass().getField("dataStore");
            dataStore = ds.get(gp);
            Class<?> claimClass = Class.forName("me.ryanhamshire.GriefPrevention.Claim", true, cl);
            Class<?> permClass = Class.forName("me.ryanhamshire.GriefPrevention.ClaimPermission", true, cl);
            for (Method m : dataStore.getClass().getMethods()) {
                Class<?>[] t = m.getParameterTypes();
                if (m.getName().equals("getClaimAt") && t.length == 3 && t[0] == Location.class && t[1] == boolean.class) {
                    getClaimAt = m;
                } else if (m.getName().equals("getClaim") && t.length == 1 && t[0] == long.class) {
                    getClaimById = m;
                } else if (m.getName().equals("saveClaim") && t.length == 1 && t[0] == claimClass) {
                    saveClaim = m;
                }
            }
            setPermission = claimClass.getMethod("setPermission", String.class, permClass);
            dropPermission = claimClass.getMethod("dropPermission", String.class);
            buildPermission = Enum.valueOf(permClass.asSubclass(Enum.class), "Build");
            ready = getClaimAt != null && getClaimById != null && saveClaim != null;
            if (!ready) {
                plugin.getLogger().warning("GriefPrevention: no se encontraron getClaimAt/getClaim/saveClaim; ciudades sin terrenos.");
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("No se pudo enlazar con GriefPrevention (" + e + "); ciudades sin terrenos.");
        }
    }

    boolean ready() {
        return ready;
    }

    /** Terreno en ese punto, o null. */
    Object claimAt(Location l) {
        if (!ready) {
            return null;
        }
        try {
            return getClaimAt.invoke(dataStore, l, true, null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    Object claim(long id) {
        if (!ready) {
            return null;
        }
        try {
            return getClaimById.invoke(dataStore, id);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    long id(Object claim) {
        try {
            Object v = claim.getClass().getMethod("getID").invoke(claim);
            return v instanceof Number n ? n.longValue() : -1;
        } catch (ReflectiveOperationException e) {
            return -1;
        }
    }

    UUID owner(Object claim) {
        try {
            Object v = claim.getClass().getMethod("getOwnerID").invoke(claim);
            return v instanceof UUID u ? u : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    int area(Object claim) {
        try {
            Object v = claim.getClass().getMethod("getArea").invoke(claim);
            return v instanceof Number n ? n.intValue() : 0;
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    /** Da (true) o quita (false) permiso de construir en un terreno, y lo guarda. */
    boolean trust(long claimId, UUID player, boolean allow) {
        Object claim = claim(claimId);
        if (claim == null) {
            return false;
        }
        try {
            if (allow) {
                setPermission.invoke(claim, player.toString(), buildPermission);
            } else {
                dropPermission.invoke(claim, player.toString());
            }
            saveClaim.invoke(dataStore, claim);
            return true;
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("GriefPrevention: no se pudo cambiar el permiso en el terreno " + claimId + ": " + e);
            return false;
        }
    }
}
