// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration;
import ru.h1karo.sharecontrol.updates.PreparedUpdateChange;
import ru.h1karo.sharecontrol.updates.UpdatePlatform;
import ru.h1karo.sharecontrol.updates.UpdateSettings;

final class ControlledUpdatePlatform implements UpdatePlatform {
    private final UpdateSettings initial;
    private final PaperConfiguration configuration;
    private UpdateSettings preparing;
    private final LinkedBlockingQueue<Runnable> deliveries = new LinkedBlockingQueue<>();
    private Function1<? super UpdateSettings, ? extends PreparedUpdateChange> settings;
    private Function1<? super Function1<? super String, Boolean>, Message> notice;
    private final List<Function0<Unit>> timers = new ArrayList<>();
    RuntimeException nextCloseFailure;
    RuntimeException nextRegistrationFailure;

    ControlledUpdatePlatform(UpdateSettings initial) {
        this.initial = initial;
        this.configuration = null;
    }

    ControlledUpdatePlatform(PaperConfiguration configuration) {
        this.initial = null;
        this.configuration = configuration;
    }

    @Override public void enqueueDelivery(Runnable task) {
        deliveries.add(task);
    }

    @Override public AutoCloseable observeSettings(Function1<? super UpdateSettings, ? extends PreparedUpdateChange> prepare) {
        AutoCloseable subscription;
        if (configuration == null) {
            try (var change = prepareChange(prepare, initial)) {
                change.activate();
            }
            subscription = () -> {};
        } else {
            subscription = configuration.onUpdates(value -> prepareChange(prepare, value));
        }
        settings = prepare;
        return () -> {
            if (settings == prepare) {
                settings = null;
                subscription.close();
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
        if (preparing == null || !preparing.getBackgroundChecks() || minutes != preparing.getIntervalMinutes()) {
            throw new IllegalStateException("Unexpected refresh schedule " + minutes);
        }

        refresh.invoke();
        if (nextRegistrationFailure != null) {
            var failure = nextRegistrationFailure;
            nextRegistrationFailure = null;
            throw failure;
        }

        timers.add(refresh);
        return () -> {
            timers.remove(refresh);
            refresh.invoke();
            if (nextCloseFailure != null) {
                var failure = nextCloseFailure;
                nextCloseFailure = null;
                throw failure;
            }
        };
    }

    void apply(UpdateSettings value) {
        try (var change = prepareChange(settings, value)) {
            change.activate();
        }
    }

    private PreparedUpdateChange prepareChange(
        Function1<? super UpdateSettings, ? extends PreparedUpdateChange> prepare, UpdateSettings value
    ) {
        preparing = value;
        try {
            return prepare.invoke(value);
        } finally {
            preparing = null;
        }
    }

    Message join(Function1<String, Boolean> permission) {
        return notice.invoke(permission);
    }

    boolean hasRegistrations() {
        return notice != null || settings != null || !timers.isEmpty();
    }

    boolean hasTimer() {
        return timers.size() == 1;
    }

    void refresh() {
        timerCallback().run();
    }

    Runnable timerCallback() {
        if (!hasTimer()) throw new IllegalStateException("Expected one timer");
        var timer = timers.getFirst();
        return () -> timer.invoke();
    }

    void deliverAll(ExecutorService worker) throws Exception {
        // The single lookup worker queues the warning and completes the request before this task.
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);

        // A delivery can enqueue another delivery on the server thread.
        long start = System.nanoTime();
        for (Runnable task = deliveries.poll(); task != null; task = deliveries.poll()) {
            if (System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(5)) {
                throw new TimeoutException("Update deliveries still pending after 5 seconds");
            }
            task.run();
        }
    }

    Runnable poll() throws InterruptedException {
        return deliveries.poll(5, TimeUnit.SECONDS);
    }
}
