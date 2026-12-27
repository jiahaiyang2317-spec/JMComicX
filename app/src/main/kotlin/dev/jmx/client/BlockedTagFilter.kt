package dev.jmx.client

internal const val MAX_BLOCKED_TAG_AUTO_FILL_PAGES = 2

internal fun normalizeBlockedTag(raw: String): String = raw.trim()

internal fun containsBlockedTag(existing: Set<String>, candidate: String): Boolean {
    val normalized = normalizeBlockedTag(candidate)
    if (normalized.isEmpty()) return false
    return existing.any { it.trim().equals(normalized, ignoreCase = true) }
}

/**
 * Always returns a brand-new [LinkedHashSet] copy so callers never mutate a Set
 * returned by `SharedPreferences.getStringSet`.
 */
internal fun addBlockedTag(existing: Set<String>, candidate: String): Pair<Set<String>, Boolean> {
    val normalized = normalizeBlockedTag(candidate)
    val copy = LinkedHashSet<String>()
    existing.forEach { item ->
        val trimmed = item.trim()
        if (trimmed.isNotEmpty() && copy.none { it.equals(trimmed, ignoreCase = true) }) {
            copy.add(trimmed)
        }
    }
    if (normalized.isEmpty() || copy.any { it.equals(normalized, ignoreCase = true) }) {
        return copy to false
    }
    copy.add(normalized)
    return copy to true
}

/** Always returns a brand-new [LinkedHashSet] copy without mutating [existing]. */
internal fun removeBlockedTag(existing: Set<String>, target: String): Set<String> {
    val normalized = normalizeBlockedTag(target)
    val copy = LinkedHashSet<String>()
    existing.forEach { item ->
        val trimmed = item.trim()
        if (trimmed.isNotEmpty() && !trimmed.equals(normalized, ignoreCase = true)) {
            copy.add(trimmed)
        }
    }
    return copy
}

/** Matches blocked keywords (case-insensitive) against title, category, and tags present on [HomeAlbum]. */
internal fun HomeAlbum.matchesBlockedTag(blockedTags: Set<String>): Boolean {
    if (blockedTags.isEmpty()) return false
    for (rawWord in blockedTags) {
        val word = rawWord.trim()
        if (word.isEmpty()) continue
        if (name.contains(word, ignoreCase = true)) return true
        if (category?.contains(word, ignoreCase = true) == true) return true
        if (tags.any { it.contains(word, ignoreCase = true) }) return true
    }
    return false
}

internal fun List<HomeAlbum>.filterBlockedAlbums(blockedTags: Set<String>): List<HomeAlbum> {
    if (blockedTags.isEmpty()) return this
    return filterNot { it.matchesBlockedTag(blockedTags) }
}

internal fun shouldAutoFillBlockedPage(
    visibleCount: Int,
    rawCount: Int,
    endReached: Boolean,
    isLoadingMore: Boolean,
    hasError: Boolean,
    autoFillAttempts: Int,
    maxAutoFillAttempts: Int = MAX_BLOCKED_TAG_AUTO_FILL_PAGES,
): Boolean =
    visibleCount == 0 &&
        rawCount > 0 &&
        !endReached &&
        !isLoadingMore &&
        !hasError &&
        autoFillAttempts < maxAutoFillAttempts
