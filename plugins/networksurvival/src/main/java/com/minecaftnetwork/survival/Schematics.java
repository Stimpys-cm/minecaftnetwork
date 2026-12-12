package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;

/**
 * T4.3: pegar un esquema (.schem) con FastAsyncWorldEdit o WorldEdit, por reflexión (sin dependencia de compilación,
 * igual que {@link GpBridge}). Se pega con el origen del esquema en {@code at}, aire incluido (deja la sala limpia).
 * Hay que llamarlo en el hilo principal: FAWE reparte el trabajo por su cuenta.
 */
final class Schematics {

    private Schematics() {}

    static Plugin engine() {
        for (String name : new String[]{"FastAsyncWorldEdit", "WorldEdit"}) {
            Plugin p = Bukkit.getPluginManager().getPlugin(name);
            if (p != null && p.isEnabled()) {
                return p;
            }
        }
        return null;
    }

    static void paste(File file, Location at) throws Exception {
        Plugin we = engine();
        if (we == null) {
            throw new IllegalStateException("no hay FastAsyncWorldEdit ni WorldEdit");
        }
        ClassLoader cl = we.getClass().getClassLoader();
        try {
            Class<?> formats = cls(cl, "com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats");
            Object format = formats.getMethod("findByFile", File.class).invoke(null, file);
            if (format == null) {
                throw new IllegalStateException("formato de esquema desconocido: " + file.getName());
            }
            Object clipboard;
            try (InputStream in = new FileInputStream(file)) {
                Object reader = cls(cl, "com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat").getMethod("getReader", InputStream.class)
                        .invoke(format, in);
                try {
                    clipboard = cls(cl, "com.sk89q.worldedit.extent.clipboard.io.ClipboardReader").getMethod("read").invoke(reader);
                } finally {
                    ((AutoCloseable) reader).close();
                }
            }
            Object weWorld = cls(cl, "com.sk89q.worldedit.bukkit.BukkitAdapter").getMethod("adapt", World.class).invoke(null, at.getWorld());
            Class<?> weCls = cls(cl, "com.sk89q.worldedit.WorldEdit");
            Object instance = weCls.getMethod("getInstance").invoke(null);
            Object session = weCls.getMethod("newEditSession", cls(cl, "com.sk89q.worldedit.world.World")).invoke(instance, weWorld);
            try {
                Class<?> holderCls = cls(cl, "com.sk89q.worldedit.session.ClipboardHolder");
                Object holder = holderCls.getConstructor(cls(cl, "com.sk89q.worldedit.extent.clipboard.Clipboard")).newInstance(clipboard);
                Object builder = holderCls.getMethod("createPaste", cls(cl, "com.sk89q.worldedit.extent.Extent")).invoke(holder, session);
                Class<?> bv3 = cls(cl, "com.sk89q.worldedit.math.BlockVector3");
                Object to = bv3.getMethod("at", int.class, int.class, int.class).invoke(null, at.getBlockX(), at.getBlockY(), at.getBlockZ());
                builder = builder.getClass().getMethod("to", bv3).invoke(builder, to);
                builder = builder.getClass().getMethod("ignoreAirBlocks", boolean.class).invoke(builder, false);
                Object op = builder.getClass().getMethod("build").invoke(builder);
                cls(cl, "com.sk89q.worldedit.function.operation.Operations")
                        .getMethod("complete", cls(cl, "com.sk89q.worldedit.function.operation.Operation")).invoke(null, op);
            } finally {
                ((AutoCloseable) session).close();
            }
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception ex ? ex : e;
        }
    }

    private static Class<?> cls(ClassLoader cl, String name) throws ClassNotFoundException {
        return Class.forName(name, true, cl);
    }
}
