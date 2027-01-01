// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import java.util.Collections

internal class LocaleMetadata(
    val current: ReferenceSnapshot,
    val previous: ReferenceSnapshot? = null,
    reviewFrom: Map<String, ReferenceTemplate> = emptyMap(),
    removed: Map<String, ReferenceTemplate> = emptyMap(),
    approvals: Map<String, String> = emptyMap(),
) {
    val reviewFrom: Map<String, ReferenceTemplate> = Collections.unmodifiableMap(LinkedHashMap(reviewFrom))
    val removed: Map<String, ReferenceTemplate> = Collections.unmodifiableMap(LinkedHashMap(removed))
    val approvals: Map<String, String> = Collections.unmodifiableMap(LinkedHashMap(approvals))

    fun copy(
        current: ReferenceSnapshot = this.current,
        previous: ReferenceSnapshot? = this.previous,
        reviewFrom: Map<String, ReferenceTemplate> = this.reviewFrom,
        removed: Map<String, ReferenceTemplate> = this.removed,
        approvals: Map<String, String> = this.approvals,
    ): LocaleMetadata =
        LocaleMetadata(
            current = current,
            previous = previous,
            reviewFrom = reviewFrom,
            removed = removed,
            approvals = approvals,
        )

    override fun equals(other: Any?): Boolean {
        if (other !is LocaleMetadata || current != other.current || previous != other.previous) {
            return false
        }

        return reviewFrom == other.reviewFrom && removed == other.removed && approvals == other.approvals
    }

    override fun hashCode(): Int {
        var result = current.hashCode()
        result = 31 * result + previous.hashCode()
        result = 31 * result + reviewFrom.hashCode()
        result = 31 * result + removed.hashCode()
        return 31 * result + approvals.hashCode()
    }

    fun reviewKeys(locale: String): Set<String> {
        val prefix = "$locale."
        return approvals.keys
            .filter { it.startsWith(prefix) }
            .mapTo(reviewFrom.keys.toMutableSet()) { it.removePrefix(prefix) }
    }

    fun alignedWith(next: ReferenceSnapshot): LocaleMetadata {
        if (current == next) {
            return this
        }

        val before = current.templates
        val after = next.templates
        val changedKeys = (before.keys + after.keys).filterTo(mutableSetOf()) { before[it] != after[it] }
        val nextReviewFrom = reviewFrom.filterKeys { it in after }.toMutableMap()
        for (key in changedKeys.intersect(after.keys)) {
            val earlier = before[key] ?: removed[key]
            if (earlier != null) {
                nextReviewFrom[key] = earlier
            }
        }

        return LocaleMetadata(
            current = next,
            previous = current,
            reviewFrom = nextReviewFrom,
            removed = (removed + before.filterKeys { it !in after }).filterKeys { it !in after },
            approvals = approvals.filterKeys { it.substringAfter('.') !in changedKeys },
        )
    }
}
