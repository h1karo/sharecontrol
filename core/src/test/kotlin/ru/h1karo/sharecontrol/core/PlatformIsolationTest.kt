// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class PlatformIsolationTest {
    @Test
    fun paperApiIsNotAvailableToCore() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("org.bukkit.Bukkit", false, javaClass.classLoader)
        }
    }
}
