// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.history.warnHistory
import ru.h1karo.sharecontrol.runtime.StartupCompletion
import java.io.IOException
import java.util.logging.Logger

/** Reference history is advisory. An I/O failure leaves the running catalog usable. */
class LocaleStartupCompletion(
    private val maintenance: LocaleMaintenance,
    private val logger: Logger,
) : StartupCompletion {
    override fun onStarted() {
        try {
            maintenance.recordStartedReference()
        } catch (failure: IOException) {
            logger.warnHistory("Cannot record the started English message reference.", failure)
        }
    }
}
