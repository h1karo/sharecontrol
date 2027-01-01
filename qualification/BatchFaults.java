// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package qualification;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarkBatches;

/** Forward the adapter to one real chunk, interrupting only the selected PDC calls. */
public final class BatchFaults {
    public interface Hook {
        void call(String operation, NamespacedKey key, boolean after);
    }

    public static BlockMarkBatches intercept(JavaPlugin plugin, Chunk chunk, Hook hook) {
        return new PaperBlockMarkBatches(plugin, server(plugin, chunk, hook));
    }

    public static Server server(JavaPlugin plugin, Chunk chunk, Hook hook) {
        var wrapped = interceptChunk(chunk, hook, key -> false);
        var world = forward(World.class, chunk.getWorld(), "getChunkAt", wrapped,
            new Class<?>[]{int.class, int.class}, chunk.getX(), chunk.getZ());
        return forward(Server.class, plugin.getServer(), "getWorld", world,
            new Class<?>[]{UUID.class}, chunk.getWorld().getUID());
    }

    public static Chunk interceptChunk(Chunk chunk, Hook hook, Predicate<NamespacedKey> skipRemoval) {
        var data = chunk.getPersistentDataContainer();
        var storage = (PersistentDataContainer) Proxy.newProxyInstance(PersistentDataContainer.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                var key = args != null && args.length > 0 && args[0] instanceof NamespacedKey k ? k : null;
                hook.call(method.getName(), key, false);
                try {
                    boolean skip = method.getName().equals("remove") && skipRemoval.test(key);
                    var value = skip ? null : method.invoke(data, args);
                    hook.call(method.getName(), key, true);
                    return value;
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            });
        return forward(Chunk.class, chunk, "getPersistentDataContainer", storage, new Class<?>[0]);
    }

    public static final class UnexpectedLookup extends AssertionError {
        UnexpectedLookup(String message) { super(message); }
    }

    private static <T> T forward(Class<T> type, T delegate, String name, Object replacement,
                                  Class<?>[] signature, Object... expected) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals(name)) {
                if (!Arrays.equals(signature, method.getParameterTypes()) ||
                    !Arrays.equals(expected, args == null ? new Object[0] : args)) {
                    throw new UnexpectedLookup(method + " requested " + Arrays.toString(args)
                        + ", expected " + Arrays.toString(expected));
                }
                return replacement;
            }
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }
}
