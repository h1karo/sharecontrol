// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.command.CommandAuthorizer;
import ru.h1karo.sharecontrol.command.CommandContext;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.updates.release.Artifact;
import ru.h1karo.sharecontrol.updates.release.PlatformVersion;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdateMessages;
import ru.h1karo.sharecontrol.updates.UpdateSettings;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand;

final class UpdateScenarios {
    private final MessageFixture probe;

    UpdateScenarios(MessageFixture probe) {
        this.probe = probe;
    }

    void controlledUpdates() throws Exception {
        Path root = Path.of("/work/messages/deferred-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), "base.version=Versión {version}\n");
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var snapshot = new MessageCatalogStore(Set.of(domain)).loadInstalled(root,
            new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.AUTO), false);
        var messages = new MessageService(() -> snapshot);
        var input = new SelectionInput(new PlatformVersion("paper", System.getenv("PAPER_BUILD")),
            "26.3", 25, "stable", "2.9.9");
        var environment = new AtomicReference<>(input);
        var environmentReads = new AtomicInteger();
        var requests = new AtomicInteger();
        var platform = new ControlledUpdatePlatform(new UpdateSettings(false, 1, true));
        var result = new SelectionResult.Update("3.0.0",
            new Artifact("ShareControl-Paper26.3.jar", "0".repeat(64), 25, List.of()));
        var service = new UpdateCheckService(
            probe.plugin.getLogger(), Executors.newSingleThreadExecutor(), platform::enqueueDelivery,
            ignored -> { requests.incrementAndGet(); return result; });
        var lifecycle = new UpdatesLifecycle(() -> {
            environmentReads.incrementAndGet();
            return environment.get();
        }, service, platform, messages, probe.plugin.getLogger());
        try {
            lifecycle.start();
            Function1<String, Boolean> allow = node -> node.equals("sharecontrol.notify.update");
            Function1<String, Boolean> deny = node -> false;
            probe.need(platform.join(allow) == null && environmentReads.get() == 1 && requests.get() == 0,
                "empty cache join makes no request");
            environmentReads.set(0);
            probe.need(platform.join(deny) == null && environmentReads.get() == 0 && requests.get() == 0,
                "denied join reads no environment and makes no request");
            service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS);
            var notice = platform.join(allow);
            probe.need(notice != null && notice.getCause() == Message.Cause.STANDALONE_NOTICE &&
                notice.getKey().equals("update-available") && requests.get() == 1,
                "authorized cached join sends one notice without a request");
            new PaperDelivery(probe).run(notice);
            probe.need(environmentReads.get() == 1, "authorized notice reads cache input once");
            environmentReads.set(0);
            probe.need(platform.join(deny) == null && environmentReads.get() == 0 && requests.get() == 1,
                "denied cached join skips cache input and stays silent");
            platform.apply(new UpdateSettings(false, 1, false));
            environmentReads.set(0);
            probe.need(platform.join(allow) == null && environmentReads.get() == 0,
                "disabled notice skips environment");
            platform.apply(new UpdateSettings(false, 1, true));
            environment.set(new SelectionInput(input.getPlatform(), input.getMinecraftVersion(), 25,
                "stable", "2.9.8"));
            probe.need(platform.join(allow) == null && requests.get() == 1, "different input has no cached notice");
            environment.set(input);
            checkDeferredReplies(service, input, platform, lifecycle);
        } finally {
            lifecycle.stop();
        }
    }

    private void checkDeferredReplies(
        UpdateCheckService service,
        SelectionInput input,
        ControlledUpdatePlatform platform,
        UpdatesLifecycle lifecycle
    ) throws InterruptedException {
        var replies = new AtomicInteger();
        Function1<SelectionResult, Unit> reply = ignored -> {
            replies.incrementAndGet();
            return Unit.INSTANCE;
        };
        service.checkAndDeliver(input, reply);
        Runnable queued = platform.poll();
        probe.need(queued != null, "deferred reply queued");
        queued.run();
        probe.need(replies.get() == 1, "deferred service reply delivered");
        service.checkAndDeliver(input, reply);
        queued = platform.poll();
        probe.need(queued != null, "invalidated reply queued");
        service.invalidate();
        queued.run();
        probe.need(replies.get() == 1, "invalidated service suppresses queued reply");
        service.checkAndDeliver(input, reply);
        queued = platform.poll();
        probe.need(queued != null, "stop reply queued");
        lifecycle.stop();
        queued.run();
        probe.need(replies.get() == 1 && !platform.hasRegistrations(), "stopped lifecycle suppresses reply and removes join");
    }

    private MessageService overlapCatalog() throws Exception {
        Path root = Path.of("/work/messages/overlap-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), """
            updates.update-available=Actualización {version}: {file}
            updates.current=Actual {version}
            updates.no-compatible-build=Sin compilación
            updates.source-unavailable=Sin conexión
            updates.permission-denied=Permiso {permission}
            """);
        var domain = new MessageDomain("updates", UpdateMessages.class, Map.of(
            "usage", Set.of(), "permission-denied", Set.of("permission"),
            "environment-unavailable", Set.of(), "update-available", Set.of("version", "file"),
            "current", Set.of("version"), "no-compatible-build", Set.of(), "source-unavailable", Set.of()),
            Set.of());
        var snapshot = new MessageCatalogStore(Set.of(domain)).loadInstalled(root,
            new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.AUTO), false);
        return new MessageService(() -> snapshot);
    }

    private SelectionResult awaitOutcome(
        AtomicInteger requests,
        CountDownLatch entered,
        CountDownLatch release,
        AtomicReference<SelectionResult> outcome
    ) {
        requests.incrementAndGet();
        entered.countDown();
        try {
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("fixture gate timeout");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }

        return outcome.get();
    }

    void controlledOverlap() throws Exception {
        var messages = overlapCatalog();
        var input = new SelectionInput(new PlatformVersion("paper", System.getenv("PAPER_BUILD")),
            "26.3", 25, "stable", "2.9.9");
        var requests = new AtomicInteger();
        var environmentReads = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var platform = new ControlledUpdatePlatform(new UpdateSettings(true, 1, true));
        var outcome = new AtomicReference<SelectionResult>(new SelectionResult.Update("3.0.0",
            new Artifact("ShareControl-Paper26.3.jar", "0".repeat(64), 25, List.of())));
        var service = new UpdateCheckService(
            probe.plugin.getLogger(), Executors.newSingleThreadExecutor(), platform::enqueueDelivery,
            ignored -> awaitOutcome(requests, entered, release, outcome));
        var environment = (ru.h1karo.sharecontrol.updates.UpdateEnvironment) () -> {
            environmentReads.incrementAndGet();
            return input;
        };
        var lifecycle = new UpdatesLifecycle(environment, service, platform, messages, probe.plugin.getLogger());
        var command = new UpdateCheckCommand(environment, service, new CommandAuthorizer());
        var permitted = new AtomicBoolean(false);
        var replies = new ArrayList<Message>();
        var context = new CommandContext() {
            @Override public boolean checkPermissionAndReportFailure(String permission) {
                return permitted.get() && permission.equals("sharecontrol.command.update-check");
            }
            @Override public void reply(Message message) { replies.add(message); }
        };
        try {
            probe.need(command.execute(context, List.of("check")), "denied update command handled");
            probe.need(replies.size() == 1 && replies.get(0).getCause() == Message.Cause.PERMISSION_DENIAL &&
                replies.get(0).getArguments().equals(Map.of("permission", "sharecontrol.command.update-check")) &&
                environmentReads.get() == 0 && requests.get() == 0, "denied update command reads no environment");
            probe.need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText()
                .equals("[ShareControl] Permiso sharecontrol.command.update-check"), "localized denial and argument");
            replies.clear();
            permitted.set(true);
            lifecycle.start();
            probe.need(entered.await(5, TimeUnit.SECONDS), "startup request entered");
            probe.need(platform.hasTimer(), "one refresh timer registered");
            platform.refresh();
            probe.need(command.execute(context, List.of("check")), "manual overlaps scheduled refresh");
            probe.need(requests.get() == 1 && replies.isEmpty(), "overlap shares one pending request");
            release.countDown();
            for (int i = 0; i < 3; i++) {
                Runnable delivery = platform.poll();
                probe.need(delivery != null, "overlap delivery " + i);
                delivery.run();
            }

            probe.need(replies.size() == 1 && replies.get(0).getKey().equals("update-available") &&
                replies.get(0).getArguments().equals(Map.of("version", "3.0.0", "file", "ShareControl-Paper26.3.jar")) &&
                requests.get() == 1, "overlap returns one compatible manual reply");
            probe.need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText()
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
                    Runnable delivery = platform.poll();
                    probe.need(delivery != null, "outcome delivery " + i + "/" + j);
                    delivery.run();
                }

                probe.need(replies.size() == 1 && replies.get(0).getKey().equals(keys.get(i)) &&
                    requests.get() == i + 2, "one request and reply for " + keys.get(i));
                probe.need(messages.resolve(replies.get(0), Locale.forLanguageTag("es")).plainText().equals(texts.get(i)),
                    "localized outcome " + keys.get(i));
            }
        } finally {
            release.countDown();
            lifecycle.stop();
        }

        if (platform.hasRegistrations()) {
            throw new AssertionError("Update registration survived shutdown");
        }
    }
}
