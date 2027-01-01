// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import ru.h1karo.sharecontrol.command.CommandContext;
import ru.h1karo.sharecontrol.command.RootCommand;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.command.PaperCommands;
import ru.h1karo.sharecontrol.paper.command.PaperReplySession;
import ru.h1karo.sharecontrol.paper.command.PaperRootCommand;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.updates.UpdateMessages;

final class PaperDelivery {
    private final MessageFixture probe;

    PaperDelivery(MessageFixture probe) {
        this.probe = probe;
    }

    void run(Message notice) throws Exception {
        Path root = Path.of("/work/messages/paper-delivery-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), """
            base.version=Versión {version}
            updates.update-available=Actualización {version}: {file}
            """);
        var base = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var updates = new MessageDomain("updates", UpdateMessages.class, Map.of(
            "usage", Set.of(), "permission-denied", Set.of("permission"),
            "environment-unavailable", Set.of(), "update-available", Set.of("version", "file"),
            "current", Set.of("version"), "no-compatible-build", Set.of(), "source-unavailable", Set.of()),
            Set.of());
        var store = new MessageCatalogStore(Set.of(base, updates));
        var settings = new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.AUTO);
        var activeCatalog = new AtomicReference<>(store.loadInstalled(root, settings));
        var messages = new MessageService(activeCatalog::get);
        var locale = new AtomicReference<>("es");
        var connected = new AtomicBoolean(true);
        var sessions = new PaperReplySession();
        long initial = sessions.begin();
        var sent = new ArrayList<String>();
        var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "isConnected", "isOnline" -> connected.get();
                case "getLocale" -> locale.get();
                case "sendMessage" -> {
                    if (args == null || args.length != 1 || !(args[0] instanceof Component component)) {
                        throw new IllegalStateException("Unexpected message overload");
                    }

                    sent.add(PlainTextComponentSerializer.plainText().serialize(component));
                    yield null;
                }

                case "toString", "getName" -> "QualificationPlayer";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var stack = (CommandSourceStack) Proxy.newProxyInstance(CommandSourceStack.class.getClassLoader(),
            new Class<?>[] { CommandSourceStack.class }, (proxy, method, args) -> {
                if (method.getName().equals("getSender")) {
                    return player;
                }

                throw new UnsupportedOperationException(method.getName());
            });
        var context = new AtomicReference<CommandContext>();
        var rootCommand = new RootCommand(Map.of("probe", (ctx, args) -> {
            context.set(ctx);
            return true;
        }));
        var access = new PaperAccess((sender, node) -> sender.hasPermission(node), node -> null);
        var command = new PaperRootCommand(probe.plugin, new PaperCommands(rootCommand, Map.of()), access, messages,
            () -> sessions.isCurrent(initial));
        command.execute(stack, new String[] { "probe" });
        probe.need(context.get() != null, "Paper command captured context");
        context.get().reply(notice);
        probe.need(sent.equals(List.of("[ShareControl] Actualización 3.0.0: ShareControl-Paper26.3.jar")),
            "cached notice delivered through Paper with prefix and locale");
        var arguments = new HashMap<>(Map.of("version", "&c{literal}"));
        var message = new Message("base", "version", arguments,
            Message.Cause.COMMAND_REPLY, Message.Channel.CHAT);
        locale.set("en");
        queuePaperReply(context.get(), message);
        arguments.clear();
        var spanish = root.resolve("locales/es.properties");
        Files.writeString(spanish, probe.replaceKey(Files.readString(spanish), "base.version", "Recargada {version}"));
        activeCatalog.set(store.loadInstalled(root, settings));
        locale.set("es");
        laterPaperCheck(() -> {
            probe.need(sent.equals(List.of("[ShareControl] Actualización 3.0.0: ShareControl-Paper26.3.jar",
                "Recargada &c{literal}")), "Paper deferred reply uses current locale, reloaded catalog and literal argument");
            queuePaperReply(context.get(), message);
            connected.set(false);
            laterPaperCheck(() -> {
                probe.need(sent.size() == 2, "Paper drops reply after disconnect");
                connected.set(true);
                queuePaperReply(context.get(), message);
                long replacement = sessions.begin();
                laterPaperCheck(() -> {
                    probe.need(sent.size() == 2, "Paper drops reply after session replacement");
                    var next = new PaperRootCommand(probe.plugin, new PaperCommands(rootCommand, Map.of()), access,
                        messages, () -> sessions.isCurrent(replacement));
                    context.set(null);
                    next.execute(stack, new String[] { "probe" });
                    context.get().reply(message);
                    probe.need(sent.size() == 3 && sent.getLast().equals("Recargada &c{literal}"),
                        "Paper delivers through replacement session");
                    queuePaperReply(context.get(), message);
                    sessions.invalidate();
                    laterPaperCheck(() -> probe.need(sent.size() == 3, "Paper drops reply after session invalidation"));
                });
            });
        });
    }

    private void queuePaperReply(CommandContext context, Message message) {
        var failure = new AtomicReference<Throwable>();
        Thread worker = Thread.ofPlatform().start(() -> {
            try {
                context.reply(message);
            } catch (Throwable problem) {
                failure.set(problem);
            }
        });
        try {
            worker.join(3000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }

        probe.need(!worker.isAlive() && failure.get() == null, "Paper reply queued from worker");
    }

    private void laterPaperCheck(Runnable check) {
        Bukkit.getScheduler().runTaskLater(probe.plugin, () -> {
            try {
                check.run();
            } catch (Throwable failure) {
                failure.printStackTrace();
                probe.plugin.getLogger().severe("FAIL messages Paper delivery");
                Bukkit.shutdown();
            }
        }, 2L);
    }
}
