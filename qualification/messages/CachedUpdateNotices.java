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
import ru.h1karo.sharecontrol.messages.LocaleSettings;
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
    private final AtomicInteger requests = new AtomicInteger();

    CachedUpdateNotices(MessageFixture probe) {
        this.probe = probe;
    }

    void run(SelectionInput input, SelectionResult.Update result) throws Exception {
        var messages = noticeMessages();
        var eligibility = new NoticeEligibility(probe, platform, requests::get, input);
        var service = new UpdateCheckService(
            probe.plugin.getLogger(), Executors.newSingleThreadExecutor(), platform::enqueueDelivery,
            ignored -> { requests.incrementAndGet(); return result; });
        var lifecycle = new UpdatesLifecycle(eligibility::readEnvironment, service, platform, messages, probe.plugin.getLogger());
        try {
            lifecycle.start();
            eligibility.checkEmptyCache();
            service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS);
            var notice = eligibility.checkAuthorizedJoin();
            checkRegistrationRefusal(service, input, result);
            new PaperDelivery(probe).run(notice);
            eligibility.checkCachedAccess();
            QueuedUpdateReplies.check(probe, platform, service, input, lifecycle);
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
}
