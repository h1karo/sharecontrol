// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.Provider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

internal class PluginRuntimeTest {
    @Test
    fun stopsInReverseOrderAndKeepsCleaningUpAfterAFailure() {
        val calls = mutableListOf<String>()
        val stopFailure = IllegalStateException("stop")
        val first = component("first", calls)
        val second = component("second", calls, afterStop = { throw stopFailure })
        val runtime =
            PluginRuntime(
                setOf(
                    LifecycleRegistration(StartupStage.ATTACH) { second },
                    LifecycleRegistration(StartupStage.LOAD) { first },
                ),
            )

        runtime.start()
        val failure = assertThrows<IllegalStateException> { runtime.stop() }
        runtime.stop()

        assertSame(stopFailure, failure)
        assertEquals(listOf("start first", "start second", "stop second", "stop first"), calls)
    }

    @Test
    fun rollsBackSuccessfulStartsAndPreservesTheStartupFailure() {
        val calls = mutableListOf<String>()
        val startFailure = IllegalStateException("start")
        val stopFailure = IllegalStateException("stop")
        val first = component("first", calls)
        val second = component("second", calls, afterStop = { throw stopFailure })
        val third = component("third", calls, afterStart = { throw startFailure })
        val fourth = component("fourth", calls)
        val runtime =
            PluginRuntime(
                setOf(
                    LifecycleRegistration(StartupStage.LOAD) { first },
                    LifecycleRegistration(StartupStage.ASSEMBLE) { second },
                    LifecycleRegistration(StartupStage.ATTACH) { third },
                    LifecycleRegistration(StartupStage.EXPOSE) { fourth },
                ),
            )

        val failure = assertThrows<IllegalStateException> { runtime.start() }
        runtime.stop()

        assertSame(startFailure, failure)
        assertEquals(listOf(stopFailure), failure.suppressed.toList())
        assertEquals(listOf("start first", "start second", "start third", "stop second", "stop first"), calls)
    }

    @Test
    fun rollsBackSuccessfulStartsWhenALaterProviderFails() {
        val calls = mutableListOf<String>()
        val providerFailure = IllegalStateException("resolve attachment")
        val load = component("load", calls)
        val assemble = component("assemble", calls)
        val attachment =
            Provider<LifecycleComponent> {
                calls += "resolve attachment"
                throw providerFailure
            }
        val runtime =
            PluginRuntime(
                setOf(
                    LifecycleRegistration(StartupStage.EXPOSE) { error("Publication provider was reached") },
                    LifecycleRegistration(StartupStage.ATTACH, attachment),
                    LifecycleRegistration(StartupStage.ASSEMBLE) { assemble },
                    LifecycleRegistration(StartupStage.LOAD) { load },
                ),
            )

        assertSame(providerFailure, assertThrows<IllegalStateException> { runtime.start() })
        runtime.stop()
        assertThrows<IllegalStateException> { runtime.start() }

        assertEquals(listOf("start load", "start assemble", "resolve attachment", "stop assemble", "stop load"), calls)
    }

    private fun component(
        name: String,
        calls: MutableList<String>,
        afterStart: () -> Unit = {},
        afterStop: () -> Unit = {},
    ): LifecycleComponent =
        object : LifecycleComponent {
            override fun start() {
                calls += "start $name"
                afterStart()
            }

            override fun stop() {
                calls += "stop $name"
                afterStop()
            }
        }
}
