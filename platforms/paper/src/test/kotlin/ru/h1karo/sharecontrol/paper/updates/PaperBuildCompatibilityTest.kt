// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.PaperBuildCompatibility

internal class PaperBuildCompatibilityTest {
    @Test
    fun supportsTheTestedPaperBuildAndLaterBuilds() {
        assertNull(PaperBuildCompatibility.rank("273", "272"))
        assertEquals(273, PaperBuildCompatibility.rank("273", "273"))
        assertEquals(273, PaperBuildCompatibility.rank("273", "279"))
        assertNull(PaperBuildCompatibility.rank("280", "279"))
        assertEquals(280, PaperBuildCompatibility.rank("280", "280"))
        assertEquals(280, PaperBuildCompatibility.rank("280", "281"))
    }

    @Test
    fun comparesPaperBuildNumbersNumerically() {
        assertEquals(99, PaperBuildCompatibility.rank("99", "100"))
        assertEquals(100, PaperBuildCompatibility.rank("100", "100"))
        assertNull(PaperBuildCompatibility.rank("100", "99"))
    }

    @Test
    fun rejectsNonCanonicalOrOutOfRangeBuildNumbers() {
        for (invalid in listOf("", "0", "00", "0273", "+273", "-273", "273.0", "2147483648")) {
            assertNull(PaperBuildCompatibility.rank(invalid, "274"))
            assertNull(PaperBuildCompatibility.rank("273", invalid))
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                PaperBuildCompatibility.validateTestedVersion(invalid)
            }
        }
    }

    @Test
    fun acceptsPositiveCanonicalTestedBuildsEvenWhenTheyAreNewerThanTheServer() {
        PaperBuildCompatibility.validateTestedVersion("300")
        assertNull(PaperBuildCompatibility.rank("300", "281"))
    }
}
