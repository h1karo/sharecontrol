// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder

class RuntimeModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), LifecycleComponent::class.java)
    }

    @Provides
    @Singleton
    @JvmSuppressWildcards
    fun provideRuntime(components: Set<LifecycleComponent>): PluginRuntime = PluginRuntime(components)
}
