// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Module
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.access.AccessModule
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginModule
import ru.h1karo.sharecontrol.paper.command.registration.BaseCommandsModule
import ru.h1karo.sharecontrol.paper.command.registration.BlockMarkCommandsModule
import ru.h1karo.sharecontrol.paper.command.registration.ConfigCommandsModule
import ru.h1karo.sharecontrol.paper.command.registration.LocaleCommandsModule
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationModule
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileModule
import ru.h1karo.sharecontrol.paper.event.restrictions.production.wiring.ProductionModule
import ru.h1karo.sharecontrol.paper.event.restrictions.transfer.TransferModule
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicyModule
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.guice.UpdatesModule

internal fun paperModules(plugin: JavaPlugin): List<Module> =
    listOf(
        PaperModule { plugin },
        RuntimeModule(),
        CommandsModule(),
        ConfigurationModule(),
        MessagesModule(),
        AccessModule(),
        WorldPolicyModule(),
        ProfileModule(),
        TransferModule(),
        BlockOriginModule(),
        ProductionModule(),
        BaseCommandsModule { plugin.pluginMeta.version },
        BlockMarkCommandsModule(),
        ConfigCommandsModule(),
        LocaleCommandsModule(),
        UpdatesModule(),
    )
