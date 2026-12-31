// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.paper.delivery.broadcastMessage
import ru.h1karo.sharecontrol.paper.delivery.component
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.lang.reflect.Proxy
import java.util.Locale
import java.util.Properties
import java.util.logging.Logger

internal class BaseCommandsModuleTest {
    private val unexpectedTarget = { error("Unexpected target lookup") }

    @Test
    fun helpGrantDoesNotAuthorizeVersionAndDenialLeavesVersionUnread() {
        var versionReads = 0
        val injector =
            injector {
                versionReads++
                "3.0.0-dev"
            }
        val root = injector.getInstance(PaperCommands::class.java)
        val messages = injector.getInstance(MessageService::class.java)
        val context = RecordingContext(messages, Locale.forLanguageTag("ru-RU"), BaseCommandsModule.HELP.node)

        assertTrue(root.execute(context, listOf("help"), unexpectedTarget))
        assertTrue(root.execute(context, listOf("version"), unexpectedTarget))

        assertEquals(0, versionReads)
        assertEquals(
            listOf(
                packagedRussianHelp(),
                "[ShareControl] §cУ вас нет разрешения на выполнение этой команды.",
            ),
            context.replies,
        )
    }

    @Test
    fun versionGrantDoesNotAuthorizeHelpAndVersionIsLiteral() {
        val injector = injector { "&a<red>3.0.0\u00a7a{version}" }
        val root = injector.getInstance(PaperCommands::class.java)
        val messages = injector.getInstance(MessageService::class.java)
        val context = RecordingContext(messages, Locale.CANADA, BaseCommandsModule.VERSION.node)

        assertTrue(root.execute(context, listOf("help"), unexpectedTarget))
        assertTrue(root.execute(context, listOf("version"), unexpectedTarget))
        assertFalse(root.execute(context, listOf("version", "unexpected"), unexpectedTarget))

        assertEquals(
            listOf(
                "[ShareControl] §cYou do not have permission to use this command.",
                "§7Installed ShareControl version: §9&a<red>3.0.0\\u00A7a{version}§7.",
            ),
            context.replies,
        )
    }

    @Test
    fun broadcastsTheBlockRuleDenialInEachPlayersLanguage() {
        val messages = injector().getInstance(MessageService::class.java)
        val rules = BlockRules.protected()
        val unverified = rules.evaluateCreativeMaterial("chest") as CreativeMaterialEligibility.Denied
        val disabled = rules.evaluateCreativeMaterial("stone") as CreativeMaterialEligibility.Denied
        val russianTag = Locale.forLanguageTag("ru-RU")
        val englishPlayer = RecordingPlayer("en_ca")
        val russianPlayer = RecordingPlayer("ru_ru")
        val notice = RulesMessages.creativeMaterialDenied(unverified, "chest")
        val recipients = listOf(englishPlayer.sender, russianPlayer.sender)

        broadcastMessage(notice, recipients, messages, Logger.getAnonymousLogger())

        val serializer = LegacyComponentSerializer.legacySection()
        assertEquals(
            listOf(
                serializer.deserialize(
                    "[ShareControl] §cMaterial §6chest§c " +
                        "is not approved for Creative building.",
                ),
            ),
            englishPlayer.compactChat(),
        )
        val russianNotice =
            "[ShareControl] §cМатериал §6chest§c не разрешён " +
                "для строительства в творческом режиме."
        assertEquals(listOf(serializer.deserialize(russianNotice)), russianPlayer.compactChat())

        val russian = messages.resolve(RulesMessages.creativeMaterialDenied(disabled, "stone"), russianTag)
        assertEquals(
            "[ShareControl] §cВ этом мире нельзя использовать §6stone§c для строительства в творческом режиме.",
            serializer.serialize(russian.component()),
        )
    }

    private fun packagedRussianHelp(): String {
        val resource = checkNotNull(javaClass.getResourceAsStream("/messages/base/ru.properties"))
        val catalog = Properties()
        resource.reader(Charsets.UTF_8).use { catalog.load(it) }

        val help = LegacyComponentSerializer.legacyAmpersand().deserialize(catalog.getProperty("help"))
        return LegacyComponentSerializer.legacySection().serialize(help)
    }

    private class RecordingPlayer(
        clientTag: String,
    ) {
        private val chat = mutableListOf<Component>()

        fun compactChat(): List<Component> = chat.map { it.compact() }

        val sender: Player =
            Player::class.java.cast(
                Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
                    when (method.name) {
                        "getLocale" -> {
                            clientTag
                        }

                        "sendMessage" -> {
                            chat += args.single() as Component
                            null
                        }

                        else -> {
                            error("Unexpected Player call: ${method.name}")
                        }
                    }
                },
            )
    }

    private fun injector(version: () -> String = { "3.0.0-dev" }): Injector {
        val config =
            object : AbstractModule() {
                override fun configure() {
                    Multibinder
                        .newSetBinder(binder(), MessageDomain::class.java)
                        .addBinding()
                        .toInstance(RulesMessages.domain)
                }

                @Provides
                @Singleton
                fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
                    val snapshot = store.loadPackaged(LocaleSettings())
                    return MessageSnapshotProvider { snapshot }
                }
            }

        return Guice.createInjector(CommandsModule(), MessagesModule(), BaseCommandsModule(version), config)
    }

    private class RecordingContext(
        private val messages: MessageService,
        private val locale: Locale,
        private val grant: String,
    ) : CommandContext {
        val replies = mutableListOf<String>()

        override fun checkPermissionAndReportFailure(permission: String): Boolean = permission == grant

        override fun reply(message: Message) {
            val component = messages.resolve(message, locale).component()
            replies += LegacyComponentSerializer.legacySection().serialize(component)
        }
    }
}
