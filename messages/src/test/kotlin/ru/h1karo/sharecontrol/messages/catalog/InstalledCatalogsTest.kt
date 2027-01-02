// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.catalog.properties.readInstalledCatalog
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.maintenance.LocaleApprovalScope
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.maintenance.report.reportLines
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Logger

internal class InstalledCatalogsTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun exportsFullKeysInStableOrderAndPreservesExistingFilesAcrossUpgrade() {
        val installed = store(secondDomain).installAndLoad(directory, LocaleSettings())
        val localeFiles =
            Files.list(directory.resolve("locales")).use { files ->
                files.map { it.fileName.toString() }.toList()
            }

        assertEquals(setOf("en.properties", "ru.properties"), localeFiles.toSet())
        assertEquals("Packaged usage", installed.template(Message("installed", "usage"), null))
        assertEquals("Second usage", installed.template(Message("second", "usage"), null))
        assertTrue(installed.diagnostics.isEmpty())

        val english = directory.resolve("locales/en.properties")
        val englishKeys = readInstalledCatalog(english).entries.map { it.key }
        assertEquals(
            listOf("installed.coded", "installed.denied", "installed.usage", "installed.version", "second.usage"),
            englishKeys,
        )

        val newDirectory = installOlderCatalogs()
        val oldEnglish = newDirectory.resolve("locales/en.properties")
        val oldRussian = newDirectory.resolve("locales/ru.properties")
        val edited = Files.readAllBytes(oldEnglish)

        val upgraded = store(secondDomain).installAndLoad(newDirectory, LocaleSettings())

