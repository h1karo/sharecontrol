// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ProductVersionTest {
    @Test
    fun ordersNumericComponentsAndPrereleaseIdentifiersBySemVerPrecedence() {
        val versions =
            listOf(
                "1.2.9",
                "1.2.10-alpha.2",
                "1.2.10-alpha.11",
                "1.2.10-alpha.rc",
                "1.2.10",
                "1.2.1000000000000000000000000",
            ).map(ProductVersion::parse)

        val ordered = versions.zipWithNext().all { (lower, higher) -> lower < higher }
        val versionWithBuildMetadata = ProductVersion.parse("1.2.10+paper.9")
        val versionWithoutBuildMetadata = ProductVersion.parse("1.2.10")

        assertTrue(ordered)
        assertEquals(0, versionWithBuildMetadata.compareTo(versionWithoutBuildMetadata))
    }

    @Test
    fun rejectsLeadingZeroesInNumericComponentsAndPrereleaseIdentifiers() {
        for (invalid in listOf("1.02.3", "1.2.3-rc.01")) {
            assertThrows(IllegalArgumentException::class.java) {
                ProductVersion.parse(invalid)
            }
        }
    }
}
