// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package qualification;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
        var data = chunk.getPersistentDataContainer();
        var storage = (PersistentDataContainer) Proxy.newProxyInstance(PersistentDataContainer.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                var key = args != null && args.length > 0 && args[0] instanceof NamespacedKey k ? k : null;
                hook.call(method.getName(), key, false);
                try {
                    var value = method.invoke(data, args);
                    hook.call(method.getName(), key, true);
                    return value;
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            });
        var wrapped = forward(Chunk.class, chunk, "getPersistentDataContainer", storage);
        var world = forward(World.class, chunk.getWorld(), "getChunkAt", wrapped);
        return new PaperBlockMarkBatches(plugin, forward(Server.class, plugin.getServer(), "getWorld", world));
    }

    private static <T> T forward(Class<T> type, T delegate, String name, Object replacement) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals(name)) return replacement;
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }
}
