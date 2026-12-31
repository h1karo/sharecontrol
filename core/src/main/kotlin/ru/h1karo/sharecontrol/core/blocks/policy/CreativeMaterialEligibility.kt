// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.policy

sealed interface CreativeMaterialEligibility {
    /** Why a material cannot be admitted as a Creative-origin block. */
    enum class CreativeMaterialDenialReason {
        UNVERIFIED_MATERIAL,
        NOT_CONFIGURED,
    }

    data class Allowed(
        val material: CreativeBlockMaterial,
    ) : CreativeMaterialEligibility

    data class Denied(
        val reason: CreativeMaterialDenialReason,
    ) : CreativeMaterialEligibility
}
