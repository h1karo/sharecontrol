// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.bukkit.plugin.java.JavaPlugin;

final class MessageFixture {
    final JavaPlugin plugin;
    final PaperJoinNotices joinNotices = new PaperJoinNotices(this);

    MessageFixture(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void need(boolean condition, String name) {
        if (!condition) {
            throw new IllegalStateException(name);
        }

        plugin.getLogger().info("PASS messages " + name);
    }

    String fingerprint(Path file, String stage) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        plugin.getLogger().info("SHA-256 " + digest + " " + file + " " + stage);
        return digest;
    }

    String replaceKey(String text, String key, String value) {
        return Pattern.compile("(?m)^" + Pattern.quote(key) + "=.*$")
            .matcher(text).replaceFirst(java.util.regex.Matcher.quoteReplacement(key + "=" + value));
    }
}
