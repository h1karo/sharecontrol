// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.command.CommandAuthorizer;
import ru.h1karo.sharecontrol.command.RootCommand;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.PaperRootCommand;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarks;
import ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt;
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.command.BlockMarkCommand;
import ru.h1karo.sharecontrol.paper.command.BlockMarkCommands;
import ru.h1karo.sharecontrol.paper.command.BlockMarkMessages;
import ru.h1karo.sharecontrol.paper.config.PluginSettings;
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader;

final class InspectProbe {
    static String plain(Component c) {
        StringBuilder text = new StringBuilder();
        if (c instanceof TextComponent t) text.append(t.content());
        for (Component child : c.children()) text.append(plain(child));
        return text.toString();
    }

    static void check(JavaPlugin fixture, Player real, UUID owner, Block expected) throws Exception {
        var plugin = (JavaPlugin) Bukkit.getPluginManager().getPlugin("ShareControl");
        if (plugin == null || !plugin.isEnabled()) throw new AssertionError("ShareControl inactive");
        BlockStorageProbe.check(plugin, expected);
        var policy = new PluginConfigurationReader().read(Files.readString(plugin.getDataFolder().toPath().resolve("config.yml")));
        PluginSettings settings = () -> policy;
        var catalog = new MessageCatalogStore(Set.of(BlockMarkMessages.INSTANCE.getDomain()));
        var locales = new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.FORCE);
        var snapshot = catalog.loadPackaged(locales);
        var messages = new MessageService(() -> snapshot);
        var pending = new PendingBlockChanges(plugin, ignored -> false);
        var marks = new PaperBlockMarks(plugin, Bukkit.getServer(), pending);
        var access = new PaperAccess((sender, node) -> sender.hasPermission(node), node -> null);
        var commands = new BlockMarkCommands(marks, settings, pending, new CommandAuthorizer(), plugin);
        var root = new RootCommand(Map.of("inspect", commands.branch(BlockMarkCommand.INSPECT)));
        var command = new PaperRootCommand(plugin, root, access, messages, () -> plugin.isEnabled());
        try {
            for (boolean allowed : new boolean[]{false, true}) {
                int[] permission = {0}, lookups = {0};
                List<String> replies = new ArrayList<>();
                Player sender = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class}, (proxy, method, args) -> {
                        if (method.getName().equals("hasPermission") && args != null && args.length == 1
                            && "sharecontrol.command.inspect".equals(args[0])) {
                            permission[0]++;
                            return allowed;
                        }
                        if (method.getName().equals("getTargetBlockExact")) lookups[0]++;
                        if (method.getName().equals("sendMessage")) {
                            if (args != null) for (Object arg : args) {
                                if (arg instanceof Component c) replies.add(plain(c));
                                else if (arg instanceof String s) replies.add(s);
                            }
                            return null;
                        }
                        if (method.getName().equals("equals")) return proxy == args[0];
                        if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                        try { return method.invoke(real, args); }
                        catch (InvocationTargetException e) { throw e.getCause(); }
                    });
                var stack = (CommandSourceStack) Proxy.newProxyInstance(CommandSourceStack.class.getClassLoader(),
                    new Class<?>[]{CommandSourceStack.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getSender" -> sender;
                        case "getExecutor" -> real;
                        case "getLocation" -> real.getLocation();
                        case "toString" -> "inspect qualification source";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
                command.execute(stack, new String[]{"inspect"});
                fixture.getLogger().info("BLOCK INSPECT direct allowed=" + allowed + " permission_checks=" + permission[0]
                    + " target_lookups=" + lookups[0] + " replies=" + replies);
                if (permission[0] == 0 || replies.size() != 1) throw new AssertionError("permission or reply");
                String reply = replies.getFirst();
                if (!allowed) {
                    if (lookups[0] != 0 || !reply.contains("You need permission")
                        || !reply.contains("sharecontrol.command.inspect")) throw new AssertionError("denial before lookup");
                } else {
                    String coordinates = expected.getWorld().getName() + " (" + expected.getX() + ", "
                        + expected.getY() + ", " + expected.getZ() + ")";
                    if (lookups[0] != 1 || !reply.contains(coordinates) || !reply.contains("diamond_ore")
                        || !reply.contains(owner.toString()) || !reply.contains("Creative origin recorded for")
                        || !reply.contains("Survival dismantling yields no items or experience"))
                        throw new AssertionError("persisted mark response");
                }
            }
            batchFailure(fixture, expected, false);
            batchFailure(fixture, expected, true);
            var position = BlockPositionsKt.position(expected);
            var prior = ((BlockMarkReadResult.Marked) marks.read(position, "diamond_ore")).getMark();
            var present = new BlockMarks.Expected.Present(prior);
            var unchanged = new BlockMarkEdit.Mark(prior.getAttribution());
            expectConflict(BlockMarkConflictException.Reason.MATERIAL_CHANGED,
                () -> marks.editBlockMark(position, "stone", present, unchanged));
            expectConflict(BlockMarkConflictException.Reason.MARK_CHANGED,
                () -> marks.editBlockMark(position, "diamond_ore", BlockMarks.Expected.Absent.INSTANCE, unchanged));
            pending.reserve(List.of(expected), () -> true);
            expectConflict(BlockMarkConflictException.Reason.CHANGE_PENDING,
                () -> marks.editBlockMark(position, "diamond_ore", present, unchanged));
            if (!marks.read(position, "diamond_ore").equals(new BlockMarkReadResult.Marked(prior))) {
                throw new AssertionError("conflict changed the record");
            }
            fixture.getLogger().info("BLOCK PASS live material, record and reservation conflicts before no-op");
        } finally {
            pending.close();
        }
    }

    private static void batchFailure(JavaPlugin fixture, Block target, boolean repeated) {
        var data = target.getChunk().getPersistentDataContainer().getAdapterContext().newPersistentDataContainer();
        var key = new org.bukkit.NamespacedKey(fixture, "rollback");
        byte[] original = {3, 5, 8};
        data.set(key, PersistentDataType.BYTE_ARRAY, original);
        var primary = new IllegalStateException("write");
        var recovery = repeated ? primary : new IllegalArgumentException("recovery");
        var type = org.bukkit.persistence.PersistentDataContainer.class;
        int[] attempts = {0};
        var wrapper = (org.bukkit.persistence.PersistentDataContainer) java.lang.reflect.Proxy.newProxyInstance(
            type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                var result = method.invoke(data, args);
                if (method.getName().equals("readFromBytes")) {
                    if (attempts[0]++ == 0) {
                        require(!data.has(key), "batch mutation took effect before failure");
                        throw primary;
                    }
                    throw recovery;
                }
                return result;
            });
        try {
            ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkBatchWriteKt.writeChunkMarkBatch(
                wrapper, Collections.singletonMap(key, null));
            throw new AssertionError("batch did not propagate failure");
        } catch (IllegalStateException failure) {
            require(attempts[0] == 2 && failure == primary, "retained primary cause");
            var suppressed = failure.getSuppressed();
            require(repeated ? suppressed.length == 0 : suppressed.length == 1 && suppressed[0] == recovery,
                "suppressed recovery failure");
            require(Arrays.equals(original, data.get(key, PersistentDataType.BYTE_ARRAY)), "batch restored original bytes");
            fixture.getLogger().info("BLOCK PASS batch rollback after mutation repeatedCause=" + repeated);
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static void expectConflict(BlockMarkConflictException.Reason expected, Runnable action) {
        try {
            action.run();
            throw new AssertionError("missing conflict " + expected);
        } catch (BlockMarkConflictException conflict) {
            if (conflict.getReason() != expected) throw conflict;
        }
    }
}
