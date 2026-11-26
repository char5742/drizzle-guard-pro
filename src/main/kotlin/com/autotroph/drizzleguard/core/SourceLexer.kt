package com.autotroph.drizzleguard.core

object SourceLexer {

    val TYPE_FAMILIES: Map<String, String> = mapOf(
        "serial" to "int32",
        "integer" to "int32",
        "int" to "int32",
        "smallserial" to "int16",
        "smallint" to "int16",
        "bigserial" to "int64",
        "bigint" to "int64",
        "text" to "string",
        "varchar" to "string",
        "char" to "string",
        "uuid" to "uuid",
        "boolean" to "bool",
        "timestamp" to "timestamp",
        "date" to "date",
        "numeric" to "numeric",
        "decimal" to "numeric",
        "json" to "json",
        "jsonb" to "json",
    )

    private val TS_JS_EXTENSIONS = listOf(".ts", ".tsx", ".mts", ".cts", ".js", ".mjs", ".cjs")

    fun isTsOrJsFile(path: String): Boolean {
        val lower = path.lowercase()
        return TS_JS_EXTENSIONS.any { lower.endsWith(it) }
    }

    fun isSqlFile(path: String): Boolean = path.lowercase().endsWith(".sql")

    fun normalizePath(path: String): String {
        var norm = path.replace('\\', '/')
        while (norm.startsWith("./")) {
            norm = norm.removePrefix("./")
        }
        norm = norm.trimStart('/')
        return norm
    }

