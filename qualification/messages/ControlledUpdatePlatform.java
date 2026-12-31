// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.updates.UpdatePlatform;
import ru.h1karo.sharecontrol.updates.UpdateSettings;

final class ControlledUpdatePlatform implements UpdatePlatform {
    private final UpdateSettings initial;
    private final LinkedBlockingQueue<Runnable> deliveries = new LinkedBlockingQueue<>();
    private Function1<? super UpdateSettings, ? extends Runnable> settings;
    private Function1<? super Function1<? super String, Boolean>, Message> notice;
    private Function0<Unit> timer;

    ControlledUpdatePlatform(UpdateSettings initial) {
        this.initial = initial;
    }

    @Override public java.util.concurrent.Executor getDelivery() {
        return deliveries::add;
    }

    @Override public AutoCloseable observeSettings(Function1<? super UpdateSettings, ? extends Runnable> prepare) {
        settings = prepare;
        apply(initial);
        return () -> {
            if (settings == prepare) {
                settings = null;
            }
        };
    }

    @Override public AutoCloseable onJoin(Function1<? super Function1<? super String, Boolean>, Message> callback) {
        notice = callback;
        return () -> {
            if (notice == callback) {
                notice = null;
            }
        };
    }

    @Override public AutoCloseable repeat(int minutes, Function0<Unit> refresh) {
        if (!initial.getBackgroundChecks() || timer != null || minutes != initial.getIntervalMinutes()) {
            throw new IllegalStateException("Unexpected refresh schedule " + minutes);
        }

        timer = refresh;
        return () -> {
            if (timer == refresh) {
                timer = null;
            }
        };
    }

    void apply(UpdateSettings value) {
        settings.invoke(value).run();
    }

    Message join(Function1<String, Boolean> permission) {
        return notice.invoke(permission);
    }

    boolean hasRegistrations() {
        return notice != null || settings != null || timer != null;
    }

    boolean hasTimer() {
        return timer != null;
    }

    void refresh() {
        timer.invoke();
    }

    Runnable poll() throws InterruptedException {
        return deliveries.poll(5, TimeUnit.SECONDS);
    }
}
