// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.command.registration.BaseCommandsModule
import ru.h1karo.sharecontrol.updates.UpdatePermissions

internal class PluginDescriptorTest {
    @Test
    fun descriptorDefinesThePaperEntryPointAndExpandedVersion() {
        val descriptorResource = checkNotNull(javaClass.getResourceAsStream("/plugin.yml")) { "Missing plugin.yml" }
        val descriptor = YamlConfiguration()
        descriptorResource.bufferedReader().use(descriptor::load)

        assertEquals("ShareControl", descriptor.getString("name"))
        assertEquals(ShareControlPlugin::class.java.name, descriptor.getString("main"))
        assertEquals("26.3", descriptor.getString("api-version"))

        assertEquals(System.getProperty("sharecontrol.version"), descriptor.getString("version"))

        assertEquals("op", descriptor.getString("permissions.${UpdatePermissions.UPDATE_CHECK}.default"))
        assertEquals("op", descriptor.getString("permissions.${UpdatePermissions.NOTIFY_UPDATE}.default"))

        for (command in listOf("locale-check", "locale-sync", "locale-approve", "reload")) {
            assertEquals("op", descriptor.getString("permissions.sharecontrol.command.$command.default"))
        }

        assertTrue(descriptor.getBoolean("permissions.${BaseCommandsModule.HELP.node}.default"))
        assertTrue(descriptor.getBoolean("permissions.${BaseCommandsModule.VERSION.node}.default"))
    }
}
