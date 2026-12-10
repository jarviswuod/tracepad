package com.tracepad.domain

import java.time.Instant

// Board order. The same rules as web/src/domain/boardOrder.ts, without the v2 custom drag order.
// Pinned notes first on every sort, then newest first by the chosen time.
// The same time keeps the smaller id first, so the order is stable.

enum class BoardSort {
    /** Recently edited first: `updated_at`. */
    EDITED,

    /** Newest created first: `created_at`. */
    CREATED,
}

/** What the order reads from a note. */
data class BoardKey(
    val id: String,
    val isPinned: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** Pinned first, then newest first by [sort]. */
fun <T> orderBoard(items: List<T>, sort: BoardSort, key: (T) -> BoardKey): List<T> =
    items.sortedWith { left, right ->
        val a = key(left)
        val b = key(right)
        when {
            a.isPinned != b.isPinned -> if (a.isPinned) -1 else 1
            else -> {
                val aTime = if (sort == BoardSort.CREATED) a.createdAt else a.updatedAt
                val bTime = if (sort == BoardSort.CREATED) b.createdAt else b.updatedAt
                if (aTime != bTime) bTime.compareTo(aTime) else a.id.compareTo(b.id)
            }
        }
    }
