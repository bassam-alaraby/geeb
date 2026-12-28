package dev.geeb.wallet.model

import java.util.Locale

private val TagWhitespacePattern = Regex("""\s+""")

/**
 * Normalizes a tag name by trimming surrounding whitespace and collapsing internal whitespace.
 */
fun normalizeTagName(raw: String): String =
    raw.trim().replace(TagWhitespacePattern, " ")

/**
 * Case-insensitive comparison key for deduplicating and reusing shared tags.
 */
fun tagKey(raw: String): String =
    normalizeTagName(raw).lowercase(Locale.ROOT)

private fun canonicalTagMap(tags: Iterable<String>): LinkedHashMap<String, String> {
    val map = LinkedHashMap<String, String>()
    for (tag in tags) {
        val normalized = normalizeTagName(tag)
        if (normalized.isNotEmpty()) {
            map.putIfAbsent(tagKey(normalized), normalized)
        }
    }
    return map
}

/**
 * Normalizes tag names, drops blanks, reuses canonical casing from [existingTags],
 * and removes case-insensitive duplicates while preserving order.
 */
fun normalizeTagList(
    rawTags: List<String>,
    existingTags: Collection<String> = emptyList(),
): List<String> {
    val canonicalByKey = canonicalTagMap(existingTags)

    val result = mutableListOf<String>()
    val seenKeys = mutableSetOf<String>()
    for (raw in rawTags) {
        val normalized = normalizeTagName(raw)
        if (normalized.isEmpty()) continue
        val key = tagKey(normalized)
        if (!seenKeys.add(key)) continue
        result += canonicalByKey[key] ?: normalized
    }
    return result
}

/**
 * Splits a comma-separated tag draft into normalized, deduplicated tags,
 * dropping blank entries and reusing canonical casing from [existingTags].
 */
fun parseTagDraft(
    raw: String,
    existingTags: Collection<String> = emptyList(),
): List<String> =
    normalizeTagList(
        rawTags = raw.split(','),
        existingTags = existingTags,
    )

/**
 * Returns distinct tags across [cards] (deduplicated ignoring case), sorted alphabetically ignoring case.
 */
fun collectUniqueTags(cards: List<CardFront>): List<String> =
    canonicalTagMap(cards.flatMap { it.tags }).values.sortedBy { it.lowercase(Locale.ROOT) }

/**
 * Counts how many cards carry [tagName] (case-insensitive).
 */
fun countCardsWithTag(cards: List<CardFront>, tagName: String): Int {
    val targetKey = tagKey(tagName)
    if (targetKey.isEmpty()) return 0
    return cards.count { card -> card.tags.any { tagKey(it) == targetKey } }
}

/**
 * Returns all cards when [selectedTag] is null or blank; otherwise returns cards matching [selectedTag]
 * ignoring case.
 */
fun filterCardsByTag(cards: List<CardFront>, selectedTag: String?): List<CardFront> {
    val targetKey = selectedTag?.let(::tagKey).orEmpty()
    if (targetKey.isEmpty()) return cards
    return cards.filter { card -> card.tags.any { tagKey(it) == targetKey } }
}
