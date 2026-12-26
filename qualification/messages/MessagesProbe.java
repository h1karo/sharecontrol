// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.command.CommandAuthorizer;
import ru.h1karo.sharecontrol.command.CommandContext;
import ru.h1karo.sharecontrol.command.RootCommand;
import ru.h1karo.sharecontrol.core.access.ActionPermission;
import ru.h1karo.sharecontrol.messages.LocaleMode;
import ru.h1karo.sharecontrol.messages.LocaleApprovalScope;
import ru.h1karo.sharecontrol.messages.LocaleMaintenance;
import ru.h1karo.sharecontrol.messages.LocaleReportLine;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageCause;
import ru.h1karo.sharecontrol.messages.MessageChannel;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.messages.ReferenceTemplate;
import ru.h1karo.sharecontrol.paper.PaperBuildCompatibility;
import ru.h1karo.sharecontrol.paper.PaperRootCommand;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.paper.access.PaperAccess;
import ru.h1karo.sharecontrol.paper.access.PermissionRegistrar;
import ru.h1karo.sharecontrol.updates.GitHubReleaseClient;
import ru.h1karo.sharecontrol.updates.Artifact;
import ru.h1karo.sharecontrol.updates.PlatformVersion;
import ru.h1karo.sharecontrol.updates.SelectionInput;
import ru.h1karo.sharecontrol.updates.SelectionResult;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdatePlatform;
import ru.h1karo.sharecontrol.updates.UpdateSettings;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand;

/** Exercises a disposable server using only Bukkit events and the shipped feature contracts. */
public final class MessagesProbe extends JavaPlugin {
    private Path data;
    private Plugin target;
    private int step;
    private boolean failed;
    private static final Path RELOAD_MARKER = Path.of("/work/messages/reload.requested");

