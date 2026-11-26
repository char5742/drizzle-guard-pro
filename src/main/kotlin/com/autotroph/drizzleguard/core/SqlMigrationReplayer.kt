package com.autotroph.drizzleguard.core

object SqlMigrationReplayer {

    private val SQL_LINE_COMMENT = Regex("--[^\\n]*")
    private val SQL_BLOCK_COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)

    private val CREATE_TABLE_RE = Regex(
        """^\s*CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?\s*\((.*)\)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val TABLE_CONSTRAINT_RE = Regex(
        """^(?:CONSTRAINT|PRIMARY|UNIQUE|FOREIGN|CHECK)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val COL_DEF_RE = Regex(
        """^["`]?(\w+)["`]?\s+(.+)""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val ALTER_ADD_RE = Regex(
        """^\s*ALTER\s+TABLE\s+(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?\s+ADD\s+(?:COLUMN\s+)?(?:IF\s+NOT\s+EXISTS\s+)?["`]?(\w+)["`]?\s+(.+)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val ALTER_RENAME_RE = Regex(
        """^\s*ALTER\s+TABLE\s+(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?\s+RENAME\s+COLUMN\s+["`]?(\w+)["`]?\s+TO\s+["`]?(\w+)["`]?""",
        RegexOption.IGNORE_CASE,
    )

    private val ALTER_DROP_RE = Regex(
        """^\s*ALTER\s+TABLE\s+(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?\s+DROP\s+(?:COLUMN\s+)?(?:IF\s+EXISTS\s+)?["`]?(\w+)["`]?""",
        RegexOption.IGNORE_CASE,
    )

    private val ALTER_NOT_NULL_RE = Regex(
        """^\s*ALTER\s+TABLE\s+(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?\s+ALTER\s+(?:COLUMN\s+)?["`]?(\w+)["`]?\s+(SET|DROP)\s+NOT\s+NULL""",
        RegexOption.IGNORE_CASE,
    )

    private val DROP_TABLE_RE = Regex(
        """^\s*DROP\s+TABLE\s+(?:IF\s+EXISTS\s+)?(?:["`]?\w+["`]?\.)?["`]?(\w+)["`]?""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Deterministically replays ordered *.sql migrations (CREATE, ALTER ADD/DROP/RENAME/NOT NULL).
     */
    fun replay(files: Map<String, String>): Map<String, SqlTableState> {
        val sqlFiles = files.keys
            .filter { SourceLexer.isSqlFile(it) }
            .sorted()

        val tables = linkedMapOf<String, SqlTableState>()

        for (sf in sqlFiles) {
            val raw = files[sf] ?: continue
            val noBlock = SQL_BLOCK_COMMENT.replace(raw, " ")
            val noComments = SQL_LINE_COMMENT.replace(noBlock, "")
            val statements = noComments.split(';').map { it.trim() }.filter { it.isNotEmpty() }

            for (stmt in statements) {
                val mCreate = CREATE_TABLE_RE.find(stmt)
                if (mCreate != null) {
                    val tname = mCreate.groupValues[1]
                    val body = mCreate.groupValues[2]
                    val state = tables.getOrPut(tname) { SqlTableState(sqlName = tname) }
                    for (colLine in SourceLexer.splitTopLevel(body, ',')) {
                        val cl = colLine.trim()
                        if (cl.isEmpty() || TABLE_CONSTRAINT_RE.containsMatchIn(cl)) continue
                        val cm = COL_DEF_RE.find(cl) ?: continue
                        val cname = cm.groupValues[1]
                        val rest = cm.groupValues[2].uppercase()
                        val notNull = rest.contains("NOT NULL") || rest.contains("PRIMARY KEY")
                        state.columns[cname] = notNull
                    }
                    continue
                }

                val mAdd = ALTER_ADD_RE.find(stmt)
                if (mAdd != null) {
                    val tname = mAdd.groupValues[1]
                    val cname = mAdd.groupValues[2]
                    val rest = mAdd.groupValues[3].uppercase()
                    // Avoid matching `ALTER TABLE t ADD CONSTRAINT ...`
                    if (cname.uppercase() in setOf("CONSTRAINT", "PRIMARY", "UNIQUE", "FOREIGN", "CHECK")) {
                        continue
                    }
                    val state = tables.getOrPut(tname) { SqlTableState(sqlName = tname) }
                    state.columns[cname] = rest.contains("NOT NULL") || rest.contains("PRIMARY KEY")
                    continue
                }

                val mRen = ALTER_RENAME_RE.find(stmt)
                if (mRen != null) {
                    val tname = mRen.groupValues[1]
                    val oldCol = mRen.groupValues[2]
                    val newCol = mRen.groupValues[3]
                    val st = tables[tname]
                    if (st != null && oldCol in st.columns) {
                        val prev = st.columns.remove(oldCol)!!
                        st.columns[newCol] = prev
                    }
                    continue
                }

                val mDrop = ALTER_DROP_RE.find(stmt)
                if (mDrop != null) {
                    val tname = mDrop.groupValues[1]
                    val cname = mDrop.groupValues[2]
                    if (cname.uppercase() != "CONSTRAINT") {
                        tables[tname]?.columns?.remove(cname)
                    }
                    continue
                }

                val mNn = ALTER_NOT_NULL_RE.find(stmt)
                if (mNn != null) {
                    val tname = mNn.groupValues[1]
                    val cname = mNn.groupValues[2]
                    val action = mNn.groupValues[3].uppercase()
                    val st = tables[tname]
                    if (st != null && cname in st.columns) {
                        st.columns[cname] = (action == "SET")
                    }
                    continue
                }

                val mDropTbl = DROP_TABLE_RE.find(stmt)
                if (mDropTbl != null) {
                    tables.remove(mDropTbl.groupValues[1])
                }
            }
        }

        return tables
    }
}
