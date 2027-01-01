// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import java.lang.reflect.Proxy

internal class PaperAccessTest {
    private val ordinaryBuild =
        ActionPermission(
            node = "sharecontrol.example.build",
            default = PermissionDefault.EVERYONE,
            allowedSenders = setOf(PermissionSender.PLAYER),
        )
    private val privilegedBypass =
        ActionPermission(
            node = "sharecontrol.example.bypass",
            default = PermissionDefault.OPERATORS,
            allowedSenders = setOf(PermissionSender.PLAYER),
        )

    @Test
    fun resolvesEachActorGrantForTheNamedAction() {
        val grants =
            mapOf(
                "builder" to setOf(ordinaryBuild.node, privilegedBypass.node),
                "visitor" to setOf(ordinaryBuild.node),
            )
        val access =
            access(ordinaryBuild, privilegedBypass) { sender, node ->
                grants[sender.name]?.contains(node) == true
            }

        assertEquals(ActionAccessResult.Allowed, access.check(player("builder"), ordinaryBuild))
        assertEquals(ActionAccessResult.Allowed, access.check(player("builder"), privilegedBypass))
        assertEquals(ActionAccessResult.Allowed, access.check(player("visitor"), ordinaryBuild))
        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED),
            access.check(player("visitor"), privilegedBypass),
        )
    }

    @Test
    fun permissionProviderFailureDeniesTheAction() {
        val failure = IllegalStateException("provider unavailable")
        val access = access(privilegedBypass) { _, _ -> throw failure }

        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE, failure),
            access.check(player("builder"), privilegedBypass),
        )
    }

    @Test
    fun missingGrantIsSilentAndProviderFailuresAreReportedOncePerEnablement() {
        val failure = IllegalStateException("provider unavailable")
        val reports = mutableListOf<Pair<String, RuntimeException>>()
        val provider =
            PermissionProvider { _, node ->
                if (node == ordinaryBuild.node) {
                    false
                } else {
                    throw failure
                }
            }
        val actions = listOf(ordinaryBuild, privilegedBypass).associateBy { it.node }
        val access =
            PaperAccess(provider, actions::get, UpdatePermissions.descriptorPermissions) { node, cause ->
                reports += node to cause
            }
        val sender = player("builder")

        assertFalse(access.checkCommandAndReport(sender, ordinaryBuild.node))
        assertTrue(reports.isEmpty())

        val update = UpdatePermissions.UPDATE_CHECK
        assertFalse(access.checkCommandAndReport(sender, update))
        assertEquals(listOf(update to failure), reports)
        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE, failure),
            access.checkAndReportFailure(sender, privilegedBypass),
        )
        assertEquals(1, reports.size)
    }

    @Test
    fun failedDiagnosticKeepsTheOriginalDenialAndDoesNotRetry() {
        val providerFailure = IllegalStateException("provider")
        val diagnostic = IllegalStateException("handler")
        val provider = PermissionProvider { _, _ -> throw providerFailure }
        val access = PaperAccess(provider, { privilegedBypass }) { _, _ -> throw diagnostic }
        val sender = player("builder")

        repeat(2) {
            val result = access.checkAndReportFailure(sender, privilegedBypass)
            assertEquals(ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE, providerFailure), result)
        }

        assertSame(diagnostic, providerFailure.suppressed.single())
    }

    @Test
    fun disallowedSenderAndUnknownActionDoNotCallTheProvider() {
        var calls = 0
        val access =
            access(privilegedBypass) { _, _ ->
                calls++
                true
            }

        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.SENDER_NOT_ALLOWED),
            access.check(commandSender(), privilegedBypass),
        )
        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.ACTION_NOT_REGISTERED),
            access.check(player("builder"), ordinaryBuild),
        )
        assertFalse(access.checkCommandAndReport(commandSender(), privilegedBypass.node))
        assertFalse(access.checkCommandAndReport(player("builder"), ordinaryBuild.node))
        assertEquals(0, calls)
        assertTrue(access.checkCommandAndReport(player("builder"), privilegedBypass.node))
        assertEquals(1, calls)
    }

    private fun player(name: String): Player =
        proxy(Player::class.java) { methodName ->
            if (methodName == "getName") {
                name
            } else {
                null
            }
        }

    private fun commandSender(): CommandSender = proxy(CommandSender::class.java) { null }

    private fun access(
        vararg actions: ActionPermission,
        provider: PermissionProvider,
    ): PaperAccess = PaperAccess(provider, actions.associateBy { it.node }::get)

    @Suppress("UNCHECKED_CAST")
    private fun <T> proxy(
        type: Class<T>,
        value: (String) -> Any?,
    ): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, arguments ->
            when (method.name) {
                "toString" -> "test ${type.simpleName}"
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === arguments?.firstOrNull()
                else -> value(method.name)
            }
        } as T
}
