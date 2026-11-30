package ru.h1karo.sharecontrol.paper.access

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.permissions.Permission
import org.bukkit.plugin.PluginManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.PermissionDefault
import ru.h1karo.sharecontrol.core.access.PermissionSender
import java.lang.reflect.Proxy
import org.bukkit.permissions.PermissionDefault as BukkitPermissionDefault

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
        val access = access(PermissionProvider { sender, node -> grants[sender.name]?.contains(node) == true })
        access.register(ordinaryBuild)
        access.register(privilegedBypass)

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
        val access = access(PermissionProvider { _, _ -> error("provider unavailable") })
        access.register(privilegedBypass)

        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE),
            access.check(player("builder"), privilegedBypass),
        )
    }

    @Test
    fun disallowedSenderAndUnknownActionDoNotCallTheProvider() {
        var calls = 0
        val access =
            access(
                PermissionProvider { _, _ ->
                    calls++
                    true
                },
            )
        access.register(privilegedBypass)

        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.SENDER_NOT_ALLOWED),
            access.check(commandSender(), privilegedBypass),
        )
        assertEquals(
            ActionAccessResult.Denied(AccessDenialReason.ACTION_NOT_REGISTERED),
            access.check(player("builder"), ordinaryBuild),
        )
        assertEquals(0, calls)
    }

    @Test
    fun rejectsDuplicateActionRegistration() {
        val access = access(PermissionProvider { _, _ -> true })
        access.register(privilegedBypass)

        assertThrows(IllegalArgumentException::class.java) { access.register(privilegedBypass) }
    }

    @Test
    fun registersDeclaredDefaultAndRemovesOnlyPermissionCreatedByTheService() {
        var permission: Permission? = null
        var removedNode: String? = null
        val pluginManager =
            Proxy.newProxyInstance(
                PluginManager::class.java.classLoader,
                arrayOf(PluginManager::class.java),
            ) { _, method, arguments ->
                when (method.name) {
                    "getPermission" -> permission
                    "addPermission" -> permission = arguments?.firstOrNull() as Permission
                    "removePermission" -> removedNode = arguments?.firstOrNull() as String
                    else -> null
                }
            } as PluginManager
        val access =
            PaperAccess(
                PermissionProvider { _, _ -> true },
                BukkitPermissionRegistrar(pluginManager),
            )

        access.register(ordinaryBuild)
        access.close()

        assertEquals(BukkitPermissionDefault.TRUE, permission?.default)
        assertEquals(ordinaryBuild.node, removedNode)
    }

    private fun player(name: String): Player =
        proxy(Player::class.java) { methodName ->
            if (methodName == "getName") name else null
        }

    private fun commandSender(): CommandSender = proxy(CommandSender::class.java) { null }

    private fun access(provider: PermissionProvider): PaperAccess = PaperAccess(provider, TestRegistrar())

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

private class TestRegistrar : PermissionRegistrar {
    private val actions = mutableSetOf<String>()

    override fun register(action: ActionPermission) {
        actions += action.node
    }

    override fun unregister(permissionNode: String) {
        actions -= permissionNode
    }
}
