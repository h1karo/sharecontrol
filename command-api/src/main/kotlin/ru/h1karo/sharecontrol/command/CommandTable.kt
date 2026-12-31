// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import java.util.Collections

/** Owns the ordered branch snapshot used for dispatch, usage and suggestions. */
class CommandTable<B : Any>(
    branches: Map<String, B>,
) {
    private val branches = Collections.unmodifiableMap(LinkedHashMap(branches))
    val branchNames: Set<String>
        get() = branches.keys

    init {
        for (name in branchNames) {
            require(name.isNotEmpty() && name == name.lowercase() && name.none(Char::isWhitespace)) {
                "Command branch name '$name' must be a non-empty lowercase token without whitespace"
            }
        }
    }

    fun findBranch(name: String): B? = branches[name.lowercase()]
}
