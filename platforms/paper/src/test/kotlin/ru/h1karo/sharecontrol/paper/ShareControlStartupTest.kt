// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Inject
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.ProvisionException
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import com.google.inject.util.Modules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.PaperCommandRegistrationLifecycle
import ru.h1karo.sharecontrol.paper.config.ConfigurationLifecycle
import ru.h1karo.sharecontrol.paper.config.ConfigurationModule
import ru.h1karo.sharecontrol.paper.config.PaperConfiguration
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Logger

internal class ShareControlStartupTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun assemblesTheCommandTreeAfterLoadingAndBeforeAttachment() {
        val probe = StartupProbe()
        val injector = injector(probe, BaseMessages.domain)
        val runtime = injector.getInstance(PluginRuntime::class.java)

        assertTrue(probe.events.isEmpty())
        val failure = assertThrows(ProvisionException::class.java) { runtime.start() }

        assertTrue(failure.message.orEmpty().contains("Paper command publication reached"))
        assertEquals(listOf("load", "assemble", "attach", "expose", "attach stopped", "load stopped"), probe.events)
        assertSame(injector.getInstance(RootCommand::class.java), probe.exposedCommand)
        assertEquals(setOf("instrumented"), probe.exposedCommand?.branchNames)
    }

    @Test
    fun invalidCatalogsFailBeforeCommandBranchesAreResolved() {
        val probe = StartupProbe()
        val missingCatalog =
            MessageDomain(
                name = "startup-catalog-failure",
                resourceOwner = ShareControlStartupTest::class.java,
                expectedArguments = mapOf("entry" to emptySet()),
            )
        val runtime = injector(probe, missingCatalog).getInstance(PluginRuntime::class.java)
        val failure =
            assertThrows(IllegalStateException::class.java) {
                runtime.start()
            }

        assertTrue(failure.message.orEmpty().contains("messages/startup-catalog-failure/en.properties"))
        assertTrue(probe.events.none { it in listOf("assemble", "attach", "expose") })
    }

    @Test
    fun commandAssemblyFailurePreventsAttachmentAndPublication() {
        val probe = StartupProbe()
        val runtime = injector(probe, BaseMessages.domain, failCommand = true).getInstance(PluginRuntime::class.java)
        val failure =
            assertThrows(ProvisionException::class.java) {
                runtime.start()
            }

        assertTrue(failure.message.orEmpty().contains("command branch construction failed"))
        assertEquals(listOf("load", "assemble", "load stopped"), probe.events)
    }

    private fun injector(
        probe: StartupProbe,
        domain: MessageDomain,
        failCommand: Boolean = false,
    ): Injector {
        Files.writeString(
            directory.resolve("config.yml"),
            """
            config-version: 1
            locale:
              console: ru-RU
            defaults: {}
            worlds: {}
            """.trimIndent(),
        )
        val startupFixture =
            object : AbstractModule() {
                override fun configure() {
                    bind(StartupProbe::class.java).toInstance(probe)
                    Multibinder.newSetBinder(binder(), MessageDomain::class.java).addBinding().toInstance(domain)
                    binder().bindLifecycle(StartupStage.ATTACH, AttachmentProbe::class.java)
                    binder().bindLifecycle(StartupStage.LOAD, LoadProbe::class.java)
                }

                @Provides
                @Singleton
                fun provideConfiguration(catalogs: MessageCatalogStore): PaperConfiguration =
                    PaperConfiguration(directory, Logger.getAnonymousLogger(), catalogs)

                @Provides
                fun provideConfigurationLifecycle(configuration: PaperConfiguration): ConfigurationLifecycle =
                    ConfigurationLifecycle(saveDefaultConfig = {}, configuration = configuration)

                @Provides
                fun unavailableAccess(): PaperAccess = error("Paper permission access is unavailable")

                // Observe the production EXPOSE binding without opening a Paper dispatcher.
                @Provides
                fun replacePaperPublication(rootCommand: RootCommand): PaperCommandRegistrationLifecycle {
                    probe.events += "expose"
                    probe.exposedCommand = rootCommand
                    error("Paper command publication reached")
                }

                @ProvidesIntoMap
                @StringMapKey("instrumented")
                fun commandBranch(
                    messages: MessageService,
                    settings: PluginSettings,
                ): CommandBranch {
                    probe.events += "assemble"
                    assertEquals(Locale.forLanguageTag("ru-RU"), settings.current.locales.console)
                    messages.resolve(BaseMessages.help(), Locale.CANADA_FRENCH)
                    check(!failCommand) { "command branch construction failed" }
                    return CommandBranch { _, _ -> true }
                }
            }
        val paperModule = PaperModule { error("Paper server is unavailable") }
        return Guice.createInjector(
            RuntimeModule(),
            CommandsModule(),
            MessagesModule(),
            Modules.override(ConfigurationModule(), paperModule).with(startupFixture),
        )
    }

    private class StartupProbe {
        val events = mutableListOf<String>()
        var exposedCommand: RootCommand? = null
    }

    private class LoadProbe
        @Inject
        constructor(
            private val probe: StartupProbe,
        ) : LifecycleComponent {
            override fun start() {
                probe.events += "load"
            }

            override fun stop() {
                probe.events += "load stopped"
            }
        }

    private class AttachmentProbe
        @Inject
        constructor(
            private val probe: StartupProbe,
        ) : LifecycleComponent {
            override fun start() {
                probe.events += "attach"
            }

            override fun stop() {
                probe.events += "attach stopped"
            }
        }
}
