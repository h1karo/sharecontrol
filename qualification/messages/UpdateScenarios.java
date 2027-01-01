// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kotlin.Unit;
import ru.h1karo.sharecontrol.command.CommandAuthorizer;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration;
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration;
import ru.h1karo.sharecontrol.paper.config.runtime.UpdateScheduleException;
import ru.h1karo.sharecontrol.updates.release.Artifact;
import ru.h1karo.sharecontrol.updates.release.PlatformVersion;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdateMessages;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand;

final class UpdateScenarios {
    private final Path root = Path.of("/work/messages/overlap-fixture");
    private final MessageFixture probe;

    UpdateScenarios(MessageFixture probe) {
        this.probe = probe;
    }

    void run() throws Exception {
        new CachedUpdateNotices(probe).run(input(), availableUpdate());
        var config = overlapConfiguration();
        var messages = new MessageService(config);
        new ScheduleRecovery(probe).run(messages);
        controlledOverlap(config, messages);
    }

    private SelectionInput input() {
        return new SelectionInput(new PlatformVersion("paper", System.getenv("PAPER_BUILD")),
            "26.3", 25, "stable", "2.9.9");
    }

    private SelectionResult.Update availableUpdate() {
        return new SelectionResult.Update("3.0.0",
            new Artifact("ShareControl-Paper26.3.jar", "0".repeat(64), 25, List.of()));
    }

    private void controlledOverlap(PaperConfiguration config, MessageService messages) throws Exception {
        var input = input();
        var requests = new AtomicInteger();
        var environmentReads = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var platform = new ControlledUpdatePlatform(config);
        var outcome = new AtomicReference<SelectionResult>(availableUpdate());
        var service = new UpdateCheckService(
            probe.plugin.getLogger(), Executors.newSingleThreadExecutor(), platform::enqueueDelivery,
            ignored -> awaitOutcome(requests, entered, release, outcome));
        var environment = (ru.h1karo.sharecontrol.updates.UpdateEnvironment) () -> {
            environmentReads.incrementAndGet();
            return input;
        };
        var lifecycle = new UpdatesLifecycle(environment, service, platform, messages, probe.plugin.getLogger());
        var command = new UpdateCheckCommand(environment, service, new CommandAuthorizer());
        var replies = new UpdateCommandReplies(probe, command, messages);
        try {
            replies.checkDenial(environmentReads, requests);
            replies.grantPermission();
            lifecycle.start();
            probe.need(entered.await(5, TimeUnit.SECONDS), "startup request entered");
            probe.need(platform.hasTimer(), "one refresh timer registered");
            platform.refresh();
            replies.joinPendingRequest(requests);
            reloadDuringLookup(config, platform, messages, environmentReads);
            probe.need(platform.hasTimer() && environmentReads.get() == 4 && requests.get() == 1,
                "retained timer shares pending check through refusal and reloads");
            release.countDown();
            deliverOverlap(platform);
            replies.checkReloadedReply(requests.get());
            replies.checkOutcomes(platform, outcome, requests);
        } finally {
            release.countDown();
            lifecycle.stop();
        }

        if (platform.hasRegistrations()) {
            throw new AssertionError("Update registration survived shutdown");
        }
    }

    private void deliverOverlap(ControlledUpdatePlatform platform) throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            Runnable delivery = platform.poll();
            probe.need(delivery != null, "overlap delivery " + i);
            delivery.run();
        }
    }

    private PaperConfiguration overlapConfiguration() throws Exception {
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
        Files.writeString(root.resolve("config.yml"), """
            config-version: 1
            defaults: {}
            worlds: {}
            updates: {interval-minutes: 1, notify-on-join: true}
            """);
        var config = new PaperConfiguration(root, probe.plugin.getLogger(), new MessageCatalogStore(Set.of(domain)));
        config.initialize(() -> Unit.INSTANCE);
        return config;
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

    private void reloadDuringLookup(
        PaperConfiguration config, ControlledUpdatePlatform platform, MessageService messages,
        AtomicInteger environmentReads
    ) throws Exception {
        var reload = new ReloadConfiguration(config, Set.of());
        var timer = platform.timerCallback();
        var yaml = root.resolve("config.yml");
        var original = Files.readString(yaml);
        var refusal = new UpdateScheduleException(new IllegalStateException("no registration"));
        platform.nextRegistrationFailure = refusal;
        Files.writeString(yaml, original.replace("minutes: 1", "minutes: 5"));
        try {
            reload.reload();
            throw new AssertionError("Expected schedule refusal");
        } catch (ReloadConfiguration.RejectedException failure) {
            probe.need(failure.getCause() == refusal && config.getCurrent().getUpdates().getIntervalMinutes() == 1,
                "schedule refusal retains published interval");
        }
        int before = environmentReads.get();
        timer.run();
        probe.need(environmentReads.get() == before + 1, "saved timer still refreshes after refusal");

        Files.writeString(yaml, original);
        var locale = Locale.forLanguageTag("es");
        var example = new Message("updates", "update-available", Map.of("version", "3", "file", "test.jar"),
            Message.Cause.COMMAND_REPLY, Message.Channel.CHAT);
        probe.need(messages.resolve(example, locale).plainText().equals("Actualización 3: test.jar"),
            "old translation visible during pending request");
        var catalog = root.resolve("locales/es.properties");
        Files.writeString(catalog, Files.readString(catalog).replace("Actualización", "Nueva"));
        reload.reload();
        probe.need(messages.resolve(example, locale).plainText().equals("Nueva 3: test.jar"),
            "translation-only reload publishes new wording");
        Files.writeString(yaml, original.replace("notify-on-join: true", "notify-on-join: false"));
        reload.reload();
        probe.need(!config.getCurrent().getUpdates().getNotifyOnJoin(), "notice-only reload applied");
    }
}
