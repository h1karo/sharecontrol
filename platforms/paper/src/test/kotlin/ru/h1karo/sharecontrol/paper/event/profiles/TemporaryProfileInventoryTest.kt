// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.inventory.AnvilInventory
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryProfileInventory
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.hasTemporaryProfileSlots
import java.lang.reflect.Proxy

internal class TemporaryProfileInventoryTest {
    @Test
    fun keepsTheResultOutsideTheOwnedInputs() {
        val first = occupiedStack()
        val second = occupiedStack()
        val result = occupiedStack()
        val contents = arrayOf<ItemStack?>(first, second, result)
        val top =
            proxy(AnvilInventory::class.java) { method, arguments ->
                when (method) {
                    "getItem" -> contents[arguments[0] as Int]
                    "setItem" -> contents[arguments[0] as Int] = arguments[1] as ItemStack?
                    else -> error("Unexpected anvil operation: $method")
                }
            }
        val temporary = TemporaryProfileInventory.capture(view(top, null) { })

        assertEquals(2, temporary.items.size)
        assertSame(first, temporary.items[0])
        assertSame(second, temporary.items[1])
        temporary.clearAnd { }

        assertNull(contents[0])
        assertNull(contents[1])
        assertSame(result, contents[2])
    }

    @Test
    fun detectsAnInputAddedToAnInitiallyEmptySlotDuringClearing() {
        val result = occupiedStack()
        val added = occupiedStack()
        val contents = arrayOf<ItemStack?>(occupiedStack(), null, result)
        val top =
            proxy(AnvilInventory::class.java) { method, arguments ->
                when (method) {
                    "getItem" -> {
                        contents[arguments[0] as Int]
                    }

                    "setItem" -> {
                        contents[arguments[0] as Int] = arguments[1] as ItemStack?
                        contents[1] = added
                    }

                    else -> {
                        error("Unexpected anvil operation: $method")
                    }
                }
            }
        val temporary = TemporaryProfileInventory.capture(view(top, null) { })
        temporary.clearAnd { }

        assertTrue(temporary.hasLiveInputs())
        assertSame(added, contents[1])
        contents[1] = null
        assertFalse(temporary.hasLiveInputs())
        assertSame(result, contents[2])
    }

    @Test
    fun neverReadsOrClearsSlotsInGenericTopInventory() {
        val cursor = occupiedStack()
        val top = proxy(Inventory::class.java) { method, _ -> error("Unexpected shared inventory operation: $method") }
        var cleared = false
        val temporary = TemporaryProfileInventory.capture(view(top, cursor) { cleared = true })

        assertFalse(top.hasTemporaryProfileSlots())
        assertSame(cursor, temporary.items.single())
        assertFalse(cleared)
        temporary.clearAnd { }
        assertTrue(cleared)
    }

    @Test
    fun restoresTheInputsIfTheStoreRejectsTheTransfer() {
        val first = occupiedStack()
        val second = occupiedStack()
        val contents = arrayOf<ItemStack?>(first, second)
        val top =
            proxy(AnvilInventory::class.java) { method, arguments ->
                when (method) {
                    "getItem" -> contents[arguments[0] as Int]
                    "setItem" -> contents[arguments[0] as Int] = arguments[1] as ItemStack?
                    else -> error("Unexpected anvil operation: $method")
                }
            }
        val temporary = TemporaryProfileInventory.capture(view(top, null) { })

        assertThrows(IllegalStateException::class.java) {
            temporary.clearAnd { error("Storage unavailable") }
        }

        assertSame(first, contents[0])
        assertSame(second, contents[1])
    }

    @Test
    fun reentrantCloseDrainsRemainingInputsBeforeTheNativeReturn() {
        val result = occupiedStack()
        val first = occupiedStack()
        val second = occupiedStack()
        val contents = arrayOf<ItemStack?>(result, first, second)
        var stored = 0
        lateinit var temporary: TemporaryProfileInventory
        val top =
            proxy(CraftingInventory::class.java) { method, arguments ->
                when (method) {
                    "getMatrix" -> {
                        contents.copyOfRange(1, contents.size)
                    }

                    "getItem" -> {
                        contents[arguments[0] as Int]
                    }

                    "setItem" -> {
                        val slot = arguments[0] as Int
                        contents[slot] = arguments[1] as ItemStack?
                        if (slot == 1) {
                            temporary.clearRemaining()
                            assertNull(contents[2])
                            assertEquals(0, stored)
                        }
                    }

                    else -> {
                        error("Unexpected crafting operation: $method")
                    }
                }
            }
        temporary = TemporaryProfileInventory.capture(view(top, null) { })
        temporary.clearAnd { stored = temporary.items.size }

        assertEquals(2, stored)
        assertSame(result, contents[0])
        assertNull(contents[1])
        assertNull(contents[2])
    }

