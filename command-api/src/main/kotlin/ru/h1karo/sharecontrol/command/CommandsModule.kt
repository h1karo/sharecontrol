// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.MapBinder

/** Provides one root dispatcher and accepts branches bound under lowercase command names. */
class CommandsModule : AbstractModule() {
    override fun configure() {
        MapBinder.newMapBinder(binder(), String::class.java, CommandBranch::class.java)
    }

    @Provides
    @Singleton
    fun provideCommandAuthorizer(): CommandAuthorizer = CommandAuthorizer()

    @Provides
    @Singleton
    @JvmSuppressWildcards
    fun provideRootCommand(branches: Map<String, CommandBranch>): RootCommand = RootCommand(branches)
}
