// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.permissions.Permission
import org.bukkit.plugin.PluginManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import java.lang.reflect.Proxy
import org.bukkit.permissions.PermissionDefault as BukkitPermissionDefault

internal class PermissionLifecycleTest {
    private val players = setOf(PermissionSender.PLAYER)
    private val place = BlockPermissions.PLACE
    private val bypass = BlockPermissions.BYPASS_PROTECTION

    @Test
    fun conflictRollsBackOnlyNewNodesInReverseOrderAndAllowsAnotherEnablement() {
        val existing = operatorAction("sharecontrol.command.inspect")
        val conflict = operatorAction("sharecontrol.example.conflict")
        val descriptor = Permission(existing.node, BukkitPermissionDefault.OP)
        val permissions =
            mutableMapOf(
                existing.node to descriptor,
                conflict.node to Permission(conflict.node, BukkitPermissionDefault.FALSE),
            )
        val removed = mutableListOf<String>()
        val revoked = mutableListOf<String>()
        val registrar = BukkitPermissionRegistrar(manager(permissions, removed)) { revoked += it.name }
        val actions = linkedSetOf(place, existing, bypass, conflict)
        val lifecycle = PermissionLifecycle(registrar, actions)
        actions.clear()

        assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }
        assertEquals(listOf(bypass.node, place.node), removed)
        assertEquals(setOf(existing.node, conflict.node), permissions.keys)
        assertSame(descriptor, permissions[existing.node])
        assertEquals(listOf(place.node), revoked)
        assertNull(lifecycle.findAction(place.node))

        permissions.remove(conflict.node)
        val next = PermissionLifecycle(registrar, linkedSetOf(place, existing, bypass))
        next.start()
        assertEquals(BukkitPermissionDefault.TRUE, permissions[place.node]?.default)
        assertEquals(BukkitPermissionDefault.FALSE, permissions[bypass.node]?.default)
        assertSame(place, next.findAction(place.node))
        next.stop()
        assertNull(next.findAction(place.node))
        assertEquals(mapOf(existing.node to descriptor), permissions)
    }

    @Test
    fun duplicateNodeKeepsItsFailureWhenRollbackAlsoFails() {
        val removed = mutableListOf<String>()
        val removal = IllegalStateException("cannot unregister")
        val registrar =
            PermissionRegistrar { action ->
                AutoCloseable {
                    removed += action.node
                    if (action === bypass) {
                        throw removal
                    }
                }
            }
        val lifecycle = PermissionLifecycle(registrar, linkedSetOf(place, bypass, operatorAction(place.node)))

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertSame(removal, failure.suppressed.single())
        assertEquals(listOf(bypass.node, place.node), removed)
    }

    @Test
    fun rollbackIncludesTheNodePublishedBeforeASubscriberFails() {
        val permissions = mutableMapOf<String, Permission>()
        val removed = mutableListOf<String>()
        val registration = IllegalStateException("subscriber")
        val cleanup = IllegalStateException("recalculate")
        val manager =
            manager(permissions, removed) { permission ->
                if (permission.name == place.node) {
                    throw registration
                }
            }
        val registrar = BukkitPermissionRegistrar(manager) { throw cleanup }
        val lifecycle = PermissionLifecycle(registrar, linkedSetOf(bypass, place))

        val failure = assertThrows(IllegalStateException::class.java) { lifecycle.start() }

        assertSame(registration, failure)
        assertSame(cleanup, failure.suppressed.single())
        assertEquals(listOf(place.node, bypass.node), removed)
        assertTrue(permissions.isEmpty())
    }

    @Test
    fun shutdownLeavesAReplacementPermissionAlone() {
        val permissions = mutableMapOf<String, Permission>()
        val removed = mutableListOf<String>()
        val revoked = mutableListOf<Permission>()
        val registrar = BukkitPermissionRegistrar(manager(permissions, removed)) { revoked += it }
        val lifecycle = PermissionLifecycle(registrar, setOf(place))
        lifecycle.start()

        val original = permissions.getValue(place.node)
        val replacement = Permission(place.node, BukkitPermissionDefault.OP)
        permissions[place.node] = replacement
        lifecycle.stop()

        assertSame(original, revoked.single())
        assertSame(replacement, permissions[place.node])
        assertTrue(removed.isEmpty())
    }

    @Test
    fun shutdownClearsAnOwnedDefaultEvenAfterAnotherPluginRemovedItsName() {
        val permissions = mutableMapOf<String, Permission>()
        val defaults = mutableSetOf<Permission>()
        val manager =
            manager(permissions, mutableListOf(), defaults) { permission ->
                if (permission.default == BukkitPermissionDefault.TRUE) {
                    defaults += permission
                }
            }
        val registrar =
            BukkitPermissionRegistrar(manager) { permission ->
                if (permissions.containsKey(permission.name)) {
                    defaults.remove(permission)
                }
            }
        val lifecycle = PermissionLifecycle(registrar, setOf(place))
        lifecycle.start()
        permissions.remove(place.node)
        assertEquals(1, defaults.size)

        lifecycle.stop()

        assertTrue(defaults.isEmpty())
        assertTrue(permissions.isEmpty())
    }

    private fun operatorAction(node: String) = ActionPermission(node, PermissionDefault.OPERATORS, players)

    private fun manager(
        permissions: MutableMap<String, Permission>,
        removed: MutableList<String>,
        defaults: Set<Permission> = emptySet(),
        afterAdd: (Permission) -> Unit = {},
    ): PluginManager =
        Proxy.newProxyInstance(
            PluginManager::class.java.classLoader,
            arrayOf(PluginManager::class.java),
        ) { _, method, arguments ->
            val argument = arguments?.singleOrNull()
            when (method.name) {
                "getDefaultPermissions" -> {
                    defaults
                }

                "getPermission" -> {
                    permissions[argument as String]
                }

                "addPermission" -> {
                    val permission = argument as Permission
                    permissions[permission.name] = permission
                    afterAdd(permission)
                }

                "removePermission" -> {
                    removed += argument as String
                    permissions.remove(argument)
                }

                else -> {
                    error(method.name)
                }
            }
        } as PluginManager
}
