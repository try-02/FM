package com.fmanager.org.ui.editor

data class SearchMatch(
    val startIndex: Int,
    val endIndex: Int,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
)

data class SearchOutcome(
    val matches: List<SearchMatch> = emptyList(),
    val capped: Boolean = false,
    val invalidRegex: Boolean = false,
)

data class ReplaceAllOutcome(
    val newText: String,
    val replacedCount: Int,
)

/**
 * Mesin Cari & Ganti bebas-UI (dapat diuji penuh di JVM).
 * Menghitung baris dan kolom secara monotonik O(N) tanpa alokasi array indeks baris.
 */
object EditorSearchEngine {
    const val MAX_INDEXED_MATCHES = 10_000

    fun findMatches(
        text: String,
        query: String,
        caseSensitive: Boolean,
        useRegex: Boolean,
        maxMatches: Int = MAX_INDEXED_MATCHES,
        ensureActive: () -> Unit = {},
    ): SearchOutcome {
        if (query.isEmpty() || text.isEmpty()) return SearchOutcome()

        val regex = if (useRegex) {
            try {
                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(query, options)
            } catch (_: IllegalArgumentException) {
                return SearchOutcome(invalidRegex = true)
            }
        } else {
            null
        }

        val matches = ArrayList<SearchMatch>()
        var capped = false
        var cursorOffset = 0
        var cursorLine = 0
        var cursorCol = 0

        fun advanceCursorTo(target: Int) {
            while (cursorOffset < target) {
                if (text[cursorOffset] == '\n') {
                    cursorLine++
                    cursorCol = 0
                } else {
                    cursorCol++
                }
                cursorOffset++
            }
        }

        if (regex == null) {
            var searchFrom = 0
            val ignoreCase = !caseSensitive
            while (searchFrom <= text.length) {
                ensureActive()
                val idx = text.indexOf(query, startIndex = searchFrom, ignoreCase = ignoreCase)
                if (idx < 0) break
                val end = idx + query.length
                if (matches.size >= maxMatches) {
                    capped = true
                    break
                }
                advanceCursorTo(idx)
                val startLine = cursorLine
                val startCol = cursorCol
                advanceCursorTo(end)
                matches.add(
                    SearchMatch(
                        startIndex = idx,
                        endIndex = end,
                        startLine = startLine,
                        startColumn = startCol,
                        endLine = cursorLine,
                        endColumn = cursorCol,
                    ),
                )
                searchFrom = end
            }
        } else {
            var searchFrom = 0
            while (searchFrom <= text.length) {
                ensureActive()
                val mr = regex.find(text, searchFrom) ?: break
                val start = mr.range.first
                val end = mr.range.last + 1
                if (end > start) {
                    if (matches.size >= maxMatches) {
                        capped = true
                        break
                    }
                    advanceCursorTo(start)
                    val startLine = cursorLine
                    val startCol = cursorCol
                    advanceCursorTo(end)
                    matches.add(
                        SearchMatch(
                            startIndex = start,
                            endIndex = end,
                            startLine = startLine,
                            startColumn = startCol,
                            endLine = cursorLine,
                            endColumn = cursorCol,
                        ),
                    )
                    searchFrom = end
                } else {
                    // Lewati kecocokan panjang 0 (mis. ^ atau a*) agar tidak terjadi loop tak hingga.
                    searchFrom = start + 1
                }
            }
        }

        return SearchOutcome(matches = matches, capped = capped, invalidRegex = false)
    }

    fun computeSingleReplacement(
        text: String,
        match: SearchMatch,
        query: String,
        replacement: String,
        caseSensitive: Boolean,
        useRegex: Boolean,
    ): String? {
        if (match.startIndex < 0 || match.endIndex > text.length || match.startIndex > match.endIndex) {
            return null
        }
        if (!useRegex) return replacement
        val regex = try {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(query, options)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val mr = regex.find(text, match.startIndex) ?: return null
        if (mr.range.first != match.startIndex || mr.range.last + 1 != match.endIndex) {
            return null
        }
        return expandRegexReplacement(mr, replacement)
    }

    fun replaceAll(
        text: String,
        query: String,
        replacement: String,
        caseSensitive: Boolean,
        useRegex: Boolean,
        ensureActive: () -> Unit = {},
    ): ReplaceAllOutcome? {
        if (query.isEmpty()) return ReplaceAllOutcome(text, 0)

        if (!useRegex) {
            val ignoreCase = !caseSensitive
            var searchFrom = 0
            var first = text.indexOf(query, startIndex = 0, ignoreCase = ignoreCase)
            if (first < 0) return ReplaceAllOutcome(text, 0)

            val sb = StringBuilder(text.length)
            var count = 0
            while (first >= 0) {
                ensureActive()
                sb.append(text, searchFrom, first)
                sb.append(replacement)
                count++
                searchFrom = first + query.length
                first = text.indexOf(query, startIndex = searchFrom, ignoreCase = ignoreCase)
            }
            sb.append(text, searchFrom, text.length)
            return ReplaceAllOutcome(newText = sb.toString(), replacedCount = count)
        }

        val regex = try {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(query, options)
        } catch (_: IllegalArgumentException) {
            return null
        }

        val sb = StringBuilder(text.length)
        var lastCopy = 0
        var searchFrom = 0
        var count = 0
        while (searchFrom <= text.length) {
            ensureActive()
            val mr = regex.find(text, searchFrom) ?: break
            val start = mr.range.first
            val end = mr.range.last + 1
            if (end > start) {
                sb.append(text, lastCopy, start)
                sb.append(expandRegexReplacement(mr, replacement))
                count++
                lastCopy = end
                searchFrom = end
            } else {
                searchFrom = start + 1
            }
        }
        if (count == 0) return ReplaceAllOutcome(text, 0)
        sb.append(text, lastCopy, text.length)
        return ReplaceAllOutcome(newText = sb.toString(), replacedCount = count)
    }

    /**
     * Mengekspansi group reference ($0, $1, dst.) serta escape (\$ / \\) secara aman.
     * Tanda $ yang tidak merujuk grup valid diperlakukan sebagai karakter literal agar tidak crash.
     */
    internal fun expandRegexReplacement(match: MatchResult, template: String): String {
        if ('$' !in template && '\\' !in template) return template
        val sb = StringBuilder(template.length)
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (c == '\\' && i + 1 < template.length) {
                sb.append(template[i + 1])
                i += 2
            } else if (c == '$' && i + 1 < template.length && template[i + 1].isDigit()) {
                var j = i + 1
                var groupIdx = 0
                while (j < template.length && template[j].isDigit()) {
                    val next = groupIdx * 10 + (template[j] - '0')
                    if (next >= match.groupValues.size) break
                    groupIdx = next
                    j++
                }
                if (j > i + 1 && groupIdx < match.groupValues.size) {
                    sb.append(match.groupValues[groupIdx])
                    i = j
                } else {
                    sb.append(c)
                    i++
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}