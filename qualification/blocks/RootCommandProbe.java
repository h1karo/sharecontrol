// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.command.PaperBranch;
import ru.h1karo.sharecontrol.paper.command.PaperRootCommand;
import ru.h1karo.sharecontrol.paper.command.PaperCommands;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;

final class RootCommandProbe {
    static void check(JavaPlugin plugin, com.google.inject.Injector injector) throws Exception {
        var commands = injector.getInstance(PaperCommands.class);
        var adapter = new PaperRootCommand(plugin, commands, injector.getInstance(PaperAccess.class),
            injector.getInstance(MessageService.class), () -> true);
        var source = (CommandSourceStack) Proxy.newProxyInstance(
            plugin.getClass().getClassLoader(), new Class<?>[]{CommandSourceStack.class},
            (proxy, method, args) -> { throw new AssertionError(method.getName()); });
        var expected = Map.of(
            "", Set.of("help", "version", "update", "inspect", "mark", "unmark", "locale", "reload"),
            "U", Set.of("unmark", "update"),
            "m", Set.of("mark"),
            "in", Set.of("inspect"));
        for (var entry : expected.entrySet()) {
            String prefix = entry.getKey();
            var actual = adapter.suggest(source, new String[]{prefix});
            require(actual.size() == entry.getValue().size() && entry.getValue().equals(Set.copyOf(actual)),
                "suggestions [" + prefix + "] expected " + entry.getValue() + ", got " + actual);
            plugin.getLogger().info("BLOCK PASS suggestions [" + prefix + "] " + actual);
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
        String visible = help.replaceAll("(?i)[&§][0-9a-fk-or]", "").strip();
        int heading = visible.indexOf(':');
        require(heading > 0 && !visible.substring(0, heading).contains("/sc") && visible.endsWith("."),
            tag + " invalid help list " + visible);
        String hints = visible.substring(heading + 1, visible.length() - 1);
        var command = java.util.regex.Pattern.compile("/sc ([a-z-]+)(?: ([a-z-]+|<[a-z-]+(?:[|][a-z-]+)+>))?");
        var branches = new java.util.LinkedHashSet<String>();
        var permissions = new java.util.LinkedHashSet<String>();
        for (String hintText : hints.split(",", -1)) {
            var syntax = command.matcher(hintText.strip());
            require(syntax.matches(), tag + " invalid command hint " + hintText);
            String name = syntax.group(1);
            boolean added = branches.add(name);
            require(added, tag + " repeated branch " + name);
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
        plugin.getLogger().info("BLOCK PASS help " + tag + " " + visible);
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
        var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> { throw new AssertionError("sender access " + hint + " " + method.getName()); });
        require(commands.execute(new PaperBranch.Invocation(sender, player), input), "syntax " + hint);
        String expected = "sharecontrol.command." + String.join("-", hint);
        require(nodes.equals(List.of(expected)), hint + " permission " + nodes);
        boolean added = permissions.add(expected);
        require(added, "repeated permission " + expected);
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
