// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.messages.LocaleMode;
import ru.h1karo.sharecontrol.messages.LocaleApprovalScope;
import ru.h1karo.sharecontrol.messages.LocaleMaintenance;
import ru.h1karo.sharecontrol.messages.LocaleReportLine;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageCause;
import ru.h1karo.sharecontrol.messages.MessageChannel;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.messages.ReferenceTemplate;
import ru.h1karo.sharecontrol.paper.PaperBuildCompatibility;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.updates.GitHubReleaseClient;
import ru.h1karo.sharecontrol.updates.PlatformVersion;
import ru.h1karo.sharecontrol.updates.SelectionInput;
import ru.h1karo.sharecontrol.updates.SelectionResult;

/** Exercises a disposable server using only Bukkit events and the shipped feature contracts. */
public final class MessagesProbe extends JavaPlugin {
    private Path data;
    private Plugin target;
    private int step;
    private boolean failed;
    private static final Path RELOAD_MARKER = Path.of("/work/messages/reload.requested");

    @Override public void onEnable() {
        target = Bukkit.getPluginManager().getPlugin("ShareControl");
        data = target.getDataFolder().toPath();
        if ("1".equals(System.getenv("MESSAGES_RESTART"))) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                try {
                    need(target.isEnabled(), "candidate enabled after restart");
                    need(Files.size(data.resolve("locales/ru.properties")) == 0, "empty Russian catalog preserved");
                    need(Files.readString(data.resolve("locales/en.properties")).contains("Disk English {version}"),
                        "edited English catalog preserved");
                    need(schedules() == 1 && joins() == 1, "restart one schedule and listener");
                    deniedJoin();
                    command("sc version");
                    getLogger().info("PASS messages restart complete");
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    getLogger().severe("FAIL messages restart");
                } finally {
                    Bukkit.shutdown();
                }
            }, 40L);
            return;
        }
        if (Files.exists(RELOAD_MARKER)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                try {
                    afterReload();
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    getLogger().severe("FAIL messages reload");
                } finally {
                    Bukkit.shutdown();
                }
            }, 40L);
            return;
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (failed) return;
            try {
                switch (step++) {
                    case 0 -> initial();
                    case 1 -> configure();
                    case 2 -> disabledSchedule();
                    case 3 -> enabledSchedule();
                    case 4 -> invalidReload();
                    case 5 -> reloadServer();
                    default -> { }
                }
            } catch (Throwable failure) {
                failed = true;
                failure.printStackTrace();
                getLogger().severe("FAIL messages qualification step " + step);
                Bukkit.shutdown();
            }
        }, 20L, 40L);
    }

    private void need(boolean condition, String name) {
        if (!condition) throw new IllegalStateException(name);
        getLogger().info("PASS messages " + name);
    }

    private void command(String command) {
        getLogger().info("BEGIN messages command " + command);
        need(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command), "dispatch " + command);
    }

    private long schedules() {
        return Bukkit.getScheduler().getPendingTasks().stream()
            .filter(task -> task.getOwner().getName().equals("ShareControl") && !task.isCancelled()).count();
    }

    private long joins() {
        return java.util.Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(listener -> listener.getPlugin().getName().equals("ShareControl"))
            .filter(listener -> listener.getListener().getClass().getName().contains("PaperUpdatePlatform"))
            .count();
    }

    private long allListeners() {
        return HandlerList.getHandlerLists().stream()
            .flatMap(list -> java.util.Arrays.stream(list.getRegisteredListeners()))
            .filter(listener -> listener.getPlugin().getName().equals("ShareControl")).count();
    }

    private void deniedJoin() throws Exception {
        var permissionReads = new AtomicInteger();
        var messages = new AtomicInteger();
        var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> {
                    if (args != null && args.length == 1 && "sharecontrol.notify.update".equals(args[0])) {
                        permissionReads.incrementAndGet();
                    }
                    yield false;
                }
                case "sendMessage", "sendActionBar" -> { messages.incrementAndGet(); yield null; }
                case "toString", "getName" -> "QualificationPlayer";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var event = new PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null);
        for (var listener : PlayerJoinEvent.getHandlerList().getRegisteredListeners()) {
            if (listener.getPlugin() == target &&
                listener.getListener().getClass().getName().contains("PaperUpdatePlatform")) {
                listener.callEvent(event);
            }
        }
        need(permissionReads.get() == 1 && messages.get() == 0, "one denied update join response");
    }

    private void initial() throws Exception {
        need(target.isEnabled(), "candidate enabled");
        need(target.getPluginMeta().getVersion().equals("3.0.0"), "candidate version 3.0.0");
        String config = Files.readString(data.resolve("config.yml"));
        need(config.contains("config-version: 1"), "generated config version 1");
        Path locales = data.resolve("locales");
        try (var files = Files.list(locales)) {
            need(files.map(p -> p.getFileName().toString()).sorted().toList()
                .equals(List.of("en.properties", "ru.properties")), "generated locales");
        }
        for (String tag : List.of("en", "ru")) {
            String catalog = Files.readString(locales.resolve(tag + ".properties"));
            need(catalog.contains("base.usage=") && catalog.contains("updates.usage="), tag + " domain keys");
        }
        need(schedules() == 1 && joins() == 1, "initial one schedule and update listener");
        deniedJoin();
        command("sc version");
        command("sc update check");
        offlineClient();
        referenceUpgrade();
    }

    private void offlineClient() throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(Path.of(System.getenv("CANDIDATE")))));
        String manifest = """
            {"schemaVersion":1,"version":"3.0.0","channel":"stable","artifacts":[{
              "file":"ShareControl-Paper26.3.jar","sha256":"%s","minimumJava":25,
              "testedEnvironments":[{"minecraftVersion":"26.3","platform":{"type":"paper","version":"%s"},
              "javaRuntime":"%s"}]}]}
            """;
        String listing = """
            [{"id":1,"tag_name":"v3.0.0","draft":false,"prerelease":false,
              "body":"<!-- sharecontrol-release-schema: 1 -->","assets":[
              {"id":2,"name":"sharecontrol-release.json","state":"uploaded","size":1},
              {"id":3,"name":"ShareControl-Paper26.3.jar","state":"uploaded","size":1}]}]
            """;
        var input = new SelectionInput(new PlatformVersion("paper", "273"), "26.3", 25, "stable", "2.9.9");
        for (String build : List.of("273", "274", "invalid")) {
            String body = manifest.formatted(hash, build, Runtime.version().toString());
            var requests = new AtomicInteger();
            var client = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE), uri -> {
                requests.incrementAndGet();
                return uri.getPath().contains("/assets/") ? body : listing;
            });
            SelectionResult result = client.check(input);
            need(requests.get() == 2, "offline listing and manifest " + build);
            if (build.equals("273")) {
                need(result instanceof SelectionResult.Update update &&
                    update.getVersion().equals("3.0.0") && update.getArtifact().getSha256().equals(hash),
                    "offline candidate selected with matching digest");
            } else if (build.equals("274")) {
                need(result == SelectionResult.NoCompatibleBuild.INSTANCE, "future build rejected");
            } else {
                need(result instanceof SelectionResult.Unavailable, "malformed build rejected");
            }
        }
    }

    private void writeConfig(String mode, boolean background, int interval) throws Exception {
        Files.writeString(data.resolve("config.yml"), """
            config-version: 1
            locale:
              console: es
              default: es
              mode: %s
            updates:
              background-checks: %s
              interval-minutes: %d
              notify-on-join: true
            defaults:
              marked-block-break: dismantle-without-rewards
            worlds: {}
            """.formatted(mode, background, interval));
    }

    private static boolean line(List<LocaleReportLine> lines, String type, String key) {
        return lines.stream().anyMatch(item -> item.getKey().equals(type) &&
            key.equals(item.getArguments().get("key")));
    }

    private static boolean approval(List<LocaleReportLine> lines, String count, String diagnostics, String awaiting) {
        return lines.stream().anyMatch(item -> item.getKey().equals("approved") &&
            count.equals(item.getArguments().get("count")) &&
            diagnostics.equals(item.getArguments().get("diagnostics")) &&
            awaiting.equals(item.getArguments().get("awaiting")));
    }

    private void referenceUpgrade() throws Exception {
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
        new LocaleMaintenance(root, old).recordStartedReference();
        var next = new HashMap<>(old);
        next.put("base.help", new ReferenceTemplate("Help changed", Set.of()));
        next.put("base.version", new ReferenceTemplate("Version {version} {build}", Set.of("version", "build")));
        next.put("updates.usage", new ReferenceTemplate("New usage", Set.of()));
        next.put("updates.extra", new ReferenceTemplate("New entry", Set.of()));
        var maintenance = new LocaleMaintenance(root, next);
        maintenance.recordStartedReference();
        var check = maintenance.check("es");
        need(line(check, "review", "base.help") && line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version") && line(check, "new-missing", "updates.extra"),
            "Spanish upgrade reports reviews, mismatch and missing key");
        maintenance.sync("es");
        need(line(maintenance.check("es"), "awaiting", "updates.extra"), "sync stub awaits translation");
        need(approval(maintenance.approve("es", new LocaleApprovalScope.Domain("updates")), "1", "0", "1"),
            "domain approval retains awaiting translation");
        check = maintenance.check("es");
        need(line(check, "review", "base.help") && !line(check, "review", "updates.usage") &&
            line(check, "invalid-entry", "base.version"), "domain scope preserves other review and mismatch");
        need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "1", "1", "1"),
            "bulk approval retains mismatch and stub");
        need(approval(maintenance.approve("es", LocaleApprovalScope.All.INSTANCE), "0", "1", "1"),
            "repeat bulk approval is idempotent");
        need(line(maintenance.check("es-MX"), "review", "updates.usage"), "other locale remains unapproved");
        String translated = Files.readString(es).replace("base.version=Versión {version}",
            "base.version=Versión {version} {build}").replace("updates.extra=New entry", "updates.extra=Entrada nueva");
        Files.writeString(es, translated);
        need(!line(maintenance.check("es"), "awaiting", "updates.extra"), "translated stub clears awaiting");
        need(approval(maintenance.approve("es", new LocaleApprovalScope.Key("base.version")), "1", "0", "0"),
            "corrected parameter entry can be approved");
        var later = new HashMap<>(next);
        later.put("base.help", new ReferenceTemplate("Help changed again", Set.of()));
        var reopened = new LocaleMaintenance(root, later);
        reopened.recordStartedReference();
        need(line(reopened.check("es"), "review", "base.help"), "later English wording reopens review");
    }

    private void deniedCommands() throws Exception {
        var console = Bukkit.getConsoleSender();
        Path config = data.resolve("config.yml");
        String saved = Files.readString(config);
        var reload = console.addAttachment(this, "sharecontrol.command.reload", false);
        var sync = console.addAttachment(this, "sharecontrol.command.locale-sync", false);
        try {
            need(!console.hasPermission("sharecontrol.command.reload") &&
                !console.hasPermission("sharecontrol.command.locale-sync"), "console permission overrides");
            Files.writeString(config, "config-version: 999\n");
            command("sc reload");
            command("sc locale sync de");
            need(!Files.exists(data.resolve("locales/de.properties")), "denied sync creates no file");
        } finally {
            console.removeAttachment(reload);
            console.removeAttachment(sync);
            Files.writeString(config, saved);
        }
    }

    private String replaceKey(String text, String key, String value) {
        return Pattern.compile("(?m)^" + Pattern.quote(key) + "=.*$")
            .matcher(text).replaceFirst(java.util.regex.Matcher.quoteReplacement(key + "=" + value));
    }

    private void configure() throws Exception {
        Path locales = data.resolve("locales");
        String english = Files.readString(locales.resolve("en.properties"));
        String spanish = replaceKey(english, "base.version", "&aVersion de prueba {version}");
        spanish = replaceKey(spanish, "base.help", "&aAyuda de prueba");
        Files.writeString(locales.resolve("es.properties"), spanish);
        Path pack = locales.resolve("es.properties");
        Files.writeString(pack, spanish.replaceAll("(?m)^updates\\.usage=.*\\R?", "") +
            "\nlegacy.foo=Owner value\n");
        command("sc locale sync es");
        String synced = Files.readString(pack);
        need(synced.contains("updates.usage=") && synced.contains("legacy.foo=Owner value") &&
            synced.contains("[ShareControl:unknown]"), "sync adds missing key and preserves unknown value");
        command("sc locale sync es");
        need(Files.readString(pack).equals(synced), "repeated sync is unchanged");
        command("sc locale check es");
        command("sc locale approve es --domain updates");
        command("sc locale approve es --all");
        command("sc locale approve es --all");
        Files.writeString(pack, spanish);
        writeConfig("force", false, 1);
        command("sc reload");
        command("sc version");
        command("sc help");
        command("sc locale check es");
        need(Files.readString(locales.resolve("en.properties")).equals(english), "English file preserved");
        checkCatalogs(locales);
        deniedCommands();
    }

    private void checkCatalogs(Path locales) throws Exception {
        Path spanish = locales.resolve("es.properties");
        String original = Files.readString(spanish);
        Files.writeString(locales.resolve("es-MX.properties"),
            replaceKey(original, "base.version", "Region {version}"));
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var store = new MessageCatalogStore(Set.of(domain));
        var auto = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleMode.AUTO), false);
        var messages = new MessageService(() -> auto);
        var message = new Message("base", "version", Map.of("version", "&c{literal}"),
            MessageCause.PERMISSION_DENIAL, MessageChannel.CHAT);
        need(messages.resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Region &c{literal}"), "exact locale and literal argument");
        need(messages.resolve(message, Locale.forLanguageTag("es-AR")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "base locale fallback");
        need(messages.resolve(message, Locale.JAPANESE).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "default locale fallback");
        var force = store.loadInstalled(data, new LocaleSettings(Locale.ENGLISH,
            Locale.forLanguageTag("es"), LocaleMode.FORCE), false);
        need(new MessageService(() -> force).resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "forced locale");
        Files.delete(locales.resolve("es-MX.properties"));
        Files.writeString(spanish, replaceKey(original, "base.version", "Broken {wrong}"));
        Path english = locales.resolve("en.properties");
        Files.writeString(english, replaceKey(Files.readString(english), "base.version", "Disk English {version}"));
        command("sc reload");
        command("sc version");
        command("sc help");
        var broken = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleMode.FORCE), false);
        need(broken.getDiagnostics().stream().anyMatch(d -> "base.version".equals(d.getKey())),
            "bad placeholder diagnosed");
        need(new MessageService(() -> broken).resolve(message, null).plainText()
            .equals("[ShareControl] Installed ShareControl version: &c{literal}."), "packaged fallback");
        Files.writeString(spanish, original);
    }

    private void disabledSchedule() throws Exception {
        need(schedules() == 0 && joins() == 1, "disabled refresh retains one listener");
        command("sc update check");
        writeConfig("auto", true, 1);
        command("sc reload");
    }

    private void enabledSchedule() throws Exception {
        need(schedules() == 1 && joins() == 1, "enabled refresh one schedule");
        command("sc reload");
        writeConfig("forced", false, 0);
        command("sc reload");
    }

    private void invalidReload() throws Exception {
        need(schedules() == 1 && joins() == 1, "invalid reload retains schedule");
        writeConfig("auto", true, 1);
    }

    @SuppressWarnings("deprecation")
    private void reloadServer() throws Exception {
        need(schedules() == 1 && joins() == 1, "before reload one schedule and listener");
        Files.writeString(RELOAD_MARKER, ProcessHandle.current().pid() + "\n" +
            System.identityHashCode(target.getClass().getClassLoader()) + "\n" + allListeners() + "\n");
        getLogger().info("BEGIN messages pending old reply");
        command("sc update check");
        getLogger().info("BEGIN messages isolated Paper reload");
        // Full server reload is a stress test in this disposable server only.
        Bukkit.reload();
    }

    private void afterReload() throws Exception {
        var previous = Files.readAllLines(RELOAD_MARKER);
        need(Long.toString(ProcessHandle.current().pid()).equals(previous.get(0)), "reload same process");
        need(!Integer.toString(System.identityHashCode(target.getClass().getClassLoader())).equals(previous.get(1)),
            "reload new plugin loader");
        need(target.isEnabled() && schedules() == 1 && joins() == 1, "reload one schedule and update listener");
        need(Long.toString(allListeners()).equals(previous.get(2)), "reload no accumulated listeners");
        deniedJoin();
        getLogger().info("BEGIN messages re-enabled command");
        command("sc version");
        getLogger().info("PASS messages qualification complete");
        Bukkit.shutdown();
    }
}
