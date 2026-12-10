package net.coderbot.iris.compat.dh;

import net.minecraft.launchwrapper.Launch;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Own log file for the LOD textures check: logs/angelica-dh-textures.log (dhTexturedLodsDebug toggle).
 *
 * <p>Every {@value #EVERY_MS} ms while the toggle is on it writes what Distant Horizons' block texture registry holds:
 * how many texture tiles and texture sets exist, how many block states were looked up and how many of those got no
 * texture, DH's own texture settings, and the GL id of the atlas Angelica binds. Each block state that got no texture
 * is named once. Everything is read by reflection and only read, so a DH build without these classes just logs that.
 * Starts fresh each launch. Nothing here touches the game's main log.
 */
final class DhTextureLog {
    private static final long EVERY_MS = 10_000L;
    private static final int MAX_NAMED_UNTEXTURED = 300;
    private static final String REGISTRY = "com.seibel.distanthorizons.core.dataObjects.render.textures.BlockTextureRegistry";
    private static final String TEXTURE_CONFIG = "com.seibel.distanthorizons.core.config.Config$Client$Advanced$Graphics$Texture";

    private static long nextAt;
    private static boolean registryMissingLogged;
    private static final Set<String> namedUntextured = new HashSet<>();
    private static BufferedWriter out;
    private static boolean failed;

    private DhTextureLog() {}

    /** Called once per frame from DHCompatInternal.checkFrame while dhTexturedLodsDebug is on. */
    static void tick() {
        final long now = System.currentTimeMillis();
        if (now < nextAt || failed) {
            return;
        }
        nextAt = now + EVERY_MS;
        try {
            snapshot();
        } catch (Throwable t) {
            write("SNAPSHOT FAILED " + t);
        }
    }

    private static void snapshot() throws Exception {
        final StringBuilder line = new StringBuilder("STATE atlasGlId=").append(DHCompatInternal.getBlockAtlasTextureId());
        line.append(' ').append(textureSettings());

        final Class<?> registryClass;
        try {
            registryClass = Class.forName(REGISTRY);
        } catch (ClassNotFoundException e) {
            if (!registryMissingLogged) {
                registryMissingLogged = true;
                write("This Distant Horizons build has no " + REGISTRY + "; nothing to count.");
            }
            write(line.toString());
            return;
        }
        final Object registry = registryClass.getField("INSTANCE").get(null);
        line.append(" tiles=").append(call(registry, "getTileCount"));
        final Object sets = field(registry, "faceTileIdsBySetId");
        line.append(" textureSets=").append(sets instanceof List<?> l ? Integer.toString(l.size()) : "?");

        final Object byState = field(registry, "setIdByBlockStateWrapper");
        if (byState instanceof Map<?, ?> map) {
            int untextured = 0;
            final TreeSet<String> newNames = new TreeSet<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getValue() instanceof Number n && n.intValue() == 0) {
                    untextured++;
                    final String name = String.valueOf(e.getKey());
                    if (namedUntextured.size() < MAX_NAMED_UNTEXTURED && namedUntextured.add(name)) {
                        newNames.add(name);
                    }
                }
            }
            line.append(" blockStatesLookedUp=").append(map.size()).append(" blockStatesUntextured=").append(untextured);
            write(line.toString());
            for (String name : newNames) {
                write("UNTEXTURED " + name);
            }
        } else {
            write(line.append(" blockStates=?").toString());
        }
    }

    private static String textureSettings() {
        try {
            final Class<?> c = Class.forName(TEXTURE_CONFIG);
            return "dhEnableTexturedLods=" + configValue(c, "enableTexturedLods")
                + " dhMaxTexturedLodDetailLevel=" + configValue(c, "maxTexturedLodDetailLevel");
        } catch (Throwable t) {
            return "dhTextureSettings=?";
        }
    }

    private static Object configValue(Class<?> c, String name) throws Exception {
        final Object entry = c.getField(name).get(null);
        return entry.getClass().getMethod("get").invoke(entry);
    }

    private static Object call(Object target, String method) {
        try {
            final Method m = target.getClass().getMethod(method);
            return m.invoke(target);
        } catch (Throwable t) {
            return "?";
        }
    }

    private static Object field(Object target, String name) {
        try {
            final Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            final Object value = f.get(target);
            // Copy under the registry's own lock, it changes from DH worker threads
            if (value instanceof List<?> l) {
                synchronized (target) {
                    return new java.util.ArrayList<>(l);
                }
            }
            return value;
        } catch (Throwable t) {
            return null;
        }
    }

    private static synchronized void write(String line) {
        if (failed) {
            return;
        }
        try {
            if (out == null) {
                out = open();
            }
            out.write(new SimpleDateFormat("HH:mm:ss.SSS").format(new Date()) + " " + line + "\n");
            out.flush();
        } catch (IOException | RuntimeException e) {
            failed = true; // never let logging break rendering
        }
    }

    private static BufferedWriter open() throws IOException {
        final File home = Launch.minecraftHome != null ? Launch.minecraftHome : new File(".");
        final File dir = new File(home, "logs");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        return new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(new File(dir, "angelica-dh-textures.log"), false), StandardCharsets.UTF_8));
    }
}
