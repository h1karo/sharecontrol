// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Inject
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.ProvisionException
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
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.CommandAssemblyLifecycle
import ru.h1karo.sharecontrol.paper.config.ConfigurationLifecycle
import ru.h1karo.sharecontrol.paper.config.ConfigurationModule
import ru.h1karo.sharecontrol.paper.config.ConfigurationState
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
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
        runtime.start()

        assertEquals(listOf("load", "assemble", "attach", "expose"), probe.events)
        assertSame(injector.getInstance(RootCommand::class.java), probe.exposedCommand)
        assertEquals(setOf("instrumented"), probe.exposedCommand?.branchNames)

        runtime.stop()

        assertEquals(listOf("expose stopped", "attach stopped", "load stopped"), probe.events.takeLast(3))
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
        val configFile =
            Files.writeString(
                directory.resolve("config.yml"),
                """
                config-version: 1
                server-locale: ru-RU
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        val startupFixture =
            object : AbstractModule() {
                override fun configure() {
                    bind(StartupProbe::class.java).toInstance(probe)
                    Multibinder.newSetBinder(binder(), MessageDomain::class.java).addBinding().toInstance(domain)
                    binder().bindLifecycle(StartupStage.EXPOSE, ExposureProbe::class.java)
                    binder().bindLifecycle(StartupStage.ATTACH, AttachmentProbe::class.java)
                    binder().bindLifecycle(StartupStage.ASSEMBLE, CommandAssemblyLifecycle::class.java)
                    binder().bindLifecycle(StartupStage.LOAD, LoadProbe::class.java)
                }

                @Provides
                fun provideConfigurationLifecycle(
                    reader: WorldPolicyConfigReader,
                    state: ConfigurationState,
                ): ConfigurationLifecycle =
                    ConfigurationLifecycle(
                        file = configFile,
                        saveDefaultConfig = {},
                        reader = reader,
                        state = state,
                        logger = Logger.getAnonymousLogger(),
                    )

                @Provides
                fun provideLocaleProvider(settings: PluginSettings): MessageLocaleProvider =
                    MessageLocaleProvider { settings.current.serverLocale }

                @ProvidesIntoMap
                @StringMapKey("instrumented")
                fun commandBranch(
                    messages: MessageService,
                    settings: PluginSettings,
                ): CommandBranch {
                    probe.events += "assemble"
                    assertEquals(Locale.forLanguageTag("ru-RU"), settings.current.serverLocale)
                    messages.render(BaseMessages.help(), Locale.CANADA_FRENCH)
                    check(!failCommand) { "command branch construction failed" }
                    return CommandBranch { _, _ -> true }
                }
            }
        return Guice.createInjector(
            RuntimeModule(),
            CommandsModule(),
            MessagesModule(),
            Modules.override(ConfigurationModule()).with(startupFixture),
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

    private class ExposureProbe
        @Inject
        constructor(
            private val probe: StartupProbe,
            private val rootCommand: RootCommand,
        ) : LifecycleComponent {
            override fun start() {
                probe.events += "expose"
                probe.exposedCommand = rootCommand
            }

            override fun stop() {
                probe.events += "expose stopped"
            }
        }
}