    @Override public void onEnable() {
        target = Bukkit.getPluginManager().getPlugin("ShareControl");
        data = target.getDataFolder().toPath();
        if ("1".equals(System.getenv("MESSAGES_RESTART"))) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                try {
                    need(target.isEnabled(), "candidate enabled after restart");
                    need(Files.size(data.resolve("locales/ru.properties")) == 0, "empty Russian catalog preserved");
                    need(Files.readString(data.resolve("locales/en.properties")).contains("Disk English {version}"),
                        "edited English catalog preserved");
                    need(schedules() == 1 && joins() == 1, "restart one schedule and listener");
                    deniedJoin();
                    command("sc version");
                    getLogger().info("PASS messages restart complete");
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    getLogger().severe("FAIL messages restart");
                } finally {
                    Bukkit.shutdown();
                }
            }, 40L);
            return;
        }
        if (Files.exists(RELOAD_MARKER)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                try {
                    afterReload();
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    getLogger().severe("FAIL messages reload");
                } finally {
                    Bukkit.shutdown();
                }
            }, 40L);
            return;
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (failed) return;
            try {
                switch (step++) {
                    case 0 -> initial();
                    case 1 -> configure();
                    case 2 -> disabledSchedule();
                    case 3 -> enableSchedule();
                    case 4 -> enabledSchedule();
                    case 5 -> invalidReload();
                    case 6 -> reloadServer();
                    default -> { }
                }
            } catch (Throwable failure) {
                failed = true;
                failure.printStackTrace();
                getLogger().severe("FAIL messages qualification step " + step);
                Bukkit.shutdown();
            }
        }, 20L, 40L);
    }

    private void need(boolean condition, String name) {
        if (!condition) throw new IllegalStateException(name);
        getLogger().info("PASS messages " + name);
    }

    private void command(String command) {
        getLogger().info("BEGIN messages command " + command);
        need(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command), "dispatch " + command);
    }

    private long schedules() {
        return Bukkit.getScheduler().getPendingTasks().stream()
            .filter(task -> task.getOwner().getName().equals("ShareControl") && !task.isCancelled()).count();
    }

    private long joins() {
        return java.util.Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(listener -> listener.getPlugin().getName().equals("ShareControl"))
            .filter(listener -> listener.getListener().getClass().getName().contains("PaperUpdatePlatform"))
            .count();
    }

    private long allListeners() {
        return HandlerList.getHandlerLists().stream()
            .flatMap(list -> java.util.Arrays.stream(list.getRegisteredListeners()))
            .filter(listener -> listener.getPlugin().getName().equals("ShareControl")).count();
    }

    private void deniedJoin() throws Exception {
        var permissionReads = new AtomicInteger();
        var messages = new AtomicInteger();
        var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> {
                    if (args != null && args.length == 1 && "sharecontrol.notify.update".equals(args[0])) {
                        permissionReads.incrementAndGet();
                    }
                    yield false;
                }
                case "sendMessage", "sendActionBar" -> { messages.incrementAndGet(); yield null; }
                case "toString", "getName" -> "QualificationPlayer";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var event = new PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null);
        for (var listener : PlayerJoinEvent.getHandlerList().getRegisteredListeners()) {
            if (listener.getPlugin() == target &&
                listener.getListener().getClass().getName().contains("PaperUpdatePlatform")) {
                listener.callEvent(event);
            }
        }
        need(permissionReads.get() == 1 && messages.get() == 0, "one denied update join response");
    }

    private void initial() throws Exception {
        need(target.isEnabled(), "candidate enabled");
        String version = System.getenv("QUALIFICATION_VERSION");
        need(target.getPluginMeta().getVersion().equals(version), "candidate version " + version);
        String config = Files.readString(data.resolve("config.yml"));
        need(config.contains("config-version: 1"), "generated config version 1");
        Path locales = data.resolve("locales");
        try (var files = Files.list(locales)) {
            need(files.map(p -> p.getFileName().toString()).sorted().toList()
                .equals(List.of("en.properties", "ru.properties")), "generated locales");
        }
        for (String tag : List.of("en", "ru")) {
            String catalog = Files.readString(locales.resolve(tag + ".properties"));
            need(catalog.contains("base.usage=") && catalog.contains("updates.usage="), tag + " domain keys");
        }
        need(schedules() == 1 && joins() == 1, "initial one schedule and update listener");
        deniedJoin();
        command("sc version");
        command("sc update check");
        var installed = Path.of("plugins/ShareControl.jar");
        String before = fingerprint(installed, "before compatible notice");
        offlineClient();
        controlledUpdates();
        controlledOverlap();
        need(fingerprint(installed, "after compatible notice").equals(before) &&
            Files.mismatch(installed, Path.of(System.getenv("CANDIDATE"))) == -1, "installed candidate unchanged");
        referenceUpgrade();
    }

    private void offlineClient() throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(Path.of(System.getenv("CANDIDATE")))));
        String version = target.getPluginMeta().getVersion();
        String manifest = """
            {"schemaVersion":1,"version":"%s","channel":"stable","artifacts":[{
              "file":"ShareControl-Paper26.3.jar","sha256":"%s","minimumJava":25,
              "testedEnvironments":[{"minecraftVersion":"26.3","platform":{"type":"paper","version":"%s"},
              "javaRuntime":"%s"}]}]}
            """;
        String listing = """
            [{"id":1,"tag_name":"v%s","draft":false,"prerelease":false,
              "body":"<!-- sharecontrol-release-schema: 1 -->","assets":[
              {"id":2,"name":"sharecontrol-release.json","state":"uploaded","size":1},
              {"id":3,"name":"ShareControl-Paper26.3.jar","state":"uploaded","size":1}]}]
            """.formatted(version);
        int paperBuild = Integer.parseInt(System.getenv("PAPER_BUILD"));
        String current = Integer.toString(paperBuild);
        String next = Integer.toString(Math.addExact(paperBuild, 1));
        var input = new SelectionInput(new PlatformVersion("paper", current), "26.3", 25, "stable", "2.9.9");
        for (String build : List.of(current, next, "invalid")) {
            String body = manifest.formatted(version, hash, build, Runtime.version().toString());
            var requests = new AtomicInteger();
            var client = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE), uri -> {
                requests.incrementAndGet();
                return uri.getPath().contains("/assets/") ? body : listing;
            });
            SelectionResult result = client.check(input);
            need(requests.get() == 2, "offline listing and manifest " + build);
            if (build.equals(current)) {
                need(result instanceof SelectionResult.Update update &&
                    update.getVersion().equals(version) && update.getArtifact().getSha256().equals(hash),
                    "offline candidate selected with matching digest");
            } else if (build.equals(next)) {
                need(result == SelectionResult.NoCompatibleBuild.INSTANCE, "future build rejected");
            } else {
                need(result instanceof SelectionResult.Unavailable, "malformed build rejected");
            }
        }
        String compatible = manifest.formatted(version, hash, current, Runtime.version().toString());
        var client = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE),
            uri -> uri.getPath().contains("/assets/") ? compatible : listing);
        var installed = new SelectionInput(input.getPlatform(), input.getMinecraftVersion(), 25, "stable", version);
        need(client.check(installed) instanceof SelectionResult.Current, "offline current candidate");
        var timeoutRequests = new AtomicInteger();
        var timeout = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE), uri -> {
            timeoutRequests.incrementAndGet();
            throw new IllegalArgumentException("fixture timeout");
        });
        need(timeout.check(input) instanceof SelectionResult.Unavailable && timeoutRequests.get() == 1,
            "offline timeout stops after one request");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void controlledUpdates() throws Exception {
        Path root = Path.of("/work/messages/deferred-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), "base.version=Versión {version}\n");
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var snapshot = new MessageCatalogStore(Set.of(domain)).loadInstalled(root,
            new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleMode.AUTO), false);
        var messages = new MessageService(() -> snapshot);
        var input = new SelectionInput(new PlatformVersion("paper", System.getenv("PAPER_BUILD")),
            "26.3", 25, "stable", "2.9.9");
        var environment = new AtomicReference<>(input);
        var environmentReads = new AtomicInteger();
        var requests = new AtomicInteger();
        var replies = new AtomicInteger();
        var deliveries = new LinkedBlockingQueue<Runnable>();
        var join = new AtomicReference<Function1>();
        var settings = new AtomicReference<Function1>();
        var result = new SelectionResult.Update("3.0.0",
            new Artifact("ShareControl-Paper26.3.jar", "0".repeat(64), 25, List.of()));
        var service = new UpdateCheckService(getLogger(), Executors.newSingleThreadExecutor(), deliveries::add,
            ignored -> { requests.incrementAndGet(); return result; });
        var platform = (UpdatePlatform) Proxy.newProxyInstance(UpdatePlatform.class.getClassLoader(),
            new Class<?>[] { UpdatePlatform.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getDelivery" -> (java.util.concurrent.Executor) deliveries::add;
                case "onJoin" -> {
                    join.set((Function1) args[0]);
                    yield (AutoCloseable) () -> join.set(null);
                }
                case "observeSettings" -> {
                    settings.set((Function1) args[0]);
                    ((Runnable) settings.get().invoke(new UpdateSettings(false, 1, true))).run();
                    yield (AutoCloseable) () -> settings.set(null);
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var lifecycle = new UpdatesLifecycle(() -> {
            environmentReads.incrementAndGet();
            return environment.get();
        }, service, platform, messages, getLogger());
        try {
            lifecycle.start();
            Function1<String, Boolean> allow = node -> node.equals("sharecontrol.notify.update");
            Function1<String, Boolean> deny = node -> false;
            need(join.get().invoke(allow) == null && requests.get() == 0, "empty cache join makes no request");
            environmentReads.set(0);
            need(join.get().invoke(deny) == null && environmentReads.get() == 0 && requests.get() == 0,
                "denied join reads no environment and makes no request");
            service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS);
            var notice = (Message) join.get().invoke(allow);
            need(notice != null && notice.getCause() == MessageCause.STANDALONE_NOTICE &&
                notice.getKey().equals("update-available") && requests.get() == 1,
                "authorized cached join sends one notice without a request");
            paperDelivery(notice);
            need(join.get().invoke(deny) == null && requests.get() == 1, "denied cached join stays silent");
            ((Runnable) settings.get().invoke(new UpdateSettings(false, 1, false))).run();
            environmentReads.set(0);
            need(join.get().invoke(allow) == null && environmentReads.get() == 0,
                "disabled notice skips environment");
            ((Runnable) settings.get().invoke(new UpdateSettings(false, 1, true))).run();
            environment.set(new SelectionInput(input.getPlatform(), input.getMinecraftVersion(), 25,
                "stable", "2.9.8"));
            need(join.get().invoke(allow) == null && requests.get() == 1, "different input has no cached notice");
            environment.set(input);
            kotlin.jvm.functions.Function1<SelectionResult, Unit> reply = ignored -> {
                replies.incrementAndGet();
                return Unit.INSTANCE;
            };
            service.checkAndDeliver(input, reply);
            Runnable queued = deliveries.poll(5, TimeUnit.SECONDS);
            need(queued != null, "deferred reply queued");
            queued.run();
            need(replies.get() == 1, "deferred service reply delivered");
            service.checkAndDeliver(input, reply);
            queued = deliveries.poll(5, TimeUnit.SECONDS);
            need(queued != null, "invalidated reply queued");
            service.invalidate();
            queued.run();
            need(replies.get() == 1, "invalidated service suppresses queued reply");
            service.checkAndDeliver(input, reply);
            queued = deliveries.poll(5, TimeUnit.SECONDS);
            need(queued != null, "stop reply queued");
            lifecycle.stop();
            queued.run();
            need(replies.get() == 1 && join.get() == null, "stopped lifecycle suppresses reply and removes join");
        } finally {
            lifecycle.stop();
        }
    }

    private void paperDelivery(Message notice) throws Exception {
        Path root = Path.of("/work/messages/paper-delivery-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), """
            base.version=Versión {version}
            updates.update-available=Actualización {version}: {file}
            """);
        var base = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var updates = new MessageDomain("updates", UpdateCheckCommand.class, Map.of(
            "usage", Set.of(), "permission-denied", Set.of("permission"),
            "environment-unavailable", Set.of(), "update-available", Set.of("version", "file"),
            "current", Set.of("version"), "no-compatible-build", Set.of(), "source-unavailable", Set.of()),
            Set.of());
        var store = new MessageCatalogStore(Set.of(base, updates));
        var settings = new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleMode.AUTO);
        var activeCatalog = new AtomicReference<>(store.loadInstalled(root, settings, false));
        var messages = new MessageService(activeCatalog::get);
        var locale = new AtomicReference<>("es");
        var connected = new AtomicBoolean(true);
        var active = new AtomicBoolean(true);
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
                if (method.getName().equals("getSender")) return player;
                throw new UnsupportedOperationException(method.getName());
            });
        var context = new AtomicReference<CommandContext>();
        var rootCommand = new RootCommand(Map.of("probe", (ctx, args) -> {
            context.set(ctx);
            return true;
        }));
        var access = new PaperAccess((sender, node) -> sender.hasPermission(node), new PermissionRegistrar() {
            @Override public void register(ActionPermission action) {}
            @Override public void unregister(String node) {}
        });
        var command = new PaperRootCommand(this, rootCommand, access, messages, active::get);
        command.execute(stack, new String[] { "probe" });
        need(context.get() != null, "Paper command captured context");
        context.get().reply(notice);
        need(sent.equals(List.of("[ShareControl] Actualización 3.0.0: ShareControl-Paper26.3.jar")),
            "cached notice delivered through Paper with prefix and locale");
        var message = new Message("base", "version", Map.of("version", "&c{literal}"),
            MessageCause.COMMAND_REPLY, MessageChannel.CHAT);
        locale.set("en");
        queuePaperReply(context.get(), message);
        var spanish = root.resolve("locales/es.properties");
        Files.writeString(spanish, replaceKey(Files.readString(spanish), "base.version", "Recargada {version}"));
        activeCatalog.set(store.loadInstalled(root, settings, false));
        locale.set("es");
        laterPaperCheck(() -> {
            need(sent.equals(List.of("[ShareControl] Actualización 3.0.0: ShareControl-Paper26.3.jar",
                "Recargada &c{literal}")), "Paper deferred reply uses current locale, reloaded catalog and literal argument");
            queuePaperReply(context.get(), message);
            connected.set(false);
            laterPaperCheck(() -> {
                need(sent.size() == 2, "Paper drops reply after disconnect");
                connected.set(true);
                queuePaperReply(context.get(), message);
                active.set(false);
                laterPaperCheck(() -> need(sent.size() == 2, "Paper drops reply after session invalidation"));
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
        need(!worker.isAlive() && failure.get() == null, "Paper reply queued from worker");
    }

    private void laterPaperCheck(Runnable check) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                check.run();
            } catch (Throwable failure) {
                failure.printStackTrace();
                getLogger().severe("FAIL messages Paper delivery");
                Bukkit.shutdown();
            }
        }, 2L);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void controlledOverlap() throws Exception {
        Path root = Path.of("/work/messages/overlap-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), """
            updates.update-available=Actualización {version}: {file}
            updates.current=Actual {version}
            updates.no-compatible-build=Sin compilación
            updates.source-unavailable=Sin conexión
            updates.permission-denied=Permiso {permission}
            """);
        var domain = new MessageDomain("updates", UpdateCheckCommand.class, Map.of(
            "usage", Set.of(), "permission-denied", Set.of("permission"),
            "environment-unavailable", Set.of(), "update-available", Set.of("version", "file"),
            "current", Set.of("version"), "no-compatible-build", Set.of(), "source-unavailable", Set.of()),
            Set.of());
        var snapshot = new MessageCatalogStore(Set.of(domain)).loadInstalled(root,
            new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleMode.AUTO), false);
        var messages = new MessageService(() -> snapshot);
        var input = new SelectionInput(new PlatformVersion("paper", System.getenv("PAPER_BUILD")),
            "26.3", 25, "stable", "2.9.9");
        var requests = new AtomicInteger();
        var environmentReads = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var deliveries = new LinkedBlockingQueue<Runnable>();
        var timer = new AtomicReference<Function0>();
        var outcome = new AtomicReference<SelectionResult>(new SelectionResult.Update("3.0.0",
            new Artifact("ShareControl-Paper26.3.jar", "0".repeat(64), 25, List.of())));
        var service = new UpdateCheckService(getLogger(), Executors.newSingleThreadExecutor(), deliveries::add,
            ignored -> {
                requests.incrementAndGet();
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("fixture gate timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return outcome.get();
            });
        var environment = (ru.h1karo.sharecontrol.updates.UpdateEnvironment) () -> {
            environmentReads.incrementAndGet();
            return input;
        };
        var platform = (UpdatePlatform) Proxy.newProxyInstance(UpdatePlatform.class.getClassLoader(),
            new Class<?>[] { UpdatePlatform.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getDelivery" -> (java.util.concurrent.Executor) deliveries::add;
                case "onJoin" -> (AutoCloseable) () -> {};
                case "repeat" -> {
                    timer.set((Function0) args[1]);
                    yield (AutoCloseable) () -> timer.set(null);
                }
                case "observeSettings" -> {
                    ((Runnable) ((Function1) args[0]).invoke(new UpdateSettings(true, 1, true))).run();
                    yield (AutoCloseable) () -> {};
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var lifecycle = new UpdatesLifecycle(environment, service, platform, messages, getLogger());
        var command = new UpdateCheckCommand(environment, service, new CommandAuthorizer());
        var permitted = new AtomicBoolean(false);
        var replies = new ArrayList<Message>();
        var context = new CommandContext() {
            @Override public boolean hasPermission(String permission) {
                return permitted.get() && permission.equals("sharecontrol.command.update-check");
            }
            @Override public void reply(Message message) { replies.add(message); }
        };
        try {
            need(command.execute(context, List.of("check")), "denied update command handled");
            need(replies.size() == 1 && replies.get(0).getCause() == MessageCause.PERMISSION_DENIAL &&
                replies.get(0).getArguments().equals(Map.of("permission", "sharecontrol.command.update-check")) &&
                environmentReads.get() == 0 && requests.get() == 0, "denied update command reads no environment");
            need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText()
                .equals("[ShareControl] Permiso sharecontrol.command.update-check"), "localized denial and argument");
            replies.clear();
            permitted.set(true);
            lifecycle.start();
            need(entered.await(5, TimeUnit.SECONDS), "startup request entered");
            need(timer.get() != null, "one refresh timer registered");
            timer.get().invoke();
            need(command.execute(context, List.of("check")), "manual overlaps scheduled refresh");
            need(requests.get() == 1 && replies.isEmpty(), "overlap shares one pending request");
            release.countDown();
            for (int i = 0; i < 3; i++) {
                Runnable delivery = deliveries.poll(5, TimeUnit.SECONDS);
                need(delivery != null, "overlap delivery " + i);
                delivery.run();
            }
            need(replies.size() == 1 && replies.get(0).getKey().equals("update-available") &&
                replies.get(0).getArguments().equals(Map.of("version", "3.0.0", "file", "ShareControl-Paper26.3.jar")) &&
                requests.get() == 1, "overlap returns one compatible manual reply");
            need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText()
                .equals("Actualización 3.0.0: ShareControl-Paper26.3.jar"), "localized update arguments");
            var outcomes = List.<SelectionResult>of(new SelectionResult.Current("2.9.9"),
                SelectionResult.NoCompatibleBuild.INSTANCE, new SelectionResult.Unavailable("fixture timeout"));
            var keys = List.of("current", "no-compatible-build", "source-unavailable");
            var texts = List.of("Actual 2.9.9", "Sin compilación", "Sin conexión");
            for (int i = 0; i < outcomes.size(); i++) {
                replies.clear();
                outcome.set(outcomes.get(i));
                command.execute(context, List.of("check"));
                // A failed lookup queues its warning before the command reply.
                for (int j = 0; j < (i == 2 ? 2 : 1); j++) {
                    Runnable delivery = deliveries.poll(5, TimeUnit.SECONDS);
                    need(delivery != null, "outcome delivery " + i + "/" + j);
                    delivery.run();
                }
                need(replies.size() == 1 && replies.get(0).getKey().equals(keys.get(i)) &&
                    requests.get() == i + 2, "one request and reply for " + keys.get(i));
                need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText().equals(texts.get(i)),
                    "localized outcome " + keys.get(i));
            }
        } finally {
            release.countDown();
            lifecycle.stop();
        }
    }

    private void writeConfig(String mode, boolean background, int interval) throws Exception {
        Files.writeString(data.resolve("config.yml"), """
            config-version: 1
            locale:
              console: es
              default: es
              mode: %s
            updates:
              background-checks: %s
              interval-minutes: %d
              notify-on-join: true
            defaults:
              marked-block-break: dismantle-without-rewards
            worlds: {}
            """.formatted(mode, background, interval));
    }

    private static boolean line(List<LocaleReportLine> lines, String type, String key) {
        return lines.stream().anyMatch(item -> item.getKey().equals(type) &&
            key.equals(item.getArguments().get("key")));
    }

    private static boolean approval(List<LocaleReportLine> lines, String count, String diagnostics, String awaiting) {
        return lines.stream().anyMatch(item -> item.getKey().equals("approved") &&
            count.equals(item.getArguments().get("count")) &&
            diagnostics.equals(item.getArguments().get("diagnostics")) &&
            awaiting.equals(item.getArguments().get("awaiting")));
    }

    private String fingerprint(Path file, String stage) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        getLogger().info("SHA-256 " + digest + " " + file + " " + stage);
        return digest;
    }

    private void referenceUpgrade() throws Exception {
        Path root = Path.of("/work/messages/reference-fixture");
        Files.createDirectories(root.resolve("locales"));
        Path es = root.resolve("locales/es.properties");
        Path mx = root.resolve("locales/es-MX.properties");
        String pack = """
            base.help=Ayuda
            base.version=Versión {version}
            updates.usage=Usage
            """;
        Files.writeString(es, pack);
        Files.writeString(mx, pack);
        var old = new HashMap<String, ReferenceTemplate>();
        old.put("base.help", new ReferenceTemplate("Help", Set.of()));
        old.put("base.version", new ReferenceTemplate("Version {version}", Set.of("version")));
        old.put("updates.usage", new ReferenceTemplate("Usage", Set.of()));
        new LocaleMaintenance(root, old).recordStartedReference();
        var next = new HashMap<>(old);
        next.put("base.help", new ReferenceTemplate("Help changed", Set.of()));
        next.put("base.version", new ReferenceTemplate("Version {version} {build}", Set.of("version", "build")));
        next.put("updates.usage", new ReferenceTemplate("New usage", Set.of()));
        next.put("updates.extra", new ReferenceTemplate("New entry", Set.of()));
        var maintenance = new LocaleMaintenance(root, next);
        maintenance.recordStartedReference();
        String initial = fingerprint(es, "before upgrade check");
        var check = maintenance.check("es");
        need(fingerprint(es, "after upgrade check").equals(initial), "check preserves translation");
        need(line(check, "review", "base.help") && line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version") && line(check, "new-missing", "updates.extra"),
            "Spanish upgrade reports reviews, mismatch and missing key");
        maintenance.sync("es");
        String withStub = fingerprint(es, "after upgrade sync");
        need(!initial.equals(withStub), "sync added stub");
        need(line(maintenance.check("es"), "awaiting", "updates.extra"), "sync stub awaits translation");
        need(approval(maintenance.approve("es", new LocaleApprovalScope.Domain("updates")), "1", "0", "1"),
            "domain approval retains awaiting translation");
        check = maintenance.check("es");
        need(line(check, "review", "base.help") && !line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version"), "domain scope preserves other review and mismatch");
        need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "1", "1", "1"),
            "bulk approval retains mismatch and stub");
        need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "0", "1", "1"),
            "repeat bulk approval is idempotent");
        need(line(maintenance.check("es-MX"), "review", "updates.usage"), "other locale remains unapproved");
        need(fingerprint(es, "after domain and bulk approvals").equals(withStub), "approval preserves translation");
        String translated = Files.readString(es).replace("base.version=Versión {version}",
            "base.version=Versión {version} {build}").replace("updates.extra=New entry", "updates.extra=Entrada nueva");
        Files.writeString(es, translated);
        String edited = fingerprint(es, "operator corrected placeholders");
        need(!line(maintenance.check("es"), "awaiting", "updates.extra"), "translated stub clears awaiting");
        need(approval(maintenance.approve("es", new LocaleApprovalScope.Key("base.version")), "1", "0", "0"),
            "corrected parameter entry can be approved");
        need(fingerprint(es, "after key approval").equals(edited), "key approval preserves translation");
        var later = new HashMap<>(next);
        later.put("base.help", new ReferenceTemplate("Help changed again", Set.of()));
        var reopened = new LocaleMaintenance(root, later);
        reopened.recordStartedReference();
        need(line(reopened.check("es"), "review", "base.help"), "later English wording reopens review");
    }

    private void denyOne(String subcommand, String allowed) {
        var console = Bukkit.getConsoleSender();
        var denial = console.addAttachment(this, "sharecontrol.command." + subcommand, false);
        try {
            need(!console.hasPermission("sharecontrol.command." + subcommand)
                && console.hasPermission("sharecontrol.command." + allowed), "only " + subcommand + " denied");
            command("sc " + subcommand);
            command("sharecontrol " + subcommand);
        } finally {
            console.removeAttachment(denial);
        }
    }

    private void deniedCommands() throws Exception {
        var console = Bukkit.getConsoleSender();
        Path config = data.resolve("config.yml");
        String saved = Files.readString(config);
        var reload = console.addAttachment(this, "sharecontrol.command.reload", false);
        var sync = console.addAttachment(this, "sharecontrol.command.locale-sync", false);
        try {
            need(!console.hasPermission("sharecontrol.command.reload") &&
                !console.hasPermission("sharecontrol.command.locale-sync"), "console permission overrides");
            Files.writeString(config, "config-version: 999\n");
            command("sc reload");
            command("sc locale sync de");
            need(!Files.exists(data.resolve("locales/de.properties")), "denied sync creates no file");
        } finally {
            console.removeAttachment(reload);
            console.removeAttachment(sync);
            Files.writeString(config, saved);
        }
    }

    private String replaceKey(String text, String key, String value) {
        return Pattern.compile("(?m)^" + Pattern.quote(key) + "=.*$")
            .matcher(text).replaceFirst(java.util.regex.Matcher.quoteReplacement(key + "=" + value));
    }

    private void configure() throws Exception {
        Path locales = data.resolve("locales");
        String english = Files.readString(locales.resolve("en.properties"));
        String spanish = replaceKey(english, "base.version", "&aVersion de prueba {version}");
        spanish = replaceKey(spanish, "base.help", "&aAyuda de prueba");
        spanish = replaceKey(spanish, "base.no-permission", "&cPermiso denegado");
        spanish = replaceKey(spanish, "updates.source-unavailable", "&cServicio no disponible");
        Files.writeString(locales.resolve("es.properties"), spanish);
        Path pack = locales.resolve("es.properties");
        Files.writeString(pack, spanish.replaceAll("(?m)^updates\\.usage=.*\\R?", "") +
            "\nlegacy.foo=Owner value\n");
        String prepared = fingerprint(pack, "operator removed key and added unknown");
        command("sc locale sync es");
        String synchronizedHash = fingerprint(pack, "after sync");
        need(!synchronizedHash.equals(prepared), "sync changed prepared file");
        String synced = Files.readString(pack);
        need(synced.contains("updates.usage=") && synced.contains("legacy.foo=Owner value") &&
            synced.contains("[ShareControl:unknown]"), "sync adds missing key and preserves unknown value");
        command("sc locale sync es");
        need(fingerprint(pack, "after repeated sync").equals(synchronizedHash), "repeated sync is unchanged");
        command("sc locale check es");
        need(fingerprint(pack, "after check").equals(synchronizedHash), "check preserves synchronized file");
        command("sc locale approve es --domain updates");
        command("sc locale approve es --all");
        command("sc locale approve es --all");
        need(fingerprint(pack, "after approvals").equals(synchronizedHash), "approvals preserve synchronized file");
        Files.writeString(pack, spanish);
        fingerprint(pack, "operator restored Spanish");
        writeConfig("force", false, 1);
        command("sc reload");
        command("sc version");
        command("sc help");
        command("sharecontrol help");
        command("sharecontrol version");
        denyOne("help", "version");
        denyOne("version", "help");
        command("sc locale check es");
        need(Files.readString(locales.resolve("en.properties")).equals(english), "English file preserved");
        checkCatalogs(locales);
        deniedCommands();
    }

    private void checkCatalogs(Path locales) throws Exception {
        Path spanish = locales.resolve("es.properties");
        String original = Files.readString(spanish);
        Files.writeString(locales.resolve("es-MX.properties"),
            replaceKey(original, "base.version", "Region {version}"));
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var store = new MessageCatalogStore(Set.of(domain));
        var auto = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleMode.AUTO), false);
        var messages = new MessageService(() -> auto);
        var message = new Message("base", "version", Map.of("version", "&c{literal}"),
            MessageCause.PERMISSION_DENIAL, MessageChannel.CHAT);
        need(messages.resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Region &c{literal}"), "exact locale and literal argument");
        need(messages.resolve(message, Locale.forLanguageTag("es-AR")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "base locale fallback");
        need(messages.resolve(message, Locale.JAPANESE).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "default locale fallback");
        var force = store.loadInstalled(data, new LocaleSettings(Locale.ENGLISH,
            Locale.forLanguageTag("es"), LocaleMode.FORCE), false);
        need(new MessageService(() -> force).resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "forced locale");
        Files.delete(locales.resolve("es-MX.properties"));
        Files.writeString(spanish, replaceKey(original, "base.version", "Broken {wrong}"));
        Path english = locales.resolve("en.properties");
        Files.writeString(english, replaceKey(Files.readString(english), "base.version", "Disk English {version}"));
        command("sc reload");
        command("sc version");
        command("sc help");
        var broken = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleMode.FORCE), false);
        need(broken.getDiagnostics().stream().anyMatch(d -> "base.version".equals(d.getKey())),
            "bad placeholder diagnosed");
        need(new MessageService(() -> broken).resolve(message, null).plainText()
            .equals("[ShareControl] Installed ShareControl version: &c{literal}."), "packaged fallback");
        Files.writeString(spanish, original);
    }

    private void disabledSchedule() throws Exception {
        need(schedules() == 0 && joins() == 1, "disabled refresh retains one listener");
        command("sharecontrol update check");
    }

    private void enableSchedule() throws Exception {
        writeConfig("auto", true, 1);
        command("sc reload");
    }

    private void enabledSchedule() throws Exception {
        need(schedules() == 1 && joins() == 1, "enabled refresh one schedule");
        command("sc reload");
        writeConfig("forced", false, 0);
        command("sc reload");
    }

    private void invalidReload() throws Exception {
        need(schedules() == 1 && joins() == 1, "invalid reload retains schedule");
        writeConfig("auto", true, 1);
    }

    @SuppressWarnings("deprecation")
    private void reloadServer() throws Exception {
        need(schedules() == 1 && joins() == 1, "before reload one schedule and listener");
        Files.writeString(RELOAD_MARKER, ProcessHandle.current().pid() + "\n" +
            System.identityHashCode(target.getClass().getClassLoader()) + "\n" + allListeners() + "\n");
        getLogger().info("BEGIN messages pending old reply");
        command("sc update check");
        getLogger().info("BEGIN messages isolated Paper reload");
        // Full server reload is a stress test in this disposable server only.
        Bukkit.reload();
    }

    private void afterReload() throws Exception {
        var previous = Files.readAllLines(RELOAD_MARKER);
        need(Long.toString(ProcessHandle.current().pid()).equals(previous.get(0)), "reload same process");
        need(!Integer.toString(System.identityHashCode(target.getClass().getClassLoader())).equals(previous.get(1)),
            "reload new plugin loader");
        need(target.isEnabled() && schedules() == 1 && joins() == 1, "reload one schedule and update listener");
        need(Long.toString(allListeners()).equals(previous.get(2)), "reload no accumulated listeners");
        deniedJoin();
        getLogger().info("BEGIN messages re-enabled command");
        command("sc version");
        getLogger().info("PASS messages qualification complete");
        Bukkit.shutdown();
    }
}