    @Test
    fun interruptedCloseArchivesOnlyTheClearedPrefixWhenTheViewIsGone() {
        verifyInterruptedClose(viewOpen = false)
    }

    @Test
    fun interruptedCloseKeepsTheReplacementInAnOpenView() {
        verifyInterruptedClose(viewOpen = true)
    }

    private fun verifyInterruptedClose(viewOpen: Boolean) {
        val first = occupiedStack()
        val replacement = occupiedStack().takeIf { viewOpen }
        val contents = arrayOf<ItemStack?>(null, first, occupiedStack())
        var archived = emptyList<ItemStack>()
        lateinit var temporary: TemporaryProfileInventory
        val top =
            proxy(CraftingInventory::class.java) { method, arguments ->
                when (method) {
                    "getMatrix" -> {
                        contents.copyOfRange(1, contents.size)
                    }

                    "getItem" -> {
                        contents[arguments[0] as Int]
                    }

                    "setItem" -> {
                        contents[arguments[0] as Int] = arguments[1] as ItemStack?
                        contents[1] = replacement
                        contents[2] = null
                        temporary.clearRemaining()
                    }

                    else -> {
                        error("Unexpected crafting operation: $method")
                    }
                }
            }
        temporary = TemporaryProfileInventory.capture(view(top, null) { })
        assertThrows(IllegalStateException::class.java) {
            temporary.clearAnd(canRestore = { viewOpen }, preserve = { archived = it }) {
                error("Unexpected automatic transfer")
            }
        }
        assertSame(first, archived.single())
        assertSame(replacement, contents[1])
    }

    @Test
    fun aRefilledSlotCannotAlsoEnterTheAutomaticQueue() {
        verifyChangedWrite(refillOnClear = true)
    }

    @Test
    fun archivesTheOriginalIfAnotherListenerReplacesTheRestoredStack() {
        verifyChangedWrite(refillOnClear = false)
    }

    private fun verifyChangedWrite(refillOnClear: Boolean) {
        val first = occupiedStack()
        val replacement = if (refillOnClear) first else occupiedStack()
        var live: ItemStack? = first
        var archived = emptyList<ItemStack>()
        val top =
            proxy(AnvilInventory::class.java) { method, arguments ->
                when (method) {
                    "getItem" -> live.takeIf { arguments[0] == 0 }
                    "setItem" -> live = replacement.takeIf { refillOnClear || arguments[1] != null }
                    else -> error("Unexpected anvil operation: $method")
                }
            }
        val temporary = TemporaryProfileInventory.capture(view(top, null) { })
        assertThrows(IllegalStateException::class.java) {
            temporary.clearAnd(preserve = { archived = it }) {
                assertFalse(refillOnClear)
                error("Storage unavailable")
            }
        }
        assertSame(first, archived.single())
        assertSame(replacement, live)
    }

    private fun occupiedStack(): ItemStack =
        object : ItemStack() {
            override fun clone(): ItemStack = this

            override fun isEmpty(): Boolean = false
        }

    private fun view(
        top: Inventory,
        cursor: ItemStack?,
        clearCursor: () -> Unit,
    ): InventoryView {
        var held = cursor
        return proxy(InventoryView::class.java) { method, arguments ->
            when (method) {
                "getTopInventory" -> {
                    top
                }

                "getCursor" -> {
                    held
                }

                "setCursor" -> {
                    assertNull(arguments.single())
                    held = null
                    clearCursor()
                }

                else -> {
                    error("Unexpected view operation: $method")
                }
            }
        }
    }

    private fun <T> proxy(
        type: Class<T>,
        operation: (String, Array<out Any?>) -> Any?,
    ): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
                operation(method.name, arguments ?: emptyArray())
            },
        )
}
