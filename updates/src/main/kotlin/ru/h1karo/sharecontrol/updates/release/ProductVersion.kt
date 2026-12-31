// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

import java.math.BigInteger

internal class ProductVersion private constructor(
    private val major: BigInteger,
    private val minor: BigInteger,
    private val patch: BigInteger,
    private val prerelease: List<String>,
) : Comparable<ProductVersion> {
    val stable get() = prerelease.isEmpty()

    override fun compareTo(other: ProductVersion): Int {
        val core = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { it.stable })
        if (core != 0) {
            return core
        }

        val differences = prerelease.zip(other.prerelease, ::compareIdentifier)
        return differences.firstOrNull { it != 0 } ?: prerelease.size.compareTo(other.prerelease.size)
    }

    private fun compareIdentifier(
        left: String,
        right: String,
    ): Int {
        val leftNumber = left.toBigIntegerOrNull()?.takeIf { left.all(Char::isDigit) }
        val rightNumber = right.toBigIntegerOrNull()?.takeIf { right.all(Char::isDigit) }
        return when {
            leftNumber == null && rightNumber == null -> left.compareTo(right)
            leftNumber == null -> 1
            rightNumber == null -> -1
            else -> leftNumber.compareTo(rightNumber)
        }
    }

    companion object {
        private const val NUMBER = "(0|[1-9][0-9]*)"
        private const val IDS = """[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*"""
        private val syntax = Regex("""$NUMBER\.$NUMBER\.$NUMBER(?:-($IDS))?(?:\+$IDS)?""")

        fun parse(text: String): ProductVersion {
            val match = requireNotNull(syntax.matchEntire(text)) { "Invalid semantic version: $text" }
            val (major, minor, patch, suffix) = match.destructured
            val ids = if (suffix.isEmpty()) emptyList() else suffix.split('.')
            require(ids.none { it.length > 1 && it.startsWith('0') && it.all(Char::isDigit) }) {
                "Invalid numeric prerelease identifier: $text"
            }

            return ProductVersion(
                major = major.toBigInteger(),
                minor = minor.toBigInteger(),
                patch = patch.toBigInteger(),
                prerelease = ids,
            )
        }
    }
}
