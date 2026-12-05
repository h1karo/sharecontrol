// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.messages.MessagesModule
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

internal class ShareControlStartupTest {
    @Test
    fun invalidCatalogsFailBeforeCommandBranchesAreResolved() {
        val branchConstructions = AtomicInteger()
        val injector =
            Guice.createInjector(
                CommandsModule(),
                MessagesModule(),
                object : AbstractModule() {
                    override fun configure() {
                        bind(MessageLocaleProvider::class.java)
                            .toInstance(MessageLocaleProvider { Locale.ENGLISH })
                        Multibinder
                            .newSetBinder(binder(), MessageDomain::class.java)
                            .addBinding()
                            .toInstance(
                                MessageDomain(
                                    name = "startup-catalog-failure",
                                    resourceOwner = ShareControlStartupTest::class.java,
                                    expectedArguments = mapOf("entry" to emptySet()),
                                ),
                            )
                    }

                    @ProvidesIntoMap
                    @StringMapKey("instrumented")
                    fun commandBranch(): CommandBranch {
                        branchConstructions.incrementAndGet()
                        return CommandBranch { _, _ -> true }
                    }
                },
            )

        val failure =
            assertThrows(IllegalStateException::class.java) {
                resolveRootCommandAfterCatalogValidation(injector)
            }

        assertTrue(failure.message.orEmpty().contains("messages/startup-catalog-failure/en.properties"))
        assertEquals(0, branchConstructions.get())
    }
}
