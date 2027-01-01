// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.UpdateSettings;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;

final class ScheduleRecovery {
    private final MessageFixture probe;

    ScheduleRecovery(MessageFixture probe) {
        this.probe = probe;
    }

    void run(MessageService messages) {
        var platform = new ControlledUpdatePlatform(new UpdateSettings(true, 1, true));
        var logger = java.util.logging.Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var reads = new AtomicInteger();
        var service = new UpdateCheckService(logger, Executors.newSingleThreadExecutor(),
            platform::enqueueDelivery, ignored -> { throw new AssertionError("Unexpected lookup"); });
        var lifecycle = new UpdatesLifecycle(() -> {
            reads.incrementAndGet();
            return null;
        }, service, platform, messages, logger);
        Runnable last;
        try {
            lifecycle.start();
            var old = platform.timerCallback();
            var candidate = new UpdateSettings(true, 5, true);
            failRetirement(platform, candidate, reads);
            retryWithFailingLogger(platform, candidate, logger);

            var retired = platform.timerCallback();
            platform.apply(new UpdateSettings(true, 10, true));
            last = platform.timerCallback();
            old.run();
            retired.run();
            probe.need(reads.get() == 3, "obsolete callbacks cannot refresh after retry");
            last.run();
            probe.need(reads.get() == 4, "replacement refreshes once");
        } finally {
            lifecycle.stop();
        }

        last.run();
        probe.need(reads.get() == 4 && !platform.hasRegistrations(), "shutdown disarms all timers");
    }

    private void failRetirement(ControlledUpdatePlatform platform, UpdateSettings candidate, AtomicInteger reads) {
        var retirement = new IllegalStateException("retirement failed");
        platform.nextCloseFailure = retirement;
        try {
            platform.apply(candidate);
            throw new AssertionError("Expected retirement failure");
        } catch (IllegalStateException failure) {
            probe.need(failure == retirement && reads.get() == 1, "inactive callbacks during retirement");
        }
    }

    private void retryWithFailingLogger(
        ControlledUpdatePlatform platform, UpdateSettings candidate, java.util.logging.Logger logger
    ) {
        var logging = new IllegalStateException("logging failed");
        logger.setFilter(record -> { throw logging; });
        try {
            platform.apply(candidate);
            throw new AssertionError("Expected logging failure");
        } catch (IllegalStateException failure) {
            probe.need(failure == logging && platform.hasTimer(), "adopted timer survives failed warning");
        } finally {
            logger.setFilter(null);
        }
    }
}
