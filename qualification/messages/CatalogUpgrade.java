// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Set;
import ru.h1karo.sharecontrol.messages.maintenance.LocaleApprovalScope;
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance;
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult;
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleMaintenanceReportsKt;
import ru.h1karo.sharecontrol.messages.ReferenceTemplate;

final class CatalogUpgrade {
    private final MessageFixture probe;

    CatalogUpgrade(MessageFixture probe) {
        this.probe = probe;
    }

    private static boolean line(LocaleResult result, String type, String key) {
        return LocaleMaintenanceReportsKt.reportLines(result).stream().anyMatch(item -> item.getKey().equals(type) &&
            key.equals(item.getArguments().get("key")));
    }

    private static boolean approval(LocaleResult result, String count, String diagnostics, String awaiting) {
        return LocaleMaintenanceReportsKt.reportLines(result).stream().anyMatch(item -> item.getKey().equals("approved") &&
            count.equals(item.getArguments().get("count")) &&
            diagnostics.equals(item.getArguments().get("diagnostics")) &&
            awaiting.equals(item.getArguments().get("awaiting")));
    }

    void run() throws Exception {
        Path root = Path.of("/work/messages/reference-fixture");
        Files.createDirectories(root.resolve("locales"));
        Path es = root.resolve("locales/es.properties");
        Path mx = root.resolve("locales/es-MX.properties");
        String pack = """
            base.help=Ayuda
            base.version=Versión {version}
            updates.usage=Usage
            """;
        Files.writeString(es, pack);
        Files.writeString(mx, pack);
        var old = new HashMap<String, ReferenceTemplate>();
        old.put("base.help", new ReferenceTemplate("Help", Set.of()));
        old.put("base.version", new ReferenceTemplate("Version {version}", Set.of("version")));
        old.put("updates.usage", new ReferenceTemplate("Usage", Set.of()));
        new LocaleMaintenance(root, old, probe.plugin.getLogger()).recordStartedReference();
        var next = new HashMap<>(old);
        next.put("base.help", new ReferenceTemplate("Help changed", Set.of()));
        next.put("base.version", new ReferenceTemplate("Version {version} {build}", Set.of("version", "build")));
        next.put("updates.usage", new ReferenceTemplate("New usage", Set.of()));
        next.put("updates.extra", new ReferenceTemplate("New entry", Set.of()));
        var maintenance = new LocaleMaintenance(root, next, probe.plugin.getLogger());
        maintenance.recordStartedReference();
        String initial = probe.fingerprint(es, "before upgrade check");
        var check = maintenance.check("es");
        probe.need(probe.fingerprint(es, "after upgrade check").equals(initial), "check preserves translation");
        probe.need(line(check, "review", "base.help") && line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version") && line(check, "new-missing", "updates.extra"),
            "Spanish upgrade reports reviews, mismatch and missing key");
        maintenance.sync("es");
        String withStub = probe.fingerprint(es, "after upgrade sync");
        probe.need(!initial.equals(withStub), "sync added stub");
        probe.need(line(maintenance.check("es"), "awaiting", "updates.extra"), "sync stub awaits translation");
        probe.need(approval(maintenance.approve("es", new LocaleApprovalScope.Domain("updates")), "1", "0", "1"),
            "domain approval retains awaiting translation");
        check = maintenance.check("es");
        probe.need(line(check, "review", "base.help") && !line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version"), "domain scope preserves other review and mismatch");
        probe.need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "1", "1", "1"),
            "bulk approval retains mismatch and stub");
        probe.need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "0", "1", "1"),
            "repeat bulk approval is idempotent");
        probe.need(line(maintenance.check("es-MX"), "review", "updates.usage"), "other locale remains unapproved");
        probe.need(probe.fingerprint(es, "after domain and bulk approvals").equals(withStub), "approval preserves translation");
        String translated = Files.readString(es).replace("base.version=Versión {version}",
            "base.version=Versión {version} {build}").replace("updates.extra=New entry", "updates.extra=Entrada nueva");
        Files.writeString(es, translated);
        String edited = probe.fingerprint(es, "operator corrected placeholders");
        probe.need(!line(maintenance.check("es"), "awaiting", "updates.extra"), "translated stub clears awaiting");
        probe.need(approval(maintenance.approve("es", new LocaleApprovalScope.Key("base.version")), "1", "0", "0"),
            "corrected parameter entry can be approved");
        probe.need(probe.fingerprint(es, "after key approval").equals(edited), "key approval preserves translation");
        var later = new HashMap<>(next);
        later.put("base.help", new ReferenceTemplate("Help changed again", Set.of()));
        var reopened = new LocaleMaintenance(root, later, probe.plugin.getLogger());
        reopened.recordStartedReference();
        probe.need(line(reopened.check("es"), "review", "base.help"), "later English wording reopens review");
    }
}
