// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.updates.GitHubReleaseClient

/** Supplies the update-selection client to the plugin's shared injector. */
class UpdatesModule : AbstractModule() {
    @Provides
    @Singleton
    fun provideGitHubReleaseClient(): GitHubReleaseClient = GitHubReleaseClient()
}
