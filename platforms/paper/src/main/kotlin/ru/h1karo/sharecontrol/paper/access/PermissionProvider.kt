package ru.h1karo.sharecontrol.paper.access

import org.bukkit.command.CommandSender

/** Resolves a platform permission for one sender. */
fun interface PermissionProvider {
    fun hasPermission(
        sender: CommandSender,
        permissionNode: String,
    ): Boolean
}
