// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import ru.h1karo.sharecontrol.messages.LocaleSettings;
import ru.h1karo.sharecontrol.messages.Message;
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore;
import ru.h1karo.sharecontrol.messages.MessageDomain;
import ru.h1karo.sharecontrol.messages.MessageService;
import ru.h1karo.sharecontrol.paper.updates.PaperBuildCompatibility;
import ru.h1karo.sharecontrol.paper.updates.PaperUpdatePlatform;
import ru.h1karo.sharecontrol.paper.ShareControlPlugin;
import ru.h1karo.sharecontrol.updates.github.GitHubReleaseClient;
import ru.h1karo.sharecontrol.updates.release.PlatformVersion;
import ru.h1karo.sharecontrol.updates.release.SelectionInput;
import ru.h1karo.sharecontrol.updates.release.SelectionResult;

/** Exercises a disposable server using only Bukkit events and the shipped feature contracts. */
public final class MessagesProbe extends JavaPlugin {
    private final MessageFixture fixture = new MessageFixture(this);
    private final PaperJoinNotices joinNotices = new PaperJoinNotices(fixture);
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
                    fixture.need(target.isEnabled(), "candidate enabled after restart");
                    fixture.need(Files.size(data.resolve("locales/ru.properties")) == 0, "empty Russian catalog preserved");
                    fixture.need(Files.readString(data.resolve("locales/en.properties")).contains("Disk English {version}"),
                        "edited English catalog preserved");
                    fixture.need(schedules() == 1 && updateJoins().size() == 1, "restart one schedule and listener");
                    deniedJoin(true);
                    command("sc version");
                    Bukkit.getPluginManager().disablePlugin(target);
                    fixture.need(!target.isEnabled() && allListeners() == 0 && schedules() == 0,
                        "disable removes all ShareControl handlers and tasks");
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
                    case 1 -> {
                        joinNotices.checkAfterDelivery();
                        configure();
                    }
                    case 2 -> disabledSchedule();
                    case 3 -> enableSchedule();
                    case 4 -> enabledSchedule();
                    case 5 -> invalidReload();
                    case 6 -> reloadServer();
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

