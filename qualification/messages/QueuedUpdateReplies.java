// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.concurrent.atomic.AtomicInteger;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.updates.UpdateCheckService;
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;

final class QueuedUpdateReplies {
    static void check(
        MessageFixture probe,
        ControlledUpdatePlatform platform,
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
