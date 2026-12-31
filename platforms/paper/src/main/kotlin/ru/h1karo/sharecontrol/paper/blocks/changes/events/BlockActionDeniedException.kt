// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.events

import ru.h1karo.sharecontrol.messages.Message

/** Expected refusal. A null notice means the event must be vetoed silently. */
internal class BlockActionDeniedException(
    val notice: Message? = null,
) : RuntimeException("Block action denied")
