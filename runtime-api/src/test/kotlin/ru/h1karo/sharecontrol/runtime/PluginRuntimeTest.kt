// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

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
        val runtime = PluginRuntime(linkedSetOf(first, second))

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
        val runtime = PluginRuntime(linkedSetOf(first, second, third, fourth))

        val failure = assertThrows<IllegalStateException> { runtime.start() }
        runtime.stop()

        assertSame(startFailure, failure)
        assertEquals(listOf(stopFailure), failure.suppressed.toList())
        assertEquals(listOf("start first", "start second", "start third", "stop second", "stop first"), calls)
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
