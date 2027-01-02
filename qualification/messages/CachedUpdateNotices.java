// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdateSettings;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;

final class CachedUpdateNotices {
    private final MessageFixture probe;
    private final ControlledUpdatePlatform platform = new ControlledUpdatePlatform(new UpdateSettings(false, 1, true));
    private final AtomicInteger environmentReads = new AtomicInteger();
    private final AtomicInteger requests = new AtomicInteger();
    private final Function1<String, Boolean> allow = node -> node.equals("sharecontrol.notify.update");
    private final Function1<String, Boolean> deny = node -> false;

    CachedUpdateNotices(MessageFixture probe) {
        this.probe = probe;
    }

    void run(SelectionInput input, SelectionResult.Update result) throws Exception {
        probe.joinNotices.run(input, result);
        var messages = noticeMessages();
        var environment = new AtomicReference<>(input);
        var service = new UpdateCheckService(
            probe.plugin.getLogger(), Executors.newSingleThreadExecutor(), platform::enqueueDelivery,
            ignored -> { requests.incrementAndGet(); return result; });
        var lifecycle = new UpdatesLifecycle(() -> {
            environmentReads.incrementAndGet();
            return environment.get();
        }, service, platform, messages, probe.plugin.getLogger());
        try {
            lifecycle.start();
            checkEmptyCache();
            var notice = cacheAndJoin(service, input);
            checkRegistrationRefusal(service, input, result);
            new PaperDelivery(probe).run(notice);
            checkCachedAccess(environment, input);
            checkDeferredReplies(service, input, lifecycle);
        } finally {
            lifecycle.stop();
        }
    }

    private MessageService noticeMessages() throws Exception {
        Path root = Path.of("/work/messages/deferred-fixture");
        Files.createDirectories(root.resolve("locales"));
        Files.writeString(root.resolve("locales/es.properties"), "base.version=Versión {version}\n");
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var snapshot = new MessageCatalogStore(Set.of(domain)).loadInstalled(root,
            new LocaleSettings(Locale.ENGLISH, Locale.ENGLISH, LocaleSettings.Mode.AUTO));
        return new MessageService(() -> snapshot);
    }

    private void checkEmptyCache() {
        probe.need(platform.join(allow) == null && environmentReads.get() == 1 && requests.get() == 0,
            "empty cache join makes no request");
        environmentReads.set(0);
        probe.need(platform.join(deny) == null && environmentReads.get() == 0 && requests.get() == 0,
            "denied join reads no environment and makes no request");
    }

    private Message cacheAndJoin(UpdateCheckService service, SelectionInput input) throws Exception {
        service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS);
        var notice = platform.join(allow);
        probe.need(notice != null && notice.getCause() == Message.Cause.STANDALONE_NOTICE &&
            notice.getKey().equals("update-available") && requests.get() == 1,
            "authorized cached join sends one notice without a request");
        return notice;
    }

    private void checkRegistrationRefusal(UpdateCheckService service, SelectionInput input, SelectionResult.Update result) {
        var refusal = new IllegalStateException("no registration");
        platform.nextRegistrationFailure = refusal;
        try {
            platform.apply(new UpdateSettings(true, 5, true));
            throw new AssertionError("Expected schedule refusal");
        } catch (IllegalStateException failure) {
            probe.need(failure == refusal && service.findCachedResult(input) == result && requests.get() == 1,
                "refusal retains completed cache without a request");
        }
    }

    private void checkCachedAccess(AtomicReference<SelectionInput> environment, SelectionInput input) {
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
    }

    private void checkDeferredReplies(
        UpdateCheckService service,
        SelectionInput input,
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
}