    /**
     * Replaces // and /* */ comments with spaces while preserving newlines, string literals,
     * and template literals. Crucially, masked.length == src.length so every offset maps 1:1
     * to the original source file.
     */
    fun maskTsComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        val n = src.length
        while (i < n) {
            val ch = src[i]
            if (ch == '\'' || ch == '"') {
                val quote = ch
                out.append(ch)
                i++
                while (i < n) {
                    val c = src[i]
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(src[i + 1])
                        i += 2
                        continue
                    }
                    i++
                    if (c == quote) break
                }
                continue
            }
            if (ch == '`') {
                out.append(ch)
                i++
                while (i < n) {
                    val c = src[i]
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(src[i + 1])
                        i += 2
                        continue
                    }
                    i++
                    if (c == '`') break
                }
                continue
            }
            if (ch == '/' && i + 1 < n && src[i + 1] == '/') {
                out.append("  ")
                i += 2
                while (i < n && src[i] != '\n') {
                    out.append(if (src[i] == '\r') '\r' else ' ')
                    i++
                }
                continue
            }
            if (ch == '/' && i + 1 < n && src[i + 1] == '*') {
                out.append("  ")
                i += 2
                while (i < n) {
                    if (i + 1 < n && src[i] == '*' && src[i + 1] == '/') {
                        out.append("  ")
                        i += 2
                        break
                    }
                    val c = src[i]
                    out.append(if (c == '\n' || c == '\r') c else ' ')
                    i++
                }
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    /**
     * Extracts a balanced delimiter block starting at [openIdx] (inclusive of delimiters).
     * Returns (blockText, exclusiveEndOffset).
     */
    fun extractBalanced(src: String, openIdx: Int, openCh: Char, closeCh: Char): Pair<String, Int> {
        var depth = 0
        var i = openIdx
        val n = src.length
        var inQuote: Char? = null
        while (i < n) {
            val ch = src[i]
            if (inQuote != null) {
                if (ch == '\\' && i + 1 < n) {
                    i += 2
                    continue
                }
                if (ch == inQuote) {
                    inQuote = null
                }
                i++
                continue
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                inQuote = ch
                i++
                continue
            }
            if (ch == openCh) {
                depth++
            } else if (ch == closeCh) {
                depth--
                if (depth == 0) {
                    return src.substring(openIdx, i + 1) to (i + 1)
                }
            }
            i++
        }
        return src.substring(openIdx) to n
    }

    /**
     * Splits [expr] by [sep] at nesting depth 0, respecting quotes and brackets, and preserves
     * trimmed start/end offsets relative to [baseOffset].
     */
    fun splitTopLevelWithOffsets(expr: String, baseOffset: Int, sep: Char = ','): List<IndexedSegment> {
        val parts = mutableListOf<IndexedSegment>()
        var depth = 0
        var inQuote: Char? = null
        var segStart = 0
        var i = 0
        val n = expr.length

        fun emitSegment(rawStart: Int, rawEnd: Int) {
            var s = rawStart
            var e = rawEnd
            while (s < e && expr[s].isWhitespace()) s++
            while (e > s && expr[e - 1].isWhitespace()) e--
            if (s < e) {
                parts.add(IndexedSegment(expr.substring(s, e), baseOffset + s, baseOffset + e))
            }
        }

        while (i < n) {
            val ch = expr[i]
            if (inQuote != null) {
                if (ch == '\\' && i + 1 < n) {
                    i += 2
                    continue
                }
                if (ch == inQuote) {
                    inQuote = null
                }
                i++
                continue
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                inQuote = ch
                i++
                continue
            }
            when (ch) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth = maxOf(0, depth - 1)
            }
            if (ch == sep && depth == 0) {
                emitSegment(segStart, i)
                segStart = i + 1
            }
            i++
        }
        emitSegment(segStart, n)
        return parts
    }

    fun splitTopLevel(expr: String, sep: Char = ','): List<String> =
        splitTopLevelWithOffsets(expr, 0, sep).map { it.text }

    fun resolveRelativePath(baseFile: String, rel: String, availableFiles: Set<String> = emptySet()): String {
        val normBase = normalizePath(baseFile)
        val baseParts = normBase.split('/').dropLast(1).toMutableList()
        for (seg in rel.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> continue
                ".." -> if (baseParts.isNotEmpty()) baseParts.removeAt(baseParts.lastIndex)
                else -> baseParts.add(seg)
            }
        }
        val joined = baseParts.joinToString("/")
        if (joined in availableFiles) return joined

        // Handle TypeScript ESM '.js' specifier pointing to '.ts' source file
        if (joined.endsWith(".js")) {
            val tsCandidate = joined.removeSuffix(".js") + ".ts"
            if (tsCandidate in availableFiles) return tsCandidate
            val tsxCandidate = joined.removeSuffix(".js") + ".tsx"
            if (tsxCandidate in availableFiles) return tsxCandidate
        }

        val candidates = listOf(
            "$joined.ts",
            "$joined.tsx",
            "$joined.mts",
            "$joined.js",
            "$joined/index.ts",
            "$joined/index.tsx",
            "$joined/index.mts",
            "$joined/index.js",
        )
        for (cand in candidates) {
            if (cand in availableFiles) return cand
        }
        return if (isTsOrJsFile(joined)) joined else "$joined.ts"
    }

    /**
     * Glob matcher supporting *, **, and ? (compatible with drizzle.config.ts patterns
     * and Python fnmatch semantics).
     */
    fun globMatches(path: String, rawPattern: String): Boolean {
        val normPath = normalizePath(path)
        val pattern = normalizePath(rawPattern)
        val regex = buildString {
            append('^')
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                when {
                    c == '*' && i + 1 < pattern.length && pattern[i + 1] == '*' -> {
                        if (i + 2 < pattern.length && pattern[i + 2] == '/') {
                            append("(?:.*/)?")
                            i += 3
                        } else {
                            append(".*")
                            i += 2
                        }
                    }
                    c == '*' -> {
                        append("[^/]*")
                        i++
                    }
                    c == '?' -> {
                        append("[^/]")
                        i++
                    }
                    c in ".+()|^$[]{}\\" -> {
                        append('\\').append(c)
                        i++
                    }
                    else -> {
                        append(c)
                        i++
                    }
                }
            }
            append('$')
        }
        return Regex(regex).matches(normPath)
    }

    class LineIndex(private val src: String) {
        private val lineStarts: IntArray = buildLineStarts(src)

        private fun buildLineStarts(text: String): IntArray {
            val starts = mutableListOf(0)
            for (i in text.indices) {
                if (text[i] == '\n') {
                    starts.add(i + 1)
                }
            }
            return starts.toIntArray()
        }

        fun span(startOffset: Int, endOffset: Int): TextSpan {
            val safeStart = startOffset.coerceIn(0, src.length)
            val safeEnd = endOffset.coerceIn(safeStart, src.length)
            val lineIdx = binarySearchLine(safeStart)
            val line = lineIdx + 1
            val column = (safeStart - lineStarts[lineIdx]) + 1
            return TextSpan(
                startOffset = safeStart,
                endOffset = safeEnd,
                line = line,
                column = column,
            )
        }

        private fun binarySearchLine(offset: Int): Int {
            var lo = 0
            var hi = lineStarts.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (lineStarts[mid] <= offset) {
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return (lo - 1).coerceAtLeast(0)
        }
    }
}
