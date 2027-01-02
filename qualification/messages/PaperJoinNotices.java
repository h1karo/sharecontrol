// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kotlin.Unit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.RegisteredListener;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration;
import ru.h1karo.sharecontrol.paper.updates.PaperUpdatePlatform;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdateMessages;
import ru.h1karo.sharecontrol.updates.UpdatePermissions;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;

final class PaperJoinNotices {
    private static final String NOTICE = "[ShareControl] Actualización 3.0.0: ShareControl-Paper26.3.jar";
    private final MessageFixture probe;
    private final List<String> sent = new ArrayList<>();
    private boolean granted;
    private int permissionReads;
    private int environmentReads;

    PaperJoinNotices(MessageFixture probe) {
        this.probe = probe;
    }

    void run(SelectionInput input, SelectionResult.Update update) throws Exception {
        Path root = Path.of("/work/messages/join-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"),
            "updates.update-available=Actualización {version}: {file}\n");
        Files.writeString(root.resolve("config.yml"), """
            config-version: 1
            defaults: {}
            worlds: {}
            updates: {background-checks: false, notify-on-join: true}
            """);
        var config = new PaperConfiguration(root, probe.plugin.getLogger(),
            new MessageCatalogStore(Set.of(UpdateMessages.INSTANCE.getDomain())));
        config.initialize(() -> Unit.INSTANCE);
        var messages = new MessageService(config);
        var access = new PaperAccess((sender, node) -> sender.hasPermission(node), node -> null,
            UpdatePermissions.INSTANCE.getDescriptorPermissions(), (node, failure) -> { throw failure; });
        var platform = new PaperUpdatePlatform(probe.plugin, config, access, messages);
        var player = recipient();
        probe.need(registrations().isEmpty(), "no probe join handler before start");
        exercise(platform, messages, player, input, update);
        exercise(platform, messages, player, input, update);
    }

    private void exercise(PaperUpdatePlatform platform, MessageService messages, Player player,
                          SelectionInput input, SelectionResult.Update update) throws Exception {
        var requests = new AtomicInteger();
        var worker = Executors.newSingleThreadExecutor();
        var service = new UpdateCheckService(probe.plugin.getLogger(), worker, platform::enqueueDelivery,
            ignored -> { requests.incrementAndGet(); return update; });
        var lifecycle = new UpdatesLifecycle(() -> {
            environmentReads++;
            return input;
        }, service, platform, messages, probe.plugin.getLogger());
        try {
            lifecycle.start();
            var handlers = registrations();
            probe.need(handlers.size() == 1, "one probe join handler");
            var handler = handlers.getFirst();
            service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS);
            join(handler, player, false);
            join(handler, player, true);
            // Drain earlier submissions before counting lookups, including any started by either join.
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            probe.need(requests.get() == 1, "only the seed requested a lookup across both Paper joins");
        } finally {
            lifecycle.stop();
        }
        probe.need(registrations().isEmpty(), "stop removed probe join handler");
    }

    private List<RegisteredListener> registrations() {
        return Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(handler -> handler.getPlugin() == probe.plugin)
            .toList();
    }

    private void join(RegisteredListener handler, Player player, boolean allowed) throws Exception {
        granted = allowed;
        permissionReads = 0;
        int previous = sent.size();
        int before = environmentReads;
        handler.callEvent(new PlayerJoinEvent(player, (Component) null));
        probe.need(permissionReads == 1, "Paper join checked notification permission once");
        probe.need(environmentReads - before == (allowed ? 1 : 0),
            allowed ? "allowed Paper join read cache input once" : "denied Paper join skipped cache input");
        var expected = allowed ? List.of(NOTICE) : List.of();
        var received = sent.subList(previous, sent.size());
        probe.need(received.equals(expected), "Paper join expected " + expected + ", received " + received);
    }

    void checkAfterDelivery() {
        var expected = List.of(NOTICE, NOTICE);
        probe.need(sent.equals(expected), "Paper join after queued delivery expected " + expected + ", received " + sent);
    }

    private Player recipient() {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> {
                    if (!"sharecontrol.notify.update".equals(args[0])) throw new AssertionError(args[0]);
                    permissionReads++;
                    yield granted;
                }
                case "getLocale" -> "es";
                case "sendMessage" -> {
                    if (args.length != 1 || !(args[0] instanceof Component component)) {
                        throw new AssertionError("Unexpected chat overload");
                    }
                    sent.add(PlainTextComponentSerializer.plainText().serialize(component));
                    yield null;
                }
                case "toString", "getName" -> "JoinRecipient";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
