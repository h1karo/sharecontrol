// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.updates.UpdateSettings;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;

final class NoticeEligibility {
    private final MessageFixture probe;
    private final ControlledUpdatePlatform platform;
    private final IntSupplier requests;
    private final AtomicReference<SelectionInput> environment;
    private final AtomicInteger environmentReads = new AtomicInteger();
    private final Function1<String, Boolean> allow = node -> node.equals("sharecontrol.notify.update");
    private final Function1<String, Boolean> deny = node -> false;

    NoticeEligibility(MessageFixture probe, ControlledUpdatePlatform platform, IntSupplier requests, SelectionInput input) {
        this.probe = probe;
        this.platform = platform;
        this.requests = requests;
        this.environment = new AtomicReference<>(input);
    }

    SelectionInput readEnvironment() {
        environmentReads.incrementAndGet();
        return environment.get();
    }

    void checkEmptyCache() {
        probe.need(platform.join(allow) == null && environmentReads.get() == 1 && requests.getAsInt() == 0,
            "empty cache join makes no request");
        environmentReads.set(0);
        probe.need(platform.join(deny) == null && environmentReads.get() == 0 && requests.getAsInt() == 0,
            "denied join reads no environment and makes no request");
    }

    Message checkAuthorizedJoin() {
        var notice = platform.join(allow);
        probe.need(notice != null && notice.getCause() == Message.Cause.STANDALONE_NOTICE &&
            notice.getKey().equals("update-available") && requests.getAsInt() == 1,
            "authorized cached join sends one notice without a request");
        return notice;
    }

    void checkCachedAccess() {
        probe.need(environmentReads.get() == 1, "authorized notice reads cache input once");
        environmentReads.set(0);
        probe.need(platform.join(deny) == null && environmentReads.get() == 0 && requests.getAsInt() == 1,
            "denied cached join skips cache input and stays silent");
        platform.apply(new UpdateSettings(false, 1, false));
        environmentReads.set(0);
        probe.need(platform.join(allow) == null && environmentReads.get() == 0,
            "disabled notice skips environment");
        platform.apply(new UpdateSettings(false, 1, true));
        var input = environment.get();
        environment.set(new SelectionInput(input.getPlatform(), input.getMinecraftVersion(), 25,
            "stable", "2.9.8"));
        probe.need(platform.join(allow) == null && requests.getAsInt() == 1, "different input has no cached notice");
        environment.set(input);
    }
}