    private void command(String command) {
        getLogger().info("BEGIN messages command " + command);
        fixture.need(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command), "dispatch " + command);
    }

    private long schedules() {
        return Bukkit.getScheduler().getPendingTasks().stream()
            .filter(task -> task.getOwner().getName().equals("ShareControl") && !task.isCancelled()).count();
    }

    private List<org.bukkit.plugin.RegisteredListener> updateJoins() {
        return java.util.Arrays.stream(PlayerJoinEvent.getHandlerList().getRegisteredListeners())
            .filter(handler -> handler.getPlugin() == target)
            .filter(handler -> handler.getListener() instanceof PaperUpdatePlatform.JoinListener)
            .toList();
    }

    private long allListeners() {
        return HandlerList.getHandlerLists().stream()
            .flatMap(list -> java.util.Arrays.stream(list.getRegisteredListeners()))
            .filter(listener -> listener.getPlugin().getName().equals("ShareControl")).count();
    }

    private void deniedJoin(boolean noticesEnabled) throws Exception {
        var permissionReads = new AtomicInteger();
        var messages = new AtomicInteger();
        var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "hasPermission" -> {
                    permissionReads.incrementAndGet();
                    if (args == null || args.length != 1 || !"sharecontrol.notify.update".equals(args[0])) {
                        throw new AssertionError("Unexpected join permission");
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
        var listeners = updateJoins();
        fixture.need(listeners.size() == 1, "one installed update listener for join");
        listeners.getFirst().callEvent(event);
        fixture.need(permissionReads.get() == (noticesEnabled ? 1 : 0) && messages.get() == 0,
            noticesEnabled ? "denied update join reads permission once and stays silent"
                : "disabled update join skips permission and stays silent");
    }

    private void initial() throws Exception {
        fixture.need(target.isEnabled(), "candidate enabled");
        String version = System.getenv("QUALIFICATION_VERSION");
        fixture.need(target.getPluginMeta().getVersion().equals(version), "candidate version " + version);
        String config = Files.readString(data.resolve("config.yml"));
        fixture.need(config.contains("config-version: 1"), "generated config version 1");
        Path locales = data.resolve("locales");
        try (var files = Files.list(locales)) {
            fixture.need(files.map(p -> p.getFileName().toString()).sorted().toList()
                .equals(List.of("en.properties", "ru.properties")), "generated locales");
        }
        for (String tag : List.of("en", "ru")) {
            String catalog = Files.readString(locales.resolve(tag + ".properties"));
            fixture.need(catalog.contains("base.usage=") && catalog.contains("updates.usage="), tag + " domain keys");
        }
        fixture.need(schedules() == 1 && updateJoins().size() == 1, "initial one schedule and update listener");
        deniedJoin(true);
        command("sc version");
        command("sc update check");
        var installed = Path.of("plugins/ShareControl.jar");
        String before = fixture.fingerprint(installed, "before compatible notice");
        offlineClient();
        new UpdateScenarios(fixture).run(joinNotices);
        fixture.need(fixture.fingerprint(installed, "after compatible notice").equals(before) &&
            Files.mismatch(installed, Path.of(System.getenv("CANDIDATE"))) == -1, "installed candidate unchanged");
        new CatalogUpgrade(fixture).run();
    }

    private void offlineClient() throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(Path.of(System.getenv("CANDIDATE")))));
        String version = target.getPluginMeta().getVersion();
        String manifest = """
            {"schemaVersion":1,"version":"%s","channel":"stable","artifacts":[{
              "file":"ShareControl-Paper26.3.jar","sha256":"%s","minimumJava":25,
              "testedEnvironments":[{"minecraftVersion":"26.3","platform":{"type":"paper","version":"%s"},
              "javaRuntime":"%s"}]}]}
            """;
        String listing = """
            [{"id":1,"tag_name":"v%s","draft":false,"prerelease":false,
              "body":"<!-- sharecontrol-release-schema: 1 -->","assets":[
              {"id":2,"name":"sharecontrol-release.json","state":"uploaded","size":1},
              {"id":3,"name":"ShareControl-Paper26.3.jar","state":"uploaded","size":1}]}]
            """.formatted(version);
        int paperBuild = Integer.parseInt(System.getenv("PAPER_BUILD"));
        String current = Integer.toString(paperBuild);
        String next = Integer.toString(Math.addExact(paperBuild, 1));
        var input = new SelectionInput(new PlatformVersion("paper", current), "26.3", 25, "stable", "2.9.9");
        for (String build : List.of(current, next, "invalid")) {
            String body = manifest.formatted(version, hash, build, Runtime.version().toString());
            var requests = new AtomicInteger();
            var client = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE), uri -> {
                requests.incrementAndGet();
                return uri.getPath().contains("/assets/") ? body : listing;
            });
            SelectionResult result = client.check(input);
            fixture.need(requests.get() == 2, "offline listing and manifest " + build);
            if (build.equals(current)) {
                fixture.need(result instanceof SelectionResult.Update update &&
                    update.getVersion().equals(version) && update.getArtifact().getSha256().equals(hash),
                    "offline candidate selected with matching digest");
            } else if (build.equals(next)) {
                fixture.need(result == SelectionResult.NoCompatibleBuild.INSTANCE, "future build rejected");
            } else {
                fixture.need(result instanceof SelectionResult.Unavailable, "malformed build rejected");
            }
        }
        String compatible = manifest.formatted(version, hash, current, Runtime.version().toString());
        var client = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE),
            uri -> uri.getPath().contains("/assets/") ? compatible : listing);
        var installed = new SelectionInput(input.getPlatform(), input.getMinecraftVersion(), 25, "stable", version);
        fixture.need(client.check(installed) instanceof SelectionResult.Current, "offline current candidate");
        var timeoutRequests = new AtomicInteger();
        var timeout = new GitHubReleaseClient(Map.of("paper", PaperBuildCompatibility.INSTANCE), uri -> {
            timeoutRequests.incrementAndGet();
            throw new IllegalArgumentException("fixture timeout");
        });
        fixture.need(timeout.check(input) instanceof SelectionResult.Unavailable && timeoutRequests.get() == 1,
            "offline timeout stops after one request");
    }

    private void writeConfig(String mode, boolean background, int interval) throws Exception {
        writeConfig(mode, background, interval, true);
    }

    private void writeConfig(String mode, boolean background, int interval, boolean notices) throws Exception {
        Files.writeString(data.resolve("config.yml"), """
            config-version: 1
            locale:
              console: es
              default: es
              mode: %s
            updates:
              background-checks: %s
              interval-minutes: %d
              notify-on-join: %s
            defaults:
              marked-block-break: dismantle-without-rewards
            worlds: {}
            """.formatted(mode, background, interval, notices));
    }

    private void denyOne(String subcommand, String allowed) {
        var console = Bukkit.getConsoleSender();
        var denial = console.addAttachment(this, "sharecontrol.command." + subcommand, false);
        try {
            fixture.need(!console.hasPermission("sharecontrol.command." + subcommand)
                && console.hasPermission("sharecontrol.command." + allowed), "only " + subcommand + " denied");
            command("sc " + subcommand);
            command("sharecontrol " + subcommand);
        } finally {
            console.removeAttachment(denial);
        }
    }

    private void deniedCommands() throws Exception {
        var console = Bukkit.getConsoleSender();
        Path config = data.resolve("config.yml");
        String saved = Files.readString(config);
        var reload = console.addAttachment(this, "sharecontrol.command.reload", false);
        var sync = console.addAttachment(this, "sharecontrol.command.locale-sync", false);
        try {
            fixture.need(!console.hasPermission("sharecontrol.command.reload") &&
                !console.hasPermission("sharecontrol.command.locale-sync"), "console permission overrides");
            Files.writeString(config, "config-version: 999\n");
            command("sc reload");
            command("sc locale sync de");
            fixture.need(!Files.exists(data.resolve("locales/de.properties")), "denied sync creates no file");
        } finally {
            console.removeAttachment(reload);
            console.removeAttachment(sync);
            Files.writeString(config, saved);
        }
    }

    private void configure() throws Exception {
        Path locales = data.resolve("locales");
        String english = Files.readString(locales.resolve("en.properties"));
        String spanish = fixture.replaceKey(english, "base.version", "&aVersion de prueba {version}");
        spanish = fixture.replaceKey(spanish, "base.help", "&aAyuda de prueba");
        spanish = fixture.replaceKey(spanish, "base.no-permission", "&cPermiso denegado");
        spanish = fixture.replaceKey(spanish, "updates.source-unavailable", "&cServicio no disponible");
        Files.writeString(locales.resolve("es.properties"), spanish);
        Path pack = locales.resolve("es.properties");
        Files.writeString(pack, spanish.replaceAll("(?m)^updates\\.usage=.*\\R?", "") +
            "\nlegacy.foo=Owner value\n");
        String prepared = fixture.fingerprint(pack, "operator removed key and added unknown");
        command("sc locale sync es");
        String synchronizedHash = fixture.fingerprint(pack, "after sync");
        fixture.need(!synchronizedHash.equals(prepared), "sync changed prepared file");
        String synced = Files.readString(pack);
        fixture.need(synced.contains("updates.usage=") && synced.contains("legacy.foo=Owner value") &&
            synced.contains("[ShareControl:unknown]"), "sync adds missing key and preserves unknown value");
        command("sc locale sync es");
        fixture.need(fixture.fingerprint(pack, "after repeated sync").equals(synchronizedHash), "repeated sync is unchanged");
        command("sc locale check es");
        fixture.need(fixture.fingerprint(pack, "after check").equals(synchronizedHash), "check preserves synchronized file");
        command("sc locale approve es --domain updates");
        command("sc locale approve es --all");
        command("sc locale approve es --all");
        fixture.need(fixture.fingerprint(pack, "after approvals").equals(synchronizedHash), "approvals preserve synchronized file");
        Files.writeString(pack, spanish);
        fixture.fingerprint(pack, "operator restored Spanish");
        writeConfig("force", false, 1);
        Path russian = locales.resolve("ru.properties");
        byte[] beforeReload = Files.readAllBytes(russian);
        Files.delete(russian);
        command("sc reload");
        fixture.need(Files.notExists(russian), "reload leaves missing shipped catalog absent");
        Files.write(russian, beforeReload);
        command("sc version");
        command("sc help");
        command("sharecontrol help");
        command("sharecontrol version");
        denyOne("help", "version");
        denyOne("version", "help");
        command("sc locale check es");
        fixture.need(Files.readString(locales.resolve("en.properties")).equals(english), "English file preserved");
        checkCatalogs(locales);
        deniedCommands();
    }

    private void checkCatalogs(Path locales) throws Exception {
        Path spanish = locales.resolve("es.properties");
        String original = Files.readString(spanish);
        Files.writeString(locales.resolve("es-MX.properties"),
            fixture.replaceKey(original, "base.version", "Region {version}"));
        var domain = new MessageDomain("base", ShareControlPlugin.class,
            Map.of("help", Set.of(), "version", Set.of("version"),
                "usage", Set.of("branches"), "no-permission", Set.of()), Set.of());
        var store = new MessageCatalogStore(Set.of(domain));
        var auto = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleSettings.Mode.AUTO));
        var messages = new MessageService(() -> auto);
        var message = new Message("base", "version", Map.of("version", "&c{literal}"),
            Message.Cause.PERMISSION_DENIAL, Message.Channel.CHAT);
        fixture.need(messages.resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Region &c{literal}"), "exact locale and literal argument");
        fixture.need(messages.resolve(message, Locale.forLanguageTag("es-AR")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "base locale fallback");
        fixture.need(messages.resolve(message, Locale.JAPANESE).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "default locale fallback");
        var force = store.loadInstalled(data, new LocaleSettings(Locale.ENGLISH,
            Locale.forLanguageTag("es"), LocaleSettings.Mode.FORCE));
        fixture.need(new MessageService(() -> force).resolve(message, Locale.forLanguageTag("es-MX")).plainText()
            .equals("[ShareControl] Version de prueba &c{literal}"), "forced locale");
        Files.delete(locales.resolve("es-MX.properties"));
        Files.writeString(spanish, fixture.replaceKey(original, "base.version", "Broken {wrong}"));
        Path english = locales.resolve("en.properties");
        Files.writeString(english, fixture.replaceKey(Files.readString(english), "base.version", "Disk English {version}"));
        command("sc reload");
        command("sc version");
        command("sc help");
        var broken = store.loadInstalled(data, new LocaleSettings(Locale.forLanguageTag("es"),
            Locale.forLanguageTag("es"), LocaleSettings.Mode.FORCE));
        fixture.need(broken.getDiagnostics().stream().anyMatch(d -> "base.version".equals(d.getKey())),
            "bad placeholder diagnosed");
        fixture.need(new MessageService(() -> broken).resolve(message, null).plainText()
            .equals("[ShareControl] Installed ShareControl version: &c{literal}."), "packaged fallback");
        Files.writeString(spanish, original);
    }

    private void disabledSchedule() throws Exception {
        fixture.need(schedules() == 0 && updateJoins().size() == 1, "disabled refresh retains one listener");
        command("sharecontrol update check");
    }

    private void enableSchedule() throws Exception {
        writeConfig("auto", true, 1);
        command("sc reload");
    }

    private void enabledSchedule() throws Exception {
        fixture.need(schedules() == 1 && updateJoins().size() == 1, "enabled refresh one schedule");
        writeConfig("auto", true, 1, false);
        command("sc reload");
        deniedJoin(false);
        writeConfig("auto", true, 1);
        command("sc reload");
        deniedJoin(true);
        writeConfig("forced", false, 0);
        command("sc reload");
    }

    private void invalidReload() throws Exception {
        fixture.need(schedules() == 1 && updateJoins().size() == 1, "invalid reload retains schedule");
        writeConfig("auto", true, 1);
    }

    @SuppressWarnings("deprecation")
    private void reloadServer() throws Exception {
        fixture.need(schedules() == 1 && updateJoins().size() == 1, "before reload one schedule and listener");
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
        fixture.need(Long.toString(ProcessHandle.current().pid()).equals(previous.get(0)), "reload same process");
        fixture.need(!Integer.toString(System.identityHashCode(target.getClass().getClassLoader())).equals(previous.get(1)),
            "reload new plugin loader");
        fixture.need(target.isEnabled() && schedules() == 1 && updateJoins().size() == 1, "reload one schedule and update listener");
        fixture.need(Long.toString(allListeners()).equals(previous.get(2)), "reload no accumulated listeners");
        deniedJoin(true);
        getLogger().info("BEGIN messages re-enabled command");
        command("sc version");
        getLogger().info("PASS messages qualification complete");
        Bukkit.shutdown();
    }
}
