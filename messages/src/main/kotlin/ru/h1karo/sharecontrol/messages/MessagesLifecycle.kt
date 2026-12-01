// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import ru.h1karo.sharecontrol.runtime.LifecycleComponent

/** Loads every contributed locale pair before the Paper adapter starts feature lifecycles. */
class MessagesLifecycle internal constructor(
    private val catalogStore: MessageCatalogStore,
) : LifecycleComponent {
    override fun start() = catalogStore.loadAndValidate()

    override fun stop() = Unit
}
