// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.AbstractModule
import com.google.inject.Binder
import com.google.inject.Provider
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder

class RuntimeModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), LifecycleRegistration::class.java)
    }

    @Provides
    @Singleton
    @JvmSuppressWildcards
    internal fun provideRuntime(registrations: Set<LifecycleRegistration>): PluginRuntime = PluginRuntime(registrations)
}

/** Use a lazy component binding so its dependencies are resolved at the selected stage. */
fun Binder.bindLifecycle(
    stage: StartupStage,
    componentType: Class<out LifecycleComponent>,
) {
    val registrations = Multibinder.newSetBinder(this, LifecycleRegistration::class.java)
    registrations.addBinding().toInstance(LifecycleRegistration(stage, getProvider(componentType)))
}

internal class LifecycleRegistration(
    val stage: StartupStage,
    val provider: Provider<out LifecycleComponent>,
)
