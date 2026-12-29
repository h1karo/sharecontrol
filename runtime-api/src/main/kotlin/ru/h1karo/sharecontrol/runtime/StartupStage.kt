// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

/** Startup runs in declaration order. Components within a stage must work in either order. */
enum class StartupStage {
    /** Load and validate the inputs needed for startup. */
    LOAD,

    /** Assemble and validate the command dispatcher and other shared objects. */
    ASSEMBLE,

    /** Register contributed permissions before any listener can check them. */
    REGISTER,

    /** Attach features to the server and start background work. */
    ATTACH,

    /** Publish the plugin's entry points. */
    EXPOSE,
}
