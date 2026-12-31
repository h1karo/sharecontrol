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
import ru.h1karo.sharecontrol.paper.command.PaperRootCommand;
import ru.h1karo.sharecontrol.paper.command.PaperCommands;
import ru.h1karo.sharecontrol.paper.command.registration.BlockMarkCommandsModule;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult;
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks;
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarks;
import ru.h1karo.sharecontrol.paper.blocks.position.BlockPositionsKt;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkCommands;
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkMessages;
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
        var module = new BlockMarkCommandsModule();
        var commands = new BlockMarkCommands(new InspectBlockMark(marks), module.provideEdit(marks),
            settings, pending, new CommandAuthorizer(), plugin.getLogger());
        var root = new PaperCommands(new RootCommand(Map.of()), Map.of("inspect", module.inspect(commands)));
        var command = new PaperRootCommand(plugin, root, access, messages, () -> plugin.isEnabled());
        try {
            denied(fixture, command, real);
            authorized(fixture, command, real, owner, expected);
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

    static void checkCommands(JavaPlugin plugin, com.google.inject.Injector injector) throws Exception {
        var commands = injector.getInstance(PaperCommands.class);
        var adapter = new PaperRootCommand(plugin, commands, injector.getInstance(PaperAccess.class),
            injector.getInstance(MessageService.class), () -> true);
        var source = (CommandSourceStack) Proxy.newProxyInstance(
            plugin.getClass().getClassLoader(), new Class<?>[]{CommandSourceStack.class},
            (proxy, method, args) -> { throw new AssertionError(method.getName()); });
        for (String prefix : List.of("", "U", "m", "in")) {
            plugin.getLogger().info("BLOCK PASS suggestions [" + prefix + "] " + adapter.suggest(source, new String[]{prefix}));
        }
        for (String tag : List.of("en", "ru")) {
            checkHelp(plugin, commands, tag);
        }
    }

    private static void checkHelp(JavaPlugin plugin, PaperCommands commands, String tag) throws Exception {
        var catalog = new java.util.Properties();
        try (var stream = plugin.getResource("messages/base/" + tag + ".properties")) {
            catalog.load(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
        }
        var help = catalog.getProperty("help");
        var style = java.util.regex.Pattern.compile("(?i)&[0-9a-fk-or]");
        var command = java.util.regex.Pattern.compile("/sc ([a-z-]+)(?: ([a-z-]+|<[a-z-]+(?:[|][a-z-]+)+>))?");
        var branches = new java.util.LinkedHashSet<String>();
        var permissions = new java.util.LinkedHashSet<String>();
        // Each shipped command is a separate styled span. Punctuation inside it belongs to the command.
        for (String span : style.split(help)) {
            if (!span.contains("/sc")) continue;
            var syntax = command.matcher(span.strip());
            require(syntax.matches(), tag + " invalid command hint " + span);
            String name = syntax.group(1);
            require(branches.add(name), tag + " repeated branch " + name);
            String hint = syntax.group(2);
            if (hint == null) {
                verifySyntax(commands, List.of(name), permissions);
            } else {
                for (String action : hint.replace("<", "").replace(">", "").split("[|]")) {
                    verifySyntax(commands, List.of(name, action), permissions);
                }
            }
        }
        var declared = plugin.getPluginMeta().getPermissions().stream().map(org.bukkit.permissions.Permission::getName)
            .filter(node -> node.startsWith("sharecontrol.command.")).collect(java.util.stream.Collectors.toSet());
        require(branches.equals(commands.getBranchNames()), tag + " branches " + branches);
        require(permissions.equals(declared), tag + " command permissions " + permissions);
        plugin.getLogger().info("BLOCK PASS help " + tag + " " + style.matcher(help).replaceAll(""));
    }

    private static void verifySyntax(PaperCommands commands, List<String> hint, Set<String> permissions) {
        var input = new ArrayList<>(hint);
        if (hint.getFirst().equals("locale")) {
            input.add("en");
            if (hint.getLast().equals("approve")) input.add("--all");
        }
        var nodes = new ArrayList<String>();
        var sender = new ru.h1karo.sharecontrol.command.CommandContext() {
            public boolean checkPermissionAndReportFailure(String node) { nodes.add(node); return false; }
            public void reply(ru.h1karo.sharecontrol.messages.Message message) {
                require(message.getCause() == ru.h1karo.sharecontrol.messages.Message.Cause.PERMISSION_DENIAL,
                    "denied syntax " + hint);
            }
        };
        require(commands.execute(sender, input, () -> { throw new AssertionError("target " + hint); }), "syntax " + hint);
        String expected = "sharecontrol.command." + String.join("-", hint);
        require(nodes.equals(List.of(expected)) && permissions.add(expected), hint + " permission " + nodes);
    }

    private static final class Sender {
        private final boolean allowed;
        private final List<String> replies = new ArrayList<>();
        private int permissions;
        private int lookups;

        Sender(boolean allowed) {
            this.allowed = allowed;
        }

        CommandSourceStack source(Player real) {
            Player sender = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    if (method.getName().equals("hasPermission") && args != null && args.length == 1
                        && "sharecontrol.command.inspect".equals(args[0])) {
                        permissions++;
                        return allowed;
                    }
                    if (method.getName().equals("getTargetBlockExact")) {
                        require(args[0].equals(5) && args[1] == org.bukkit.FluidCollisionMode.NEVER, "reach and fluids");
                        lookups++;
                    }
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
            return (CommandSourceStack) Proxy.newProxyInstance(CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSender" -> sender;
                    case "getExecutor" -> real;
                    case "getLocation" -> real.getLocation();
                    case "toString" -> "inspect qualification source";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        }

        String inspect(JavaPlugin fixture, PaperRootCommand command, Player real) {
            command.execute(source(real), new String[]{"inspect"});
            fixture.getLogger().info("BLOCK INSPECT direct allowed=" + allowed + " permission_checks=" + permissions
                + " target_lookups=" + lookups + " replies=" + replies);
            require(permissions > 0 && replies.size() == 1, "permission or reply");
            return replies.getFirst();
        }
    }

    private static void denied(JavaPlugin fixture, PaperRootCommand command, Player real) {
        var sender = new Sender(false);
        var reply = sender.inspect(fixture, command, real);
        require(sender.lookups == 0 && reply.contains("You need permission")
            && reply.contains("sharecontrol.command.inspect"), "denial before lookup");
    }

    private static void authorized(JavaPlugin fixture, PaperRootCommand command, Player real, UUID owner, Block expected) {
        var sender = new Sender(true);
        var reply = sender.inspect(fixture, command, real);
        String coordinates = expected.getWorld().getName() + " (" + expected.getX() + ", "
            + expected.getY() + ", " + expected.getZ() + ")";
        require(sender.lookups == 1 && reply.contains(coordinates) && reply.contains("diamond_ore")
            && reply.contains(owner.toString()) && reply.contains("Creative origin recorded for")
            && reply.contains("Survival dismantling yields no items or experience"), "persisted mark response");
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
                    if (attempts[0]++ % 2 == 0) {
                        require(!data.has(key), "batch mutation took effect before failure");
                        throw primary;
                    }
                    if (attempts[0] == 2) throw recovery;
                }
                return result;
            });
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkBatchWriteKt.writeChunkMarkBatch(
                    wrapper, Collections.singletonMap(key, null));
                throw new AssertionError("batch did not propagate failure");
            } catch (BlockMarkUnavailableException failure) {
                require(attempts[0] == 2 * attempt && failure.getCause() == primary, "retained primary cause");
                var suppressed = failure.getSuppressed();
                require(attempt == 1 ? suppressed.length == 1 && suppressed[0] == recovery : suppressed.length == 0,
                    "recovery evidence belongs to this attempt");
                require(primary.getSuppressed().length == 0, "provider exception remained reusable");
                require(Arrays.equals(original, data.get(key, PersistentDataType.BYTE_ARRAY)),
                    "batch restored original bytes");
            }
        }
        fixture.getLogger().info("BLOCK PASS batch rollback after mutation repeatedCause=" + repeated);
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
