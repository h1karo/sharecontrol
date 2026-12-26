// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.IllformedLocaleException
import java.util.Locale

internal fun installedCatalogPath(
    directory: Path,
    locale: Locale,
): Path {
    val paths = installedCatalogPaths(directory)[locale.toLocaleKey()].orEmpty()
    return paths.firstOrNull() ?: directory.resolve("${locale.toLanguageTag()}.properties")
}

/** Order variants consistently so the loader and administration commands select the same physical file. */
internal fun installedCatalogPaths(directory: Path): Map<String, List<Path>> {
    val files =
        try {
            Files.list(directory).use { it.toList() }
        } catch (_: NoSuchFileException) {
            return emptyMap()
        } catch (failure: UncheckedIOException) {
            throw failure.cause ?: failure
        }

    val pathsByLocale =
        files
            .mapNotNull { path -> localeOf(path)?.let { it to path } }
            .sortedWith(
                compareBy(
                    { (locale, path) -> path.fileName.toString() != "${locale.toLanguageTag()}.properties" },
                    { (_, path) -> path.fileName.toString() },
                ),
            )
    return pathsByLocale.groupBy({ (locale, _) -> locale.toLocaleKey() }, { (_, path) -> path })
}

private fun localeOf(path: Path): Locale? {
    val name = path.fileName.toString()
    val suffix = ".properties"
    return if (name.endsWith(suffix, ignoreCase = true)) parseLocaleTag(name.dropLast(suffix.length)) else null
}

/** A supported input is a well-formed tag with an actual language. Underscores are accepted as separators. */
fun parseLocaleTag(tag: String): Locale? =
    try {
        Locale
            .Builder()
            .setLanguageTag(tag.replace('_', '-'))
            .build()
            .takeIf { it.language.isNotEmpty() }
    } catch (_: IllformedLocaleException) {
        null
    }