        assertArrayEquals(edited, Files.readAllBytes(oldEnglish))
        assertEquals(0L, Files.size(oldRussian))
        assertTrue(upgraded.diagnostics.any { it.path == oldEnglish && it.key == "second.usage" })
        assertTrue(upgraded.diagnostics.any { it.path == oldRussian && it.key == "installed.usage" })
        assertEquals("Edited usage", upgraded.template(Message("installed", "usage"), null))
    }

    private fun installOlderCatalogs(): Path {
        val newDirectory = Files.createDirectory(directory.resolve("old"))
        store().installAndLoad(newDirectory, LocaleSettings())
        val oldEnglish = newDirectory.resolve("locales/en.properties")
        val oldRussian = newDirectory.resolve("locales/ru.properties")
        val edited = Files.readString(oldEnglish).replace("Packaged usage", "Edited usage").toByteArray()
        Files.write(oldEnglish, edited)
        Files.write(oldRussian, byteArrayOf())
        return newDirectory
    }

    @Test
    fun usesPackagedTranslationWhenShippedExportFailsWithoutHardLinks() {
        val store = store()
        val russian = Locale.forLanguageTag("ru")
        val settings = LocaleSettings(console = russian, default = russian)
        val usage = Message("installed", "usage")

        FileSystems.newFileSystem(directory.resolve("locales.zip"), mapOf("create" to "true")).use { zip ->
            val data = zip.getPath("/ShareControl")
            val locales = data.resolve("locales")
            val snapshot = store.installAndLoad(data, settings)

            assertEquals("Синтаксис", snapshot.template(usage, null))
            assertEquals("Синтаксис", snapshot.template(usage, Locale.GERMAN))
            assertEquals(setOf("en", "ru"), snapshot.diagnostics.map { it.locale }.toSet())
            assertTrue(snapshot.diagnostics.all { it.reason.contains("hard-link support") })
            assertFalse(Files.exists(locales.resolve("en.properties")))
            assertFalse(Files.exists(locales.resolve("ru.properties")))
            assertEquals(0L, Files.list(locales).use { it.count() })
        }
    }

    @Test
    fun exportsCompleteRegionalCatalogUsingPackagedEnglishForOmissions() {
        val store = store(secondDomain, regional = true)
        val snapshot = store.installAndLoad(directory, LocaleSettings())
        val britishEnglish = readInstalledCatalog(directory.resolve("locales/en-GB.properties"))
        val entries = britishEnglish.entries.associate { it.key to it.value }

        assertEquals("Regional usage", entries["installed.usage"])
        assertEquals("Packaged version", entries["installed.version"])
        assertEquals("Second usage", entries["second.usage"])
        assertTrue(snapshot.diagnostics.isEmpty())
    }

    @Test
    fun selectsInstalledLocaleThenUsesPackagedEnglishForDefectiveEntries() {
        val store = store()
        val spanish = Locale.forLanguageTag("es")
        val mexican = Locale.forLanguageTag("es-MX")
        val russian = Locale.forLanguageTag("ru")
        installMixedTranslations(store)

        val auto = store.loadInstalled(directory, LocaleSettings(default = russian))
        val forceSettings = LocaleSettings(default = spanish, mode = LocaleSettings.Mode.FORCE)
        val force = store.loadInstalled(directory, forceSettings)
        val messages = MessageService { auto }
        val usage = Message("installed", "usage")
        val coded = Message("installed", "coded", mapOf("user" to "&a \u00a7a {literal}"))

        assertEquals("Edited usage", messages.resolve(usage, null).plainText())
        assertEquals("Uso regional", messages.resolve(usage, mexican).plainText())
        assertEquals("Uso", messages.resolve(usage, Locale.forLanguageTag("es-AR")).plainText())
        assertEquals("Синтаксис", messages.resolve(usage, Locale.GERMAN).plainText())
        assertEquals("Синтаксис", messages.resolve(usage, Locale.ROOT).plainText())
        assertEquals("Edited usage", messages.resolve(usage.copy(channel = Message.Channel.LOG), mexican).plainText())
        assertEquals("Packaged &a §a {literal}", messages.resolve(coded, spanish).plainText())
        assertEquals("Packaged denial", auto.template(Message("installed", "denied"), spanish))
        assertEquals("Packaged version", auto.template(Message("installed", "version"), spanish))
        assertEquals("Uso", force.template(usage, russian))
        assertEquals("Edited usage", force.template(usage, null))

        val problems = auto.diagnostics.filter { it.locale == "es" }.associate { it.key to it.reason }
        assertEquals(
            setOf("installed.coded", "installed.denied", "installed.version", "installed.obsolete"),
            problems.keys,
        )
        assertTrue(problems.getValue("installed.coded").contains("missing=[user], extra=[player]"))
        assertTrue(problems.getValue("installed.denied").contains("Malformed"))
        assertEquals("Duplicate full key", problems.getValue("installed.version"))
        assertEquals("This message does not exist in this version.", problems.getValue("installed.obsolete"))
    }

    private fun installMixedTranslations(store: MessageCatalogStore) {
        store.installAndLoad(directory, LocaleSettings())
        Files.writeString(
            directory.resolve("locales/en.properties"),
            "installed.coded=Edited English {user}\ninstalled.usage=Edited usage",
        )
        Files.writeString(
            directory.resolve("locales/es.properties"),
            """
            installed.usage=Uso
            installed.coded=Incorrect {player}
            installed.denied=Broken \uQQQQ
            installed.version=One
            installed.vers\u0069on=Two
            installed.obsolete=Ignored
            """.trimIndent(),
        )
        Files.writeString(directory.resolve("locales/es-MX.properties"), "installed.usage=Uso regional")
    }

    @Test
    fun usesPackagedEnglishForUnreadableFileAndUnmatchedConfiguredLocale() {
        val store = store(secondDomain)
        val spanish = Locale.forLanguageTag("es")
        val mexican = Locale.forLanguageTag("es-MX")
        store.installAndLoad(directory, LocaleSettings())
        val unreadable = directory.resolve("locales/es.properties")
        Files.write(unreadable, byteArrayOf(0xff.toByte()))
        Files.writeString(directory.resolve("locales/es-MX.properties"), "installed.usage=Uso regional")
        Files.writeString(directory.resolve("locales/en.properties"), "installed.usage=Edited usage")

        val settings = LocaleSettings(console = Locale.forLanguageTag("no"), default = mexican)
        val snapshot = store.installAndLoad(directory, settings)
        val usage = Message("installed", "usage")

        assertEquals("Packaged usage", snapshot.template(usage, null))
        assertEquals("Packaged usage", snapshot.template(usage, spanish))
        assertEquals("Second usage", snapshot.template(Message("second", "usage"), spanish))
        assertEquals("Uso regional", snapshot.template(usage, mexican))
        assertEquals("Uso regional", snapshot.template(usage, Locale.JAPANESE))
        assertEquals(1, snapshot.diagnostics.count { it.path == unreadable && it.key == null })
        assertTrue(snapshot.diagnostics.any { it.locale == "no" && it.key == "locale.console" })
        assertArrayEquals(byteArrayOf(0xff.toByte()), Files.readAllBytes(unreadable))
    }

    private val secondDomain = MessageDomain("second", javaClass, mapOf("usage" to emptySet()))

    @Test
    fun maintenanceAndReloadShareTheSameMixedCaseCatalog() {
        val store = store()
        val locales = Files.createDirectories(directory.resolve("locales"))
        val path = Files.writeString(locales.resolve("fr.PROPERTIES"), "installed.usage=Aide\n")
        val service = LocaleMaintenance(directory, store.reference(), Logger.getAnonymousLogger())
        service.recordStartedReference()
        val settings = LocaleSettings(console = Locale.FRENCH, default = Locale.FRENCH)
        val usage = Message("installed", "usage")

        val startup = store.installAndLoad(directory, settings)
        assertEquals("Aide", startup.template(usage, null))
        assertTrue(reportLines(service.check("fr")).any { it.arguments["path"] == path.toString() })
        Files.writeString(path, "installed.usage=Aide modifiée\n")
        val approval = reportLines(service.approve("fr", LocaleApprovalScope.Key("installed.usage")))
        assertEquals("1", approval.last().arguments["count"])
        assertEquals("3", reportLines(service.sync("fr")).single().arguments["added"])
        assertEquals(listOf(path), installedCatalogPaths(locales)["fr"])
        assertEquals("Aide", startup.template(usage, null))

        val reload = store.loadInstalled(directory, settings)
        assertTrue(reload.diagnostics.isEmpty())
        assertEquals("Aide modifiée", reload.template(usage, Locale.GERMAN))
        assertEquals("Aide modifiée", reload.template(usage, null))
    }

    private fun installDuplicateTranslations(): Path {
        val path = Files.createDirectories(directory.resolve("locales")).resolve("es.properties")
        Files.writeString(
            path,
            """
            installed.coded=Hola {user}
            installed.coded=Hola {wrong}
            installed.coded=Otro {wrong}
            installed.usage=Uso
            installed.version=Uno
            installed.version=\uZZZZ
            installed.denied=No
            """.trimIndent(),
        )
        return path
    }

    @Test
    fun duplicateTranslationsKeepDistinctProblemsAndCannotBeApproved() {
        val store = store()
        val path = installDuplicateTranslations()
        val spanish = Locale.forLanguageTag("es")
        val settings = LocaleSettings(console = spanish, default = spanish)
        val snapshot = store.loadInstalled(directory, settings)
        val problems = snapshot.diagnostics.map { it.reason }
        assertEquals(4, problems.size)
        assertEquals(2, problems.count { it == "Duplicate full key" })
        assertEquals(1, problems.count { it.contains("missing=[user], extra=[wrong]") })
        assertEquals(1, problems.count { it.contains("Malformed") })
        val coded = Message("installed", "coded", mapOf("user" to "Alex"))
        assertEquals("Packaged Alex", MessageService { snapshot }.resolve(coded, null).plainText())
        assertEquals("Uso", snapshot.template(Message("installed", "usage"), null))

        val service = LocaleMaintenance(directory, store.reference(), Logger.getAnonymousLogger())
        service.recordStartedReference()
        val history = directory.resolve("locale-history.properties")
        val before = Files.readAllBytes(history)
        val findings = reportLines(service.check("es")).filter { it.key == "duplicate" || it.key == "invalid-entry" }
        assertEquals(4, findings.size)
        assertTrue(findings.all { it.arguments["path"] == path.toString() })
        val single = reportLines(service.approve("es", LocaleApprovalScope.Key("installed.coded")))
        assertEquals("0", single.last().arguments["count"])
        assertEquals("2", single.last().arguments["diagnostics"])

        for (scope in listOf(LocaleApprovalScope.Domain("installed"), LocaleApprovalScope.All)) {
            val result = reportLines(service.approve("es", scope))
            assertEquals(findings, result.dropLast(1))
            assertEquals("0", result.last().arguments["count"])
            assertEquals("4", result.last().arguments["diagnostics"])
        }

        assertArrayEquals(before, Files.readAllBytes(history))
    }

    @Test
    fun rediscoveryHonorsConcurrentCreationAndMalformedFilesEvenAfterExportFailure() {
        val domain = MessageDomain("installed", javaClass, contracts)
        val store =
            MessageCatalogStore(setOf(domain)) { path, source ->
                if (path.fileName.toString() == "ru.properties") {
                    Files.write(path, byteArrayOf(0xff.toByte()))
                    throw IOException("Export interrupted")
                }

                Files.writeString(path, "installed.usage=Owner")
                publishLocaleFile(path, original = null, updated = source)
            }
        val russian = Locale.forLanguageTag("ru")
        val snapshot = store.installAndLoad(directory, LocaleSettings(console = russian))
        val usage = Message("installed", "usage")

        assertEquals("Owner", snapshot.template(usage, Locale.ENGLISH))
        assertEquals("Packaged usage", snapshot.template(usage, null))
        assertArrayEquals(byteArrayOf(0xff.toByte()), Files.readAllBytes(directory.resolve("locales/ru.properties")))
        val diagnostics = snapshot.diagnostics
        assertTrue(diagnostics.first().reason.contains("Export interrupted"))
        assertEquals("en", diagnostics[1].locale)
        assertTrue(diagnostics.last().reason.contains("Cannot read catalog"))
    }

    private val contracts =
        mapOf(
            "coded" to setOf("user"),
            "denied" to emptySet(),
            "usage" to emptySet(),
            "version" to emptySet(),
        )

    private fun store(
        vararg additionalDomains: MessageDomain,
        regional: Boolean = false,
    ): MessageCatalogStore {
        val regionalLocales = if (regional) setOf("en-GB") else emptySet()
        val installed = MessageDomain("installed", javaClass, contracts, regionalLocales)
        return MessageCatalogStore(additionalDomains.toSet() + installed)
    }
}
