// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.multibindings.Multibinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

internal class RuntimeModuleTest {
    @Test
    fun acceptsAnEmptyComponentSet() {
        val injector = Guice.createInjector(RuntimeModule())
        val runtime = injector.getInstance(PluginRuntime::class.java)

        runtime.start()
        runtime.stop()
    }

    @Test
    fun startsContributedComponentsAfterInjectorCreation() {
        val calls = mutableListOf<String>()
        val component =
            object : LifecycleComponent {
                override fun start() {
                    calls += "start"
                }

                override fun stop() {
                    calls += "stop"
                }
            }
        val featureModule =
            object : AbstractModule() {
                override fun configure() {
                    val components = Multibinder.newSetBinder(binder(), LifecycleComponent::class.java)
                    components.addBinding().toInstance(component)
                }
            }
        val injector = Guice.createInjector(RuntimeModule(), featureModule)
        val runtime = injector.getInstance(PluginRuntime::class.java)

        assertSame(runtime, injector.getInstance(PluginRuntime::class.java))
        assertEquals(emptyList<String>(), calls)
        runtime.start()
        runtime.stop()
        assertEquals(listOf("start", "stop"), calls)
    }
}
