// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import com.google.inject.Guice
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.updates.GitHubReleaseClient

internal class UpdatesModuleTest {
    @Test
    fun providesOneClientInstanceForTheInjector() {
        val injector = Guice.createInjector(UpdatesModule())
        val first = injector.getInstance(GitHubReleaseClient::class.java)
        val second = injector.getInstance(GitHubReleaseClient::class.java)

        assertSame(first, second)
    }
}
