// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
    private boolean permitted;

    UpdateCommandReplies(MessageFixture probe, UpdateCheckCommand command, MessageService messages) {
        this.probe = probe;
        this.command = command;
        this.messages = messages;
    }

    @Override public boolean checkPermissionAndReportFailure(String permission) {
        return permitted && permission.equals("sharecontrol.command.update-check");
    }

    @Override public void reply(Message message) {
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
        probe.need(replies.size() == 1 && replies.getFirst().getKey().equals("update-available") &&
            replies.getFirst().getArguments().equals(Map.of("version", "3.0.0", "file", "ShareControl-Paper26.3.jar")) &&
            requests == 1, "overlap returns one compatible manual reply");
        probe.need(rendered.equals(List.of("Nueva 3.0.0: ShareControl-Paper26.3.jar")),
            "pending manual reply uses reloaded translation");
    }

    void checkOutcomes(
        ControlledUpdatePlatform platform, AtomicReference<SelectionResult> outcome, AtomicInteger requests
    ) throws InterruptedException {
        var cases = List.of(
            new Outcome(new SelectionResult.Current("2.9.9", "2.9.8"), "current", "Actual 2.9.9", 1),
            new Outcome(SelectionResult.NoCompatibleBuild.INSTANCE, "no-compatible-build", "Sin compilación", 1),
            // A failed lookup queues its warning before the command reply.
            new Outcome(new SelectionResult.Unavailable(SelectionResult.Unavailable.Category.TRANSPORT,
                new java.net.http.HttpTimeoutException("fixture timeout")), "source-unavailable", "Sin conexión", 2));
        for (int i = 0; i < cases.size(); i++) {
            var expected = cases.get(i);
            replies.clear();
            rendered.clear();
            outcome.set(expected.result());
            command.execute(this, List.of("check"));
            for (int j = 0; j < expected.deliveries(); j++) {
                Runnable delivery = platform.poll();
                probe.need(delivery != null, "outcome delivery " + i + "/" + j);
                delivery.run();
            }

            probe.need(replies.size() == 1 && replies.getFirst().getKey().equals(expected.key()) &&
                requests.get() == i + 2, "one request and reply for " + expected.key());
            probe.need(messages.resolve(replies.getFirst(), Locale.forLanguageTag("es")).plainText()
                .equals(expected.text()), "localized outcome " + expected.key());
        }
    }

    private record Outcome(SelectionResult result, String key, String text, int deliveries) {}
}
