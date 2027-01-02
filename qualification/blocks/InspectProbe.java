// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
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
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark;
import ru.h1karo.sharecontrol.paper.blocks.marks.PaperBlockMarks;
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges;
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkCommand;
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkCommands;
import ru.h1karo.sharecontrol.paper.command.blocks.BlockMarkMessages;
import ru.h1karo.sharecontrol.paper.config.PluginSettings;
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader;

final class InspectProbe {
    private static String plain(Component c) {
        StringBuilder text = new StringBuilder();
        if (c instanceof TextComponent t) text.append(t.content());
        for (Component child : c.children()) text.append(plain(child));
        return text.toString();
    }

    static void check(JavaPlugin plugin, JavaPlugin fixture, Player real, UUID owner, Block expected) throws Exception {
        var policy = new PluginConfigurationReader().read(Files.readString(plugin.getDataFolder().toPath().resolve("config.yml")));
        PluginSettings settings = () -> policy;
        var catalog = new MessageCatalogStore(Set.of(BlockMarkMessages.INSTANCE.getDomain()));
        var locales = new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.FORCE);
        var snapshot = catalog.loadPackaged(locales);
        var messages = new MessageService(() -> snapshot);
        var pending = new PendingBlockChanges(plugin, ignored -> false);
        var marks = new PaperBlockMarks(plugin, Bukkit.getServer(), pending);
        var inspect = BlockMarkCommand.INSPECT.getPermission();
        var access = new PaperAccess((sender, node) -> sender.hasPermission(node),
            node -> node.equals(inspect.getNode()) ? inspect : null);
        var module = new BlockMarkCommandsModule();
        var commands = new BlockMarkCommands(new InspectBlockMark(marks), module.provideEdit(marks),
            settings, pending, new CommandAuthorizer(), plugin.getLogger());
        var root = new PaperCommands(new RootCommand(Map.of()), Map.of("inspect", module.inspect(commands)));
        var command = new PaperRootCommand(plugin, root, access, messages, () -> plugin.isEnabled());
        try {
            denied(fixture, command, real);
            authorized(fixture, command, real, owner, expected);
        } finally {
            pending.close();
        }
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
                        require(Bukkit.isPrimaryThread(), "server-thread target lookup");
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

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
