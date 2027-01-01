// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later
package qualification;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;

/** Independent on-disk examples for Paper probes, including runs without the plugin. */
public final class BlockMarkFixture {
    private static final String PREFIX = "block_mark_";

    private BlockMarkFixture() {}

    public static NamespacedKey key(Block block) {
        return new NamespacedKey("sharecontrol", PREFIX + block.getX() + "_" + block.getY() + "_" + block.getZ());
    }

    public static boolean isMark(NamespacedKey key) {
        return key.getNamespace().equals("sharecontrol") && key.getKey().startsWith(PREFIX);
    }

    public static byte[] v1(String material, UUID builder) {
        return record(1, material, builder, null);
    }

    public static byte[] v2(String material, UUID builder, UUID revision) {
        return record(2, material, builder, revision);
    }

    private static byte[] record(int version, String material, UUID builder, UUID revision) {
        byte[] name = material.getBytes(StandardCharsets.UTF_8);
        var bytes = ByteBuffer.allocate((version == 1 ? 26 : 42) + name.length)
            .putInt(0x5343424D).putInt(version).putShort((short) name.length).put(name)
            .putLong(builder.getMostSignificantBits()).putLong(builder.getLeastSignificantBits());
        if (version == 2) {
            bytes.putLong(revision.getMostSignificantBits()).putLong(revision.getLeastSignificantBits());
        }
        return bytes.array();
    }
}
