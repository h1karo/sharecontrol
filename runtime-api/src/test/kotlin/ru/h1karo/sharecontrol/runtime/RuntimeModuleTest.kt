// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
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
    fun resolvesAndStartsContributedComponentsInStageOrder() {
        val calls = mutableListOf<String>()
        val featureModule =
            object : AbstractModule() {
                override fun configure() {
                    binder().bindLifecycle(StartupStage.EXPOSE, Publication::class.java)
                    binder().bindLifecycle(StartupStage.LOAD, Loader::class.java)
                }

                @Provides
                fun providePublication(): Publication = Publication(calls)

                @Provides
                fun provideLoader(): Loader = Loader(calls)
            }
        val injector = Guice.createInjector(RuntimeModule(), featureModule)
        val runtime = injector.getInstance(PluginRuntime::class.java)

        assertSame(runtime, injector.getInstance(PluginRuntime::class.java))
        assertEquals(emptyList<String>(), calls)
        runtime.start()
        runtime.stop()
        assertEquals(
            listOf(
                "resolve loader",
                "start loader",
                "resolve publication",
                "start publication",
                "stop publication",
                "stop loader",
            ),
            calls,
        )
    }

    private class Loader(
        calls: MutableList<String>,
    ) : RecordingComponent("loader", calls)

    private class Publication(
        calls: MutableList<String>,
    ) : RecordingComponent("publication", calls)

    private open class RecordingComponent(
        private val name: String,
        private val calls: MutableList<String>,
    ) : LifecycleComponent {
        init {
            calls += "resolve $name"
        }

        override fun start() {
            calls += "start $name"
        }

        override fun stop() {
            calls += "stop $name"
        }
    }
}
