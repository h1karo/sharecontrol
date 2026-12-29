// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import com.google.inject.AbstractModule
import com.google.inject.CreationException
import com.google.inject.Guice
import com.google.inject.ProvisionException
import com.google.inject.multibindings.MapBinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.messages.Message

internal class CommandsModuleTest {
    @Test
    fun acceptsAnEmptyCommandMap() {
        val root = Guice.createInjector(CommandsModule()).getInstance(RootCommand::class.java)
        val context = RecordingContext()

        assertTrue(root.branchNames.isEmpty())
        assertFalse(root.execute(context, emptyList()))
        assertFalse(root.execute(context, listOf("update", "check")))
        assertTrue(context.replies.isEmpty())
    }

    @Test
    fun dispatchesToAContributedBranchWithTheRemainingArguments() {
        val updates =
            CommandBranch { context, arguments ->
                context.reply(Message("test", arguments.joinToString(" ")))
                true
            }
        val injector = Guice.createInjector(CommandsModule(), FeatureModule("update", updates))
        val root = injector.getInstance(RootCommand::class.java)
        val context = RecordingContext()

        assertEquals(setOf("update"), root.branchNames)
        assertTrue(root.execute(context, listOf("UPDATE", "check", "Release")))
        assertEquals(listOf("check Release"), context.replies)
    }

    @Test
    fun dispatchesContributionsFromIndependentModules() {
        val inspect =
            FeatureModule(
                "inspect",
                CommandBranch { ctx, _ ->
                    ctx.reply(Message("test", "inspected"))
                    true
                },
            )
        val reload =
            FeatureModule(
                "reload",
                CommandBranch { ctx, _ ->
                    ctx.reply(Message("test", "reloaded"))
                    true
                },
            )
        val root = Guice.createInjector(CommandsModule(), inspect, reload).getInstance(RootCommand::class.java)
        val context = RecordingContext()

        assertTrue(root.execute(context, listOf("inspect")))
        assertTrue(root.execute(context, listOf("reload")))
        assertEquals(listOf("inspected", "reloaded"), context.replies)
    }

    @Test
    fun rejectsTwoBranchesUsingTheSameName() {
        val first = FeatureModule("update", CommandBranch { _, _ -> true })
        val second = FeatureModule("update", CommandBranch { _, _ -> false })

        assertThrows<CreationException> { Guice.createInjector(CommandsModule(), first, second) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "up date", "Update"])
    fun rejectsInvalidBranchNames(name: String) {
        val feature = FeatureModule(name, CommandBranch { _, _ -> true })
        val injector = Guice.createInjector(CommandsModule(), feature)

        assertThrows<ProvisionException> { injector.getInstance(RootCommand::class.java) }
    }

    private class FeatureModule(
        private val name: String,
        private val branch: CommandBranch,
    ) : AbstractModule() {
        override fun configure() {
            val branches = MapBinder.newMapBinder(binder(), String::class.java, CommandBranch::class.java)
            branches.addBinding(name).toInstance(branch)
        }
    }

    private class RecordingContext : CommandContext {
        val replies = mutableListOf<String>()

        override fun checkPermissionAndReportFailure(permission: String): Boolean = false

        override fun reply(message: Message) {
            replies += message.key
        }
    }
}
