// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class PaperBuildCompatibilityTest {
    @Test
    fun supportsTheTestedPaperBuildAndLaterBuilds() {
        assertTrue(PaperBuildCompatibility.matches("273", "273"))
        assertTrue(PaperBuildCompatibility.matches("273", "274"))
        assertFalse(PaperBuildCompatibility.matches("274", "273"))
    }

    @Test
    fun comparesPaperBuildNumbersNumerically() {
        assertTrue(PaperBuildCompatibility.matches("99", "100"))
        assertFalse(PaperBuildCompatibility.matches("100", "99"))
    }

    @Test
    fun rejectsNonCanonicalOrOutOfRangeBuildNumbers() {
        for (invalid in listOf("", "0", "00", "0273", "+273", "-273", "273.0", "2147483648")) {
            assertFalse(PaperBuildCompatibility.matches(invalid, "274"))
            assertFalse(PaperBuildCompatibility.matches("273", invalid))
        }
    }
}
