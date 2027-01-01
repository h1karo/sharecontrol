// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import ru.h1karo.sharecontrol.command.CommandContext;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand;

final class UpdateCommandReplies implements CommandContext {
    private final MessageFixture probe;
    private final UpdateCheckCommand command;
    private final MessageService messages;
    private final List<Message> replies = new ArrayList<>();
    private final List<String> rendered = new ArrayList<>();
    private final UpdateLog log;
    private int logsAtReply;
    private boolean permitted;

    UpdateCommandReplies(MessageFixture probe, UpdateCheckCommand command, MessageService messages, UpdateLog log) {
        this.probe = probe;
        this.command = command;
        this.messages = messages;
        this.log = log;
    }

    @Override public boolean checkPermissionAndReportFailure(String permission) {
        return permitted && permission.equals("sharecontrol.command.update-check");
    }

    @Override public void reply(Message message) {
        logsAtReply = log.entries.size();
        replies.add(message);
        rendered.add(messages.resolve(message, Locale.forLanguageTag("es")).plainText());
    }

    void checkDenial(AtomicInteger environmentReads, AtomicInteger requests) {
        probe.need(command.execute(this, List.of("check")), "denied update command handled");
        probe.need(replies.size() == 1 && replies.getFirst().getCause() == Message.Cause.PERMISSION_DENIAL &&
            replies.getFirst().getArguments().equals(Map.of("permission", "sharecontrol.command.update-check")) &&
            environmentReads.get() == 0 && requests.get() == 0, "denied update command reads no environment");
        probe.need(messages.resolve(replies.getFirst(), Locale.forLanguageTag("es")).plainText()
            .equals("[ShareControl] Permiso sharecontrol.command.update-check"), "localized denial and argument");
        replies.clear();
        rendered.clear();
    }

    void grantPermission() {
        permitted = true;
    }

    void joinPendingRequest(AtomicInteger requests) {
        probe.need(command.execute(this, List.of("check")), "manual overlaps scheduled refresh");
        probe.need(requests.get() == 1 && replies.isEmpty(), "overlap shares one pending request");
    }

    void checkReloadedReply(int requests) {
        var update = new Entry(Level.INFO, "ShareControl update 3.0.0 is available: ShareControl-Paper26.3.jar.", null);
        probe.need(log.entries.equals(List.of(update, update, update)), "startup and both timer checks log the update");
        probe.need(replies.size() == 1 && replies.getFirst().getKey().equals("update-available") &&
            replies.getFirst().getCause() == Message.Cause.COMMAND_REPLY &&
            replies.getFirst().getArguments().equals(Map.of("version", "3.0.0", "file", "ShareControl-Paper26.3.jar")) &&
            requests == 1, "overlap returns one compatible manual reply");
        probe.need(rendered.equals(List.of("Nueva 3.0.0: ShareControl-Paper26.3.jar")),
            "pending manual reply uses reloaded translation");
    }

    void checkOutcomes(
        ControlledUpdatePlatform platform, ExecutorService worker,
        AtomicReference<SelectionResult> outcome, AtomicInteger requests
    ) throws Exception {
        var cases = List.of(
            new Outcome(new SelectionResult.Current("2.9.9", "2.9.8"), "current", "Actual 2.9.9"),
            new Outcome(SelectionResult.NoCompatibleBuild.INSTANCE, "no-compatible-build", "Sin compilación"),
            new Outcome(new SelectionResult.Unavailable(SelectionResult.Unavailable.Category.TRANSPORT,
                new java.net.http.HttpTimeoutException("fixture timeout")), "source-unavailable", "Sin conexión"));
        for (int i = 0; i < cases.size(); i++) {
            var expected = cases.get(i);
            replies.clear();
            rendered.clear();
            log.entries.clear();
            outcome.set(expected.result());
            command.execute(this, List.of("check"));
            platform.deliverAll(worker);
            int count = requests.get();
            probe.need(replies.size() == 1 && replies.getFirst().getKey().equals(expected.key()) &&
                replies.getFirst().getCause() == Message.Cause.COMMAND_REPLY && count == i + 2,
                "one request and reply for " + expected.key() + " (requests=" + count + ", replies=" + replies.size() + ")");
            checkDiagnostics(expected);
            probe.need(rendered.equals(List.of(expected.text())), "localized outcome " + expected.key());
        }
    }

    private void checkDiagnostics(Outcome expected) {
        if (expected.result() instanceof SelectionResult.Unavailable failure) {
            var warning = new Entry(Level.WARNING, "ShareControl update check failed: TRANSPORT", failure.getCause());
            probe.need(log.entries.equals(List.of(warning)) && logsAtReply == 1,
                "one transport warning with original cause before unavailable reply");
        } else {
            probe.need(log.entries.isEmpty(), "no diagnostics for " + expected.key());
        }
    }

    private record Outcome(SelectionResult result, String key, String text) {}
    private record Entry(Level level, String message, Throwable cause) {}

    static final class UpdateLog extends Logger {
        private final Logger target;
        private final List<Entry> entries = new ArrayList<>();

        UpdateLog(Logger target) {
            super(target.getName(), null);
            this.target = target;
        }

        @Override public void log(LogRecord record) {
            entries.add(new Entry(record.getLevel(), record.getMessage(), record.getThrown()));
            target.log(record);
        }
    }
}
